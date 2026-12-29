package com.mymoney.collector.parser

import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test

class KakaoPilotAutoSendTest {

    private val kakao = KakaoBankParser()
    private val hana = HanaBankParser()

    private fun clearKakaoExpense(amount: Long = 4500L, title: String = "스타벅스") =
        kakao.parse(title, "2026-12-29 10:00:00 출금 ${amount}원 승인번호: AB123456", 1000L)!!

    private fun clearKakaoIncome(amount: Long = 3000L, title: String = "홍길동") =
        kakao.parse(title, "2026-12-29 10:00:00 입금 ${amount}원 승인번호: CD789012", 1000L)!!

    @Test
    fun offStateBlocksIncomeAndExpense() {
        assertFalse(AutoSendPolicy.canPilotAutoSend(false, clearKakaoExpense(4500L)))
        assertFalse(AutoSendPolicy.canPilotAutoSend(false, clearKakaoIncome(3000L)))
    }

    @Test
    fun allowsUnlimitedAmountsForClearKakaoExpenseAndIncome() {
        val largeExp = clearKakaoExpense(1_500_000L)
        assertTrue(largeExp.parserClearForPilot)
        assertEquals("EXPENSE", largeExp.txType)
        assertTrue(AutoSendPolicy.canPilotAutoSend(true, largeExp))

        val largeInc = clearKakaoIncome(3_200_000L)
        assertTrue(largeInc.parserClearForPilot)
        assertEquals("INCOME", largeInc.txType)
        assertTrue(AutoSendPolicy.canPilotAutoSend(true, largeInc))

        // Zero or negative amounts remain strictly blocked
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, largeExp.copy(amount = 0L)))
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, largeExp.copy(amount = -100L)))
    }

    @Test
    fun blocksUnclearIncomeCancelCorrectedAmbiguousPromoMissingMerchantAndOtherBanks() {
        val refundDeposit = kakao.parse("네이버페이", "2026-12-29 10:00:00 환불 입금 3,000원 승인번호: AB123456", 1000L)!!
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, refundDeposit))

        val eventDeposit = kakao.parse("카카오뱅크", "2026-12-29 10:00:00 이벤트 캐시백 입금 1,000원 승인번호: AB123456", 1000L)!!
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, eventDeposit))

        val noMerchantDeposit = kakao.parse("", "2026-12-29 10:00:00 입금 2,000원 승인번호: AB123456", 1000L)!!
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, noMerchantDeposit))

        val postTimeFallbackDeposit = kakao.parse("홍길동", "입금 2,000원", 1000L)!!
        assertTrue(postTimeFallbackDeposit.usedPostTimeFallback)
        assertFalse(postTimeFallbackDeposit.confident)
        assertEquals(
            PilotDecisionReason.PILOT_BLOCK_DUPLICATE_RISK,
            AutoSendPolicy.evaluatePilotAutoSend(true, postTimeFallbackDeposit, isRecentDuplicateFingerprint = true)
        )

        val cancel = kakao.parse("쿠팡", "2026-12-29 10:00:00 결제 취소 3,000원 승인번호: AB123456", 1000L)!!
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, cancel))

        val corrected = kakao.parse("쿠팡", "2026-12-29 10:00:00 정정 3,000원 출금 승인번호: AB123456", 1000L)!!
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, corrected))

        val ambiguous = kakao.parse("테스트", "결제 2,000원 출금 3,000원", 1000L)!!
        assertFalse(ambiguous.parserClearForPilot)
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, ambiguous))

        val unknownFlag = clearKakaoExpense(3000L).copy(reviewFlags = "|FUTURE_FLAG|")
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, unknownFlag))

        val badEventId = clearKakaoIncome(3000L).copy(eventId = "bad")
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, badEventId))

        val otherBankInc = hana.parse("홍길동", "2026-12-29 10:00:00 입금 3,000원 승인번호: AB123456", 1000L)!!
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, otherBankInc))

        // Parser itself stays UNVERIFIED and confident=false
        assertEquals(ParserStatus.UNVERIFIED, kakao.status)
        assertFalse(clearKakaoExpense(3000L).confident)
        assertFalse(clearKakaoIncome(3000L).confident)
        assertTrue(ReviewFlags.hasFlag(clearKakaoIncome(3000L).reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
    }
}
