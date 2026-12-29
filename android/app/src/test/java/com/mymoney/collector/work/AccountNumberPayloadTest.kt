package com.mymoney.collector.work

import com.mymoney.collector.data.NotificationEventEntity
import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.parser.IbkBankParser
import com.mymoney.collector.parser.KakaoBankParser
import com.mymoney.collector.parser.WooriBankParser
import org.junit.Assert.*
import org.junit.Test

class AccountNumberPayloadTest {

    @Test
    fun parsersExtractMaskedAccountNumbersForThreeSupportedBanks() {
        val postedAt = 1766966400000L

        val kakao = KakaoBankParser().parse(
            title = "입금 10,000원",
            text = "홍길동 → 입출금통장(1234567)",
            postedAtMillis = postedAt
        )
        assertNotNull(kakao)
        assertEquals("1234567", kakao!!.maskedAccountNumber)

        val ibk = IbkBankParser().parse(
            title = "입출금내역 알림",
            text = "[출금] 5,000원 스타벅스 070-1895**-02-***\n12/29 10:20",
            postedAtMillis = postedAt
        )
        assertNotNull(ibk)
        assertEquals("070-1895**-02-***", ibk!!.maskedAccountNumber)

        val woori = WooriBankParser().parse(
            title = "우리WON뱅킹 입출금알림",
            text = "[출금] 편의점 3,000원 1002-255-135***계좌 잔액 100,000원 12/29 11:05:12",
            postedAtMillis = postedAt
        )
        assertNotNull(woori)
        assertEquals("1002-255-135***", woori!!.maskedAccountNumber)
    }

    @Test
    fun buildIngestPayloadIncludesAccountNumberOnlyWhenPresentAndPreservesAcrossRetries() {
        val withAccount = NotificationEventEntity(
            id = 10L,
            eventId = "a".repeat(40),
            bankCode = "WOORI",
            txType = "EXPENSE",
            amount = 3000L,
            occurredDate = "2026-12-29",
            counterparty = "편의점",
            status = QueueStatus.PENDING,
            maskedAccountNumber = "1002-255-135***"
        )
        val payload = SyncWorker.buildIngestPayloadMap(withAccount)
        assertEquals("1002-255-135***", payload["maskedAccountNumber"])
        assertEquals("a".repeat(40), payload["eventId"])

        // Simulated retry copy preserves maskedAccountNumber and eventId
        val retried = withAccount.copy(status = QueueStatus.FAILED, retryCount = 2, lastError = "TIMEOUT")
        val retryPayload = SyncWorker.buildIngestPayloadMap(retried)
        assertEquals("1002-255-135***", retryPayload["maskedAccountNumber"])
        assertEquals(withAccount.eventId, retryPayload["eventId"])

        // Legacy entity with NULL maskedAccountNumber omits key cleanly
        val legacy = withAccount.copy(maskedAccountNumber = null)
        val legacyPayload = SyncWorker.buildIngestPayloadMap(legacy)
        assertFalse(legacyPayload.containsKey("maskedAccountNumber"))
    }
}
