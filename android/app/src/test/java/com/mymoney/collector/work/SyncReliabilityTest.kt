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
        assertTrue(source.contains("SELECT * FROM notification_events WHERE status IN ('PENDING', 'FAILED') ORDER BY createdAt ASC LIMIT 25"))
        assertTrue(source.contains("UPDATE notification_events SET status = 'PENDING', updatedAt = :now WHERE status = 'SENDING'"))
        val findReadyLine = source.lineSequence().first { it.contains("WHERE status IN ('PENDING', 'FAILED')") }
        assertFalse(findReadyLine.contains("'SENT'"))
        assertFalse(findReadyLine.contains("'SENDING'"))
        assertFalse(findReadyLine.contains("'REVIEW_REQUIRED'"))
        assertFalse(findReadyLine.contains("'REJECTED'"))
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
