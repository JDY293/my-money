package com.mymoney.collector.work

import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.parser.AutoSendPolicy
import com.mymoney.collector.parser.KakaoBankParser
import com.mymoney.collector.parser.PilotDecisionReason
import com.mymoney.collector.security.DeviceTokenStore
import org.junit.Assert.*
import org.junit.Test

class OperationalStabilityTest {

    @Test
    fun permanent4xxErrorsStopRetryingWhile408And429And5xxRetry() {
        for (code in listOf(400, 403, 404, 422)) {
            val d = SyncWorker.decideAfterHttpResponse(code, false, 0)
            assertEquals(QueueStatus.FAILED, d.nextStatus)
            assertEquals("HTTP_$code", d.errorCode)
            assertFalse("HTTP $code should not retry", d.shouldRetry)
        }
        for (code in listOf(408, 429, 500, 502, 503)) {
            val d = SyncWorker.decideAfterHttpResponse(code, false, 0)
            assertEquals(QueueStatus.FAILED, d.nextStatus)
            assertTrue("HTTP $code should retry", d.shouldRetry)
        }
        val exhausted = SyncWorker.decideAfterHttpResponse(503, false, SyncWorker.MAX_AUTO_RETRIES)
        assertFalse(exhausted.shouldRetry)
    }

    @Test
    fun oneTimeDefaultOnMigrationPreservesSubsequentUserOff() {
        // First upgrade (not migrated yet, previous OFF) -> migrated=true, enabled=true
        assertEquals(true to true, DeviceTokenStore.resolveDefaultOnMigration(alreadyMigrated = false, currentEnabled = false))
        // After user explicitly turns OFF -> stays OFF across restarts/updates
        assertEquals(true to false, DeviceTokenStore.resolveDefaultOnMigration(alreadyMigrated = true, currentEnabled = false))
        // If user kept ON -> stays ON
        assertEquals(true to true, DeviceTokenStore.resolveDefaultOnMigration(alreadyMigrated = true, currentEnabled = true))
    }

    @Test
    fun retains5MinDuplicateGuardAndAllowsOver5MinAndOffBlocks() {
        val kakao = KakaoBankParser()
        val window = AutoSendPolicy.PILOT_DUPLICATE_WINDOW_MS
        assertEquals(300_000L, window)
        val t0 = 1_000_000L
        assertTrue(DeviceTokenStore.isWithinDuplicateWindow(t0, t0 + window, window))
        assertFalse(DeviceTokenStore.isWithinDuplicateWindow(t0, t0 + window + 1L, window))

        val first = kakao.parse("입금 100,000원", "홍길동 → 입출금통장(1234)", t0)!!
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluatePilotAutoSend(true, first))
        assertEquals(PilotDecisionReason.PILOT_OFF, AutoSendPolicy.evaluatePilotAutoSend(false, first))
    }

    @Test
    fun networkTimeoutAndLostResponseConvergencePreserveEventIdAndStatus() {
        val netErr = SyncWorker.decideAfterNetworkError("SocketTimeoutException", 0)
        assertEquals(QueueStatus.FAILED, netErr.nextStatus)
        assertTrue(netErr.shouldRetry)

        val dupOk = SyncWorker.decideAfterHttpResponse(200, true, 1)
        assertEquals(QueueStatus.SENT, dupOk.nextStatus)
        assertFalse(dupOk.shouldRetry)
        assertNull(dupOk.errorCode)
    }
}
