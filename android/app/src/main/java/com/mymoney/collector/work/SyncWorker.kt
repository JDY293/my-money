package com.mymoney.collector.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mymoney.collector.data.CollectorDatabase
import com.mymoney.collector.data.NotificationEventEntity
import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.security.DeviceTokenStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Tailscale 사설망을 통해 Room 대기열 이벤트를 Backend로 전송하는 WorkManager Worker.
 * - 앱 종료로 SENDING에 남은 항목은 재시작 시 PENDING으로 복구.
 * - REVIEW_REQUIRED / REJECTED 항목은 절대 서버로 전송하지 않는다.
 * - 지수형 Backoff 재전송 지원, 최대 8회 재시도 후 FAILED 유지.
 * - 로그에 금액, 거래처, 토큰 원문을 출력하지 않는다.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun doWork(): Result {
        val store = DeviceTokenStore(applicationContext)
        val ip = store.getTailscaleIp().ifBlank { "100.89.170.26" }
        val port = store.getBackendPort()
        val token = store.loadToken()
        if (token.isNullOrBlank()) {
            return Result.success()
        }

        val dao = CollectorDatabase.get(applicationContext).eventDao()
        val now = System.currentTimeMillis()
        dao.resetStuckSending(
            staleBefore = now - QueueStatus.STUCK_SENDING_TIMEOUT_MS,
            now = now
        )
        val pending = dao.findReadyToSend()
        if (pending.isEmpty()) return Result.success()

        val url = "http://$ip:$port/api/notification-ingest/transactions"
        var needsRetry = false

        for (item in pending) {
            // Double-guard: never transmit REVIEW_REQUIRED or REJECTED
            if (isBlockedStatus(item.status)) {
                continue
            }
            dao.updateState(item.id, QueueStatus.SENDING, item.retryCount, null)
            val json = buildIngestPayload(item).toString()

            val req = Request.Builder()
                .url(url)
                .header("X-Device-Token", token)
                .post(json.toRequestBody("application/json".toMediaType()))
                .build()

            try {
                client.newCall(req).execute().use { res ->
                    val respBody = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    val isDuplicate = respBody.contains("\"DUPLICATE\"") || respBody.contains("\"duplicate\":true")
                    val decision = decideAfterHttpResponse(res.code, res.isSuccessful, item.retryCount)
                    if (res.isSuccessful) {
                        store.setLastConnectedAt(System.currentTimeMillis())
                    }
                    if (store.isKakaoPilotEventPending(item.eventId)) {
                        val msg = when {
                            res.isSuccessful && isDuplicate -> "중복 감지(카운트 제외)"
                            res.isSuccessful -> "성공 (${item.amount}원)"
                            else -> "실패 (${decision.errorCode ?: "HTTP_${res.code}"})"
                        }
                        store.recordKakaoPilotOutcome(item.eventId, item.amount, res.isSuccessful, isDuplicate, msg)
                    }
                    dao.updateState(item.id, decision.nextStatus, decision.nextRetryCount, decision.errorCode)
                    if (decision.shouldRetry) needsRetry = true
                }
            } catch (ex: Exception) {
                val errorCode = classifyNetworkError(ex)
                val decision = decideAfterNetworkError(errorCode, item.retryCount)
                if (store.isKakaoPilotEventPending(item.eventId)) {
                    store.recordKakaoPilotOutcome(item.eventId, item.amount, false, false, "실패 ($errorCode)")
                }
                dao.updateState(item.id, decision.nextStatus, decision.nextRetryCount, decision.errorCode)
                if (decision.shouldRetry) needsRetry = true
            }
        }
        return if (needsRetry) Result.retry() else Result.success()
    }

    data class SendDecision(
        val nextStatus: String,
        val nextRetryCount: Int,
        val errorCode: String?,
        val shouldRetry: Boolean
    )

    companion object {
        const val MAX_AUTO_RETRIES = 8
        private val VALID_TX_STATUSES = setOf("NORMAL", "CANCELED", "CORRECTED")

        fun isBlockedStatus(status: String): Boolean =
            status == QueueStatus.REVIEW_REQUIRED || status == QueueStatus.REJECTED

        fun shouldRecoverStuckSending(
            status: String,
            updatedAt: Long,
            now: Long,
            timeoutMs: Long = QueueStatus.STUCK_SENDING_TIMEOUT_MS
        ): Boolean = status == QueueStatus.SENDING && updatedAt <= (now - timeoutMs)

        fun decideAfterHttpResponse(code: Int, isSuccessful: Boolean, currentRetryCount: Int): SendDecision =
            when {
                isSuccessful -> SendDecision(QueueStatus.SENT, currentRetryCount, null, false)
                code == 401 -> SendDecision(QueueStatus.FAILED, currentRetryCount + 1, "DEVICE_AUTH_FAILED", false)
                // Do not endlessly retry permanent client errors (4xx except 408 Request Timeout / 429 Too Many Requests)
                code in 400..499 && code != 408 && code != 429 ->
                    SendDecision(QueueStatus.FAILED, currentRetryCount + 1, "HTTP_$code", false)
                else -> SendDecision(
                    QueueStatus.FAILED,
                    currentRetryCount + 1,
                    "HTTP_$code",
                    currentRetryCount < MAX_AUTO_RETRIES
                )
            }

        fun classifyNetworkError(ex: Exception): String {
            val msg = ex.message.orEmpty().lowercase()
            return when (ex) {
                is java.net.UnknownHostException -> "DNS_ERROR"
                is java.net.ConnectException -> "CONNECTION_REFUSED"
                is java.net.SocketTimeoutException -> "TIMEOUT"
                is java.net.SocketException -> when {
                    msg.contains("unreachable") -> "NETWORK_UNREACHABLE"
                    msg.contains("abort") -> "CONNECTION_ABORTED"
                    msg.contains("reset") -> "CONNECTION_RESET"
                    else -> "NETWORK_RESET"
                }
                else -> ex.javaClass.simpleName
            }
        }

        fun decideAfterNetworkError(errorName: String, currentRetryCount: Int): SendDecision =
            SendDecision(
                QueueStatus.FAILED,
                currentRetryCount + 1,
                errorName,
                currentRetryCount < MAX_AUTO_RETRIES
            )

        fun normalizeTxStatus(raw: String?): String {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            return if (normalized in VALID_TX_STATUSES) normalized else "NORMAL"
        }

        fun buildIngestPayloadMap(item: NotificationEventEntity): Map<String, Any> {
            val map = linkedMapOf<String, Any>(
                "eventId" to item.eventId,
                "bankCode" to item.bankCode,
                "txType" to item.txType,
                "amount" to item.amount,
                "occurredDate" to item.occurredDate,
                "counterparty" to item.counterparty,
                "memo" to "",
                "txStatus" to normalizeTxStatus(item.txStatus)
            )
            val acct = item.maskedAccountNumber?.trim()
            if (!acct.isNullOrEmpty()) {
                map["maskedAccountNumber"] = acct
            }
            if (item.transferDetected != null) {
                map["transferDetected"] = item.transferDetected
            }
            return map
        }

        fun buildIngestPayload(item: NotificationEventEntity): JSONObject =
            JSONObject().apply {
                buildIngestPayloadMap(item).forEach { (k, v) -> put(k, v) }
            }
    }
}
