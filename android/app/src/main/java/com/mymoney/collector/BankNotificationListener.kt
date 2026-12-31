package com.mymoney.collector

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.work.*
import com.mymoney.collector.data.CollectorDatabase
import com.mymoney.collector.data.NotificationEventEntity
import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.parser.AutoSendPolicy
import com.mymoney.collector.parser.BankParserRegistry
import com.mymoney.collector.parser.BaseBankParser
import com.mymoney.collector.parser.ParseDropReason
import com.mymoney.collector.parser.PilotDecisionReason
import com.mymoney.collector.security.DeviceTokenStore
import com.mymoney.collector.work.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * 금융 앱 알림 수신 서비스 (Accessibility Service 미사용).
 * - 알림 원문은 로컬 메모리에서만 파싱하고 서버로 전송하거나 로그에 출력하지 않는다.
 * - 추출 결과는 Room DB에 저장한 뒤 WorkManager를 통해 Tailscale 사설망으로 비동기 전송한다.
 */
class BankNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        // Flush queued events preserved across reboot or Backend downtime
        enqueueSync(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.isOngoing) return
        val parser = BankParserRegistry.findByPackage(sbn.packageName) ?: return
        val store = DeviceTokenStore(applicationContext)
        if (!store.isBankEnabled(parser.bankCode)) return

        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            store.incrementDropCount(ParseDropReason.GROUP_SUMMARY.name)
            return
        }

        val extras = sbn.notification.extras
        val combinedExtras = combineNotificationExtras(
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.mapNotNull { it?.toString() },
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        )
        val outcome = if (parser is BaseBankParser) {
            parser.parseWithReason(combinedExtras.first, combinedExtras.second, sbn.postTime)
        } else {
            val ev = parser.parse(combinedExtras.first, combinedExtras.second, sbn.postTime)
            com.mymoney.collector.parser.ParseOutcome(ev, if (ev == null) ParseDropReason.TYPE_NULL else null)
        }
        val parsed = outcome.event
        if (parsed == null) {
            outcome.dropReason?.let { store.incrementDropCount(it.name) }
            return
        }

        val canFormalAutoSend = AutoSendPolicy.canAutoSend(
            parserStatus = parser.status,
            autoSendEnabled = store.isAutoSendEnabled(parser.bankCode),
            parsed = parsed
        )
        val fingerprint = if (parser is BaseBankParser) parser.pilotDuplicateFingerprint(parsed) else ""
        val nowMillis = System.currentTimeMillis()
        val pilotDecision = if (canFormalAutoSend) {
            PilotDecisionReason.ALLOWED
        } else {
            // Serialize check + reservation so concurrent reposts cannot both pass the 5-minute duplicate window
            synchronized(pilotLock) {
                val needsDupCheck = parsed.usedPostTimeFallback || parser.bankCode == "IBK" || parser.bankCode == "WOORI"
                val isRecentDup = needsDupCheck &&
                    fingerprint.isNotEmpty() &&
                    store.isRecentPilotFingerprint(fingerprint, nowMillis, AutoSendPolicy.PILOT_DUPLICATE_WINDOW_MS)
                val decision = AutoSendPolicy.evaluateBankAutoSend(
                    bankAutoSendEnabled = store.isOperationalAutoSendEnabled(parser.bankCode),
                    parsed = parsed,
                    isRecentDuplicateFingerprint = isRecentDup
                )
                if (decision == PilotDecisionReason.ALLOWED && fingerprint.isNotEmpty()) {
                    store.recordPilotFingerprint(fingerprint, nowMillis)
                }
                store.setLastPilotDecision(decision.name)
                decision
            }
        }
        val canPilotAutoSend = !canFormalAutoSend && pilotDecision == PilotDecisionReason.ALLOWED
        val status = if (canFormalAutoSend || canPilotAutoSend) QueueStatus.PENDING else QueueStatus.REVIEW_REQUIRED
        val effectiveFlags = if (canPilotAutoSend) "" else parsed.reviewFlags
        if (!canFormalAutoSend) {
            store.recordBankDiagnostic(
                bankCode = parser.bankCode,
                txType = parsed.txType,
                amountOk = parsed.amount > 0L,
                counterpartyOk = parsed.counterparty.isNotBlank() && parsed.counterparty != "미확인 거래처",
                reviewFlags = if (canPilotAutoSend) "NONE" else parsed.reviewFlags.ifEmpty { "NONE" },
                decision = pilotDecision.name,
                finalStatus = status
            )
        }
        val entity = NotificationEventEntity(
            eventId = parsed.eventId,
            bankCode = parsed.bankCode,
            txType = parsed.txType,
            amount = parsed.amount,
            occurredDate = parsed.occurredDate.toString(),
            counterparty = parsed.counterparty,
            status = status,
            txStatus = parsed.txStatus,
            reviewFlags = effectiveFlags,
            maskedAccountNumber = parsed.maskedAccountNumber,
            transferDetected = parsed.transferDetected
        )

        scope.launch {
            val inserted = CollectorDatabase.get(applicationContext).eventDao().insertIgnore(entity)
            if (inserted > 0 && status == QueueStatus.PENDING) {
                if (canPilotAutoSend) {
                    store.markKakaoPilotEventPending(parsed.eventId)
                    store.setKakaoPilotLastStatus("전송 대기")
                }
                enqueueSync(applicationContext)
            }
        }
    }

    companion object {
        private val pilotLock = Any()

        /**
         * Safely combines Android notification extras while preserving distinct fields
         * and removing blank or duplicate fragments. Never logs raw notification text.
         */
        fun combineNotificationExtras(
            title: String?,
            titleBig: String?,
            bigText: String?,
            shortText: String?,
            textLines: List<String>?,
            subText: String?
        ): Pair<String, String> {
            val titleParts = linkedSetOf<String>()
            listOf(title, titleBig).forEach { raw ->
                val cleaned = raw?.trim().orEmpty()
                if (cleaned.isNotEmpty()) titleParts.add(cleaned)
            }
            val bodyParts = linkedSetOf<String>()
            listOf(bigText, shortText).forEach { raw ->
                val cleaned = raw?.trim().orEmpty()
                if (cleaned.isNotEmpty() && cleaned !in titleParts && bodyParts.none { it.contains(cleaned) }) {
                    bodyParts.add(cleaned)
                }
            }
            textLines?.forEach { raw ->
                val cleaned = raw.trim()
                if (cleaned.isNotEmpty() && cleaned !in titleParts && bodyParts.none { it.contains(cleaned) }) {
                    bodyParts.add(cleaned)
                }
            }
            val subCleaned = subText?.trim().orEmpty()
            if (subCleaned.isNotEmpty() && subCleaned !in titleParts && bodyParts.none { it.contains(subCleaned) }) {
                bodyParts.add(subCleaned)
            }
            return titleParts.joinToString(" ") to bodyParts.joinToString(" ")
        }

        fun enqueueSync(context: android.content.Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "mymoney_notification_sync",
                ExistingWorkPolicy.KEEP,
                req
            )
        }
    }
}
