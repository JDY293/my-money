package com.mymoney.collector.work

import com.mymoney.collector.data.QueueStatus
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Unit tests covering Android SyncWorker & Room DAO reliability scenarios (S1-S7).
 * Uses synthetic data and an ephemeral loopback HttpServer only — never contacts real servers.
 */
class SyncReliabilityTest {

    @Test
    fun s1_s2_s3_s4_daoQueriesEnforceStrictStateFilteringAndStuckRecovery() {
        val source = File("src/main/java/com/mymoney/collector/data/LocalQueue.kt").readText(Charsets.UTF_8)
        assertTrue(source.contains("WHERE status IN ('PENDING', 'FAILED') "))
        assertTrue(source.contains("AND reviewFlags = '' "))
        assertTrue(source.contains("AND txType IN ('INCOME', 'EXPENSE') "))
        assertTrue(source.contains("AND amount > 0 "))
        assertTrue(source.contains("SET status = 'REVIEW_REQUIRED', updatedAt = :now "))
        assertTrue(source.contains("SET status = 'PENDING', updatedAt = :now "))
        assertTrue(source.contains("reviewFlags IS NULL"))
        val findReadyBlock = source.substringAfter("suspend fun findReadyToSend()").substringBefore(")")
        val findReadyHeader = source.substringBefore("suspend fun findReadyToSend()").substringAfterLast("@Query(")
        assertFalse(findReadyHeader.contains("'SENT'"))
        assertFalse(findReadyHeader.contains("'SENDING'"))
        assertFalse(findReadyHeader.contains("'REVIEW_REQUIRED'"))
        assertFalse(findReadyHeader.contains("'REJECTED'"))
        assertTrue(findReadyBlock.isNotEmpty() || findReadyHeader.contains("reviewFlags = ''"))
    }

    @Test
    fun phase12_2_stuckSendingRecoveryEnforces5MinThresholdAndProtectsOtherStates() {
        val now = 1_000_000_000L
        val timeout = QueueStatus.STUCK_SENDING_TIMEOUT_MS
        assertEquals(300_000L, timeout)

        // A. SENDING under 5 minutes -> NOT recovered
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.SENDING, now - timeout + 1L, now))
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.SENDING, now - 60_000L, now))

        // B. SENDING at or over 5 minutes -> recovered to PENDING
        assertTrue(SyncWorker.shouldRecoverStuckSending(QueueStatus.SENDING, now - timeout, now))
        assertTrue(SyncWorker.shouldRecoverStuckSending(QueueStatus.SENDING, now - timeout - 1_000L, now))

        // C. SENT -> never recovered
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.SENT, 0L, now))

        // D. REVIEW_REQUIRED -> never recovered
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.REVIEW_REQUIRED, 0L, now))

        // E. REJECTED -> never recovered
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.REJECTED, 0L, now))

        // F. Recovered row becomes PENDING -> eligible for WorkManager send (not blocked)
        assertFalse(SyncWorker.isBlockedStatus(QueueStatus.PENDING))

        // G. Repeated recovery run is idempotent: once status transitions to PENDING, it is not matched again
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.PENDING, now - timeout - 10_000L, now))
        assertFalse(SyncWorker.shouldRecoverStuckSending(QueueStatus.FAILED, now - timeout - 10_000L, now))
    }

    @Test
    fun s3_s4_runtimeGuardBlocksReviewRequiredAndRejected() {
        assertTrue(SyncWorker.isBlockedStatus(QueueStatus.REVIEW_REQUIRED))
        assertTrue(SyncWorker.isBlockedStatus(QueueStatus.REJECTED))
        assertFalse(SyncWorker.isBlockedStatus(QueueStatus.PENDING))
        assertFalse(SyncWorker.isBlockedStatus(QueueStatus.FAILED))
        assertFalse(SyncWorker.isBlockedStatus(QueueStatus.SENT))
    }

    @Test
    fun s5_s6_failedRetryRespectsMaxLimitAndStopsOn401() {
        val retryable = SyncWorker.decideAfterHttpResponse(500, false, 0)
        assertEquals(QueueStatus.FAILED, retryable.nextStatus)
        assertEquals(1, retryable.nextRetryCount)
        assertEquals("HTTP_500", retryable.errorCode)
        assertTrue(retryable.shouldRetry)

        val exhausted = SyncWorker.decideAfterHttpResponse(503, false, SyncWorker.MAX_AUTO_RETRIES)
        assertEquals(QueueStatus.FAILED, exhausted.nextStatus)
        assertEquals(9, exhausted.nextRetryCount)
        assertFalse(exhausted.shouldRetry)

        val authFail = SyncWorker.decideAfterHttpResponse(401, false, 0)
        assertEquals(QueueStatus.FAILED, authFail.nextStatus)
        assertEquals("DEVICE_AUTH_FAILED", authFail.errorCode)
        assertFalse(authFail.shouldRetry)

        val netFail = SyncWorker.decideAfterNetworkError("SocketTimeoutException", 2)
        assertEquals(QueueStatus.FAILED, netFail.nextStatus)
        assertEquals(3, netFail.nextRetryCount)
        assertEquals("SocketTimeoutException", netFail.errorCode)
        assertTrue(netFail.shouldRetry)
    }

    @Test
    fun s7_http200DuplicateResponseConvergesToSent() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            server.accept().use { sock ->
                val reader = sock.getInputStream().bufferedReader(Charsets.UTF_8)
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.lowercase().startsWith("content-length:")) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }
                if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    reader.read(buf, 0, contentLength)
                }
                val body = """{"status":"DUPLICATE","duplicate":true,"needsReview":false,"categoryConfidence":0}"""
                val bytes = body.toByteArray(Charsets.UTF_8)
                val response = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n" + body
                sock.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
            }
        }
        try {
            val port = server.localPort
            val client = OkHttpClient()
            val req = Request.Builder()
                .url("http://127.0.0.1:$port/api/notification-ingest/transactions")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { res ->
                val decision = SyncWorker.decideAfterHttpResponse(res.code, res.isSuccessful, 1)
                assertEquals(QueueStatus.SENT, decision.nextStatus)
                assertNull(decision.errorCode)
                assertFalse(decision.shouldRetry)
            }
        } finally {
            server.close()
            worker.join(2000)
        }
    }
}
