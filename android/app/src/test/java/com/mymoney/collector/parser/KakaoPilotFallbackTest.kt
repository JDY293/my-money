package com.mymoney.collector.parser

import org.junit.Assert.*
import org.junit.Test

class KakaoPilotFallbackTest {

    private val kakao = KakaoBankParser()

    @Test
    fun extractsRealCounterpartyAndAllowsPostTimeFallbackWithDuplicateGuard() {
        val deposit = kakao.parse("입금 100원", "홍길동 → 입출금통장(1234)", 1000L)!!
        assertEquals("INCOME", deposit.txType)
        assertEquals(100L, deposit.amount)
        assertEquals("홍길동", deposit.counterparty)
        assertTrue(deposit.usedPostTimeFallback)
        assertTrue(deposit.parserClearForPilot)
        assertFalse(deposit.confident)
        assertEquals(
            PilotDecisionReason.ALLOWED,
            AutoSendPolicy.evaluatePilotAutoSend(true, deposit, isRecentDuplicateFingerprint = false)
        )

        val withdraw = kakao.parse("출금 200원", "입출금통장(1234) → 김철수", 2000L)!!
        assertEquals("EXPENSE", withdraw.txType)
        assertEquals(200L, withdraw.amount)
        assertEquals("김철수", withdraw.counterparty)
        assertTrue(withdraw.usedPostTimeFallback)
        assertTrue(withdraw.parserClearForPilot)
        assertEquals(
            PilotDecisionReason.ALLOWED,
            AutoSendPolicy.evaluatePilotAutoSend(true, withdraw, isRecentDuplicateFingerprint = false)
        )
    }

    @Test
    fun blocksTitleOnlyCounterpartyAndDuplicateFallbackRepost() {
        val missingCp = kakao.parse("입금 100원", "상세 정보 없음", 1000L)!!
        assertEquals("미확인 거래처", missingCp.counterparty)
        assertEquals(
            PilotDecisionReason.PILOT_BLOCK_COUNTERPARTY,
            AutoSendPolicy.evaluatePilotAutoSend(true, missingCp)
        )

        val first = kakao.parse("출금 500원", "입출금통장(1234) → 편의점", 1000L)!!
        val repost = kakao.parse("출금 500원", "입출금통장(1234) → 편의점", 5000L)!!
        assertNotEquals(first.eventId, repost.eventId)
        assertEquals(kakao.pilotDuplicateFingerprint(first), kakao.pilotDuplicateFingerprint(repost))
        assertEquals(
            PilotDecisionReason.PILOT_BLOCK_DUPLICATE_RISK,
            AutoSendPolicy.evaluatePilotAutoSend(true, repost, isRecentDuplicateFingerprint = true)
        )
    }

    @Test
    fun keepsFormalAutoSendStrictlyBlockedAndAllowsLargeAmountsInOperationalMode() {
        val largeDeposit = kakao.parse("입금 500,000원", "홍길동 → 입출금통장(1234)", 1000L)!!
        // Formal VERIFIED auto-send stays strictly blocked
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.UNVERIFIED, true, largeDeposit))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, largeDeposit))
        // Unlimited amount allowed in operational KakaoBank mode
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluatePilotAutoSend(true, largeDeposit))
    }
}
