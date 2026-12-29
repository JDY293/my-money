package com.mymoney.collector.parser

import com.mymoney.collector.BankNotificationListener
import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test

class DepositStabilityTest {

    private val kakao = KakaoBankParser()

    @Test
    fun depositWithApprovalNumberIsCapturedAsIncome() {
        val outcome = kakao.parseWithReason("급여", "2026-12-29 10:00:00 입금 50,000원 승인번호: AB123456", 1000L)
        assertNull(outcome.dropReason)
        assertNotNull(outcome.event)
        assertEquals("INCOME", outcome.event!!.txType)
        assertEquals(50000L, outcome.event!!.amount)
        assertFalse(outcome.event!!.confident)
        assertTrue(ReviewFlags.hasFlag(outcome.event!!.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
    }

    @Test
    fun depositWithPromoTextIsPreservedAsWeakPromoReviewRequired() {
        val outcome = kakao.parseWithReason("카카오뱅크", "이벤트 캐시백 입금 1,000원", 2000L)
        assertNull(outcome.dropReason)
        assertNotNull(outcome.event)
        assertEquals("INCOME", outcome.event!!.txType)
        assertEquals(1000L, outcome.event!!.amount)
        assertTrue(ReviewFlags.hasFlag(outcome.event!!.reviewFlags, ReviewFlags.WEAK_PROMO))
        assertFalse(outcome.event!!.confident)
    }

    @Test
    fun mixedDepositAndWithdrawKeywordsReportTypeConflictWithoutGuessing() {
        val outcome = kakao.parseWithReason("테스트", "입금 10,000원 출금 5,000원", 3000L)
        assertNull(outcome.event)
        assertEquals(ParseDropReason.TYPE_CONFLICT, outcome.dropReason)
    }

    @Test
    fun reportsStrongIgnoredTypeNullAndAmountNullReasons() {
        assertEquals(ParseDropReason.STRONG_IGNORED, kakao.parseWithReason("KB", "OTP 번호 123456", 1000L).dropReason)
        assertEquals(ParseDropReason.TYPE_NULL, kakao.parseWithReason("카카오뱅크", "현재잔액 1,000,000원", 1000L).dropReason)
        assertEquals(ParseDropReason.AMOUNT_NULL, kakao.parseWithReason("카카오뱅크", "입금 안내", 1000L).dropReason)
    }

    @Test
    fun combinesBigTextShortTextTextLinesAndSubTextWithoutLossOrDuplication() {
        val (title1, body1) = BankNotificationListener.combineNotificationExtras(
            title = "카카오뱅크",
            titleBig = "카카오뱅크",
            bigText = "2026-12-29 10:00",
            shortText = "입금 15,000원",
            textLines = null,
            subText = "홍길동"
        )
        assertEquals("카카오뱅크", title1)
        val parsed1 = kakao.parseWithReason(title1, body1, 1000L)
        assertNotNull(parsed1.event)
        assertEquals("INCOME", parsed1.event!!.txType)
        assertEquals(15000L, parsed1.event!!.amount)

        val (title2, body2) = BankNotificationListener.combineNotificationExtras(
            title = "카카오뱅크",
            titleBig = null,
            bigText = null,
            shortText = "알림",
            textLines = listOf("입금 안내", "25,000원", "입금 안내"),
            subText = null
        )
        val parsed2 = kakao.parseWithReason(title2, body2, 2000L)
        assertNotNull(parsed2.event)
        assertEquals("INCOME", parsed2.event!!.txType)
        assertEquals(25000L, parsed2.event!!.amount)
        assertTrue(body2.split("입금 안내").size == 2) // deduplicated once
    }

    @Test
    fun withdrawalRegressionRemainsIntact() {
        val outcome = kakao.parseWithReason("스타벅스", "출금 4,500원 잔액 100,000원", 4000L)
        assertNull(outcome.dropReason)
        assertNotNull(outcome.event)
        assertEquals("EXPENSE", outcome.event!!.txType)
        assertEquals(4500L, outcome.event!!.amount)
        assertFalse(outcome.event!!.confident)
    }

    @Test
    fun kakaobankAccountNameIpChulGeumDoesNotTriggerFalseTypeConflict() {
        // 1. 입금 100원 + 보내는 사람 -> 입출금통장
        val deposit = kakao.parseWithReason("입금 100원", "홍길동 → 입출금통장(1234)", 5000L)
        assertNull(deposit.dropReason)
        assertNotNull(deposit.event)
        assertEquals("INCOME", deposit.event!!.txType)
        assertEquals(100L, deposit.event!!.amount)
        assertFalse(deposit.event!!.confident)
        assertTrue(ReviewFlags.hasFlag(deposit.event!!.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

        // 2. 출금 100원 + 입출금통장 -> 받는 사람
        val withdraw = kakao.parseWithReason("출금 100원", "입출금통장(1234) → 김철수", 6000L)
        assertNull(withdraw.dropReason)
        assertNotNull(withdraw.event)
        assertEquals("EXPENSE", withdraw.event!!.txType)
        assertEquals(100L, withdraw.event!!.amount)
        assertFalse(withdraw.event!!.confident)

        // 3. 입출금통장 문구만 존재하는 경우 -> TYPE_NULL (임의 분류 금지)
        val accountOnly = kakao.parseWithReason("카카오뱅크", "입출금통장(1234) 안내", 7000L)
        assertNull(accountOnly.event)
        assertEquals(ParseDropReason.TYPE_NULL, accountOnly.dropReason)

        // 4. 실제 입금·출금 키워드가 제목에서 충돌하는 경우 -> TYPE_CONFLICT 유지
        val realConflict = kakao.parseWithReason("입금 출금 100원", "테스트", 8000L)
        assertNull(realConflict.event)
        assertEquals(ParseDropReason.TYPE_CONFLICT, realConflict.dropReason)

        // 5. 기존 정상 출금 알림 회귀
        val legacyWithdraw = kakao.parseWithReason("출금 4,500원", "스타벅스 잔액 100,000원", 9000L)
        assertNull(legacyWithdraw.dropReason)
        assertNotNull(legacyWithdraw.event)
        assertEquals("EXPENSE", legacyWithdraw.event!!.txType)
        assertEquals(4500L, legacyWithdraw.event!!.amount)
    }
}
