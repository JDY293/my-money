package com.mymoney.collector.parser

import org.junit.Assert.*
import org.junit.Test

class FailureAnalysisRegressionTest {

    private val postedAt = 1766966400000L

    @Test
    fun typeConflictAvoidedForNonDirectionalAvailabilityAndAccountLabels() {
        val kakao = KakaoBankParser()
        val outcome = kakao.parseWithReason(
            title = "입출금알림",
            text = "입금 10,000원 홍길동 → 입출금통장(1234567)\n출금가능금액 500,000원",
            postedAtMillis = postedAt
        )
        assertNull(outcome.dropReason)
        assertNotNull(outcome.event)
        assertEquals("INCOME", outcome.event!!.txType)
        assertEquals(10000L, outcome.event!!.amount)
        assertEquals("1234567", outcome.event!!.maskedAccountNumber)
    }

    @Test
    fun amountExtractedWhenWonUnitIsOmittedWithoutConfusingBalance() {
        val kakao = KakaoBankParser()
        val deposit = kakao.parseWithReason(
            title = "입금 5,000",
            text = "홍길동 → 입출금통장(1234567)\n잔액 1,234,567원",
            postedAtMillis = postedAt
        )
        assertNull(deposit.dropReason)
        assertEquals("INCOME", deposit.event!!.txType)
        assertEquals(5000L, deposit.event!!.amount)

        val withdraw = kakao.parseWithReason(
            title = "출금 3,200",
            text = "입출금통장(1234567) → 편의점\n잔액 1,231,367원",
            postedAtMillis = postedAt
        )
        assertNull(withdraw.dropReason)
        assertEquals("EXPENSE", withdraw.event!!.txType)
        assertEquals(3200L, withdraw.event!!.amount)
    }

    @Test
    fun missingTransactionAmountStillDropsAsAmountNullNeverUsingBalance() {
        val kakao = KakaoBankParser()
        val outcome = kakao.parseWithReason(
            title = "입금 알림",
            text = "잔액 1,234,567원",
            postedAtMillis = postedAt
        )
        assertNull(outcome.event)
        assertEquals(ParseDropReason.AMOUNT_NULL, outcome.dropReason)
    }

    @Test
    fun wooriHandlesOptionalSecondsAndDoesNotForceAmountNullOnVariation() {
        val woori = WooriBankParser()
        val noSeconds = woori.parseWithReason(
            title = "우리WON뱅킹 입출금알림",
            text = "[출금] 카페 4,500원 1002-255-135***계좌 잔액 95,500원 12/29 14:20",
            postedAtMillis = postedAt
        )
        assertNull(noSeconds.dropReason)
        assertEquals("EXPENSE", noSeconds.event!!.txType)
        assertEquals(4500L, noSeconds.event!!.amount)
        assertEquals("1002-255-135***", noSeconds.event!!.maskedAccountNumber)

        val withoutBalanceLine = woori.parseWithReason(
            title = "우리WON뱅킹 입출금알림",
            text = "[입금] 홍길동 12,000원",
            postedAtMillis = postedAt
        )
        // Intentional Fail-Closed contract: unstructured Woori alert missing balance/account stays AMOUNT_NULL
        assertNull(withoutBalanceLine.event)
        assertEquals(ParseDropReason.AMOUNT_NULL, withoutBalanceLine.dropReason)
    }

    @Test
    fun genuineConflictingDirectionsStillFailClosedAsTypeConflict() {
        val kakao = KakaoBankParser()
        val outcome = kakao.parseWithReason(
            title = "알림",
            text = "입금 5,000원 출금 5,000원",
            postedAtMillis = postedAt
        )
        assertNull(outcome.event)
        assertEquals(ParseDropReason.TYPE_CONFLICT, outcome.dropReason)
    }
}
