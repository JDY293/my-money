package com.mymoney.collector.parser

import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test

/**
 * Verifies Fail-Closed safety, 3-tier EventId stability, ReviewFlags, and UNVERIFIED policy
 * across the 4 priority banks: KAKAOBANK, HANA, IBK, WOORI.
 *
 * NOTE: HANA, IBK, and WOORI have no real device notification fixtures yet.
 * Synthetic messages here validate the shared BaseBankParser engine and Fail-Closed behavior only;
 * they do NOT promote any bank parser to VERIFIED.
 */
class FourBanksParserTest {

    private data class BankSpec(
        val bankCode: String,
        val packageName: String,
        val parser: BankNotificationParser
    )

    private val priorityBanks = listOf(
        BankSpec("KAKAOBANK", "com.kakaobank.channel", KakaoBankParser()),
        BankSpec("HANA", "com.kebhana.hanapush", HanaBankParser()),
        BankSpec("IBK", "com.ibk.android.ionebank", IbkBankParser()),
        BankSpec("WOORI", "com.wooribank.smart.npib", WooriBankParser())
    )

    @Test
    fun allFourBanksRemainUnverifiedAndMapToExactPackages() {
        for (spec in priorityBanks) {
            assertEquals(spec.bankCode, spec.parser.bankCode)
            assertEquals(ParserStatus.UNVERIFIED, spec.parser.status)
            assertEquals(spec.bankCode, BankParserRegistry.findByPackage(spec.packageName)?.bankCode)
        }
        assertNull(BankParserRegistry.findByPackage("com.invalid.fakebank"))
    }

    @Test
    fun normalDepositAndWithdrawalRequireReviewAndPreserveBankCode() {
        for (spec in priorityBanks) {
            val deposit = spec.parser.parse("급여", "2026-12-28 10:00 입금 50,000원", 1000L)
            assertNotNull("${spec.bankCode} deposit", deposit)
            assertEquals(spec.bankCode, deposit!!.bankCode)
            assertEquals("INCOME", deposit.txType)
            assertEquals(50000L, deposit.amount)
            assertEquals("NORMAL", deposit.txStatus)
            assertFalse(deposit.confident)
            assertTrue(ReviewFlags.hasFlag(deposit.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

            val withdrawal = spec.parser.parse("스타벅스", "2026-12-28 11:00 출금 4,500원", 2000L)
            assertNotNull("${spec.bankCode} withdrawal", withdrawal)
            assertEquals(spec.bankCode, withdrawal!!.bankCode)
            assertEquals("EXPENSE", withdrawal.txType)
            assertEquals(4500L, withdrawal.amount)
            assertEquals("NORMAL", withdrawal.txStatus)
            assertFalse(withdrawal.confident)
            assertTrue(ReviewFlags.hasFlag(withdrawal.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
        }
    }

    @Test
    fun distinguishesBalanceMissingCounterpartyMissingAmountAndAmbiguousType() {
        for (spec in priorityBanks) {
            // Balance vs transaction amount
            val withBal = spec.parser.parse("GS25", "출금 3,000원 잔액 1,234,567원", 1000L)
            assertNotNull(withBal)
            assertEquals(3000L, withBal!!.amount)
            assertFalse(withBal.confident)

            // Missing counterparty
            val noMerchant = spec.parser.parse("", "2026-12-28 12:00 입금 10,000원", 2000L)
            assertNotNull(noMerchant)
            assertEquals("미확인 거래처", noMerchant!!.counterparty)
            assertFalse(noMerchant.confident)
            assertTrue(ReviewFlags.hasFlag(noMerchant.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

            // Missing amount
            assertNull(spec.parser.parse("테스트", "출금 금액 없음", 3000L))

            // Ambiguous deposit + withdraw keywords without cancel -> dropped safely
            assertNull(spec.parser.parse("테스트", "입금 출금 5,000원", 4000L))

            // Ambiguous deposit + withdraw keywords WITH cancel -> TYPE_UNCERTAIN + REVIEW_REQUIRED
            val ambiguousCancel = spec.parser.parse("테스트", "입금 출금 취소 5,000원", 5000L)
            assertNotNull(ambiguousCancel)
            assertFalse(ambiguousCancel!!.confident)
            assertTrue(ReviewFlags.hasFlag(ambiguousCancel.reviewFlags, ReviewFlags.TYPE_UNCERTAIN))
            assertTrue(ReviewFlags.hasFlag(ambiguousCancel.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
        }
    }

    @Test
    fun filtersAdsAndUnsupportedFormatsAndFlagsCancelRefundCorrection() {
        for (spec in priorityBanks) {
            // Pure ad & unsupported formats
            assertNull(spec.parser.parse("광고", "지금 이벤트 혜택 받아가세요", 1000L))
            assertNull(spec.parser.parse("", "", 1000L))
            assertNull(spec.parser.parse(spec.bankCode, "인증번호 123456", 1000L))
            assertNull(spec.parser.parse(spec.bankCode, "현재잔액 900,000원", 1000L))
            assertNull(spec.parser.parse(spec.bankCode, "출금 -5,000원", 1000L))

            // Promo + real transaction co-occurrence -> WEAK_PROMO + REVIEW_REQUIRED
            val promoTx = spec.parser.parse("광고", "혜택 안내 결제 9,900원", 2000L)
            assertNotNull(promoTx)
            assertFalse(promoTx!!.confident)
            assertTrue(ReviewFlags.hasFlag(promoTx.reviewFlags, ReviewFlags.WEAK_PROMO))

            // Cancel / refund / correction
            val cancel = spec.parser.parse("쿠팡", "결제 취소 15,000원", 3000L)!!
            assertEquals("CANCELED", cancel.txStatus)
            assertFalse(cancel.confident)

            val refund = spec.parser.parse("네이버페이", "환불 입금 15,000원", 4000L)!!
            assertEquals("CANCELED", refund.txStatus)
            assertEquals("INCOME", refund.txType)
            assertTrue(ReviewFlags.hasFlag(refund.reviewFlags, ReviewFlags.TYPE_UNCERTAIN))

            val corrected = spec.parser.parse("마트", "정정 8,000원 출금", 5000L)!!
            assertEquals("CORRECTED", corrected.txStatus)
            assertFalse(corrected.confident)
        }
    }

    @Test
    fun tierATierBTierCEventIdStabilityAcrossAllFourBanks() {
        for (spec in priorityBanks) {
            // Tier A: approval number present -> stable across postTime changes
            val a1 = spec.parser.parse("스타벅스", "결제 4,500원 승인번호: TX123456", 1000L)!!
            val a2 = spec.parser.parse("스타벅스", "결제 4,500원 승인번호: TX123456", 999999L)!!
            assertEquals(40, a1.eventId.length)
            assertEquals(a1.eventId, a2.eventId)

            // Tier B: no approval number, body date+time present -> stable across postTime changes
            val b1 = spec.parser.parse("편의점", "2026-12-28 14:30:00 결제 2,000원", 1000L)!!
            val b2 = spec.parser.parse("편의점", "2026-12-28 14:30:00 결제 2,000원", 888888L)!!
            assertEquals(b1.eventId, b2.eventId)

            // Tier C: no approval number & no body date+time -> postTime fallback + REVIEW_REQUIRED
            val c1 = spec.parser.parse("편의점", "결제 2,000원", 1000L)!!
            val c2 = spec.parser.parse("편의점", "결제 2,000원", 2000L)!!
            assertNotEquals(c1.eventId, c2.eventId)
            assertFalse(c1.confident)
            assertTrue(ReviewFlags.hasFlag(c1.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
        }
    }
}
