package com.mymoney.collector.parser

import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test

/**
 * Verifies Hana, IBK, and Woori bank parsers strictly enforce UNVERIFIED, Fail-Closed
 * counterparty handling (never saving bank name / tx header as counterparty),
 * review gates, and zero auto-send eligibility.
 *
 * NOTE: No real device notification samples exist yet for HANA, IBK, or WOORI.
 */
class HanaIbkWooriParserTest {

    private data class BankCase(
        val code: String,
        val bankName: String,
        val packageName: String,
        val parser: BaseBankParser
    )

    private val banks = listOf(
        BankCase("HANA", "하나은행", "com.kebhana.hanapush", HanaBankParser()),
        BankCase("IBK", "IBK기업은행", "com.ibk.android.ionebank", IbkBankParser()),
        BankCase("WOORI", "우리은행", "com.wooribank.smart.npib", WooriBankParser())
    )

    @Test
    fun parsersStayUnverifiedMapPackagesAndNeverAllowAutoSend() {
        for (b in banks) {
            assertEquals(ParserStatus.UNVERIFIED, b.parser.status)
            assertEquals(b.code, BankParserRegistry.findByPackage(b.packageName)?.bankCode)
            assertFalse(AutoSendPolicy.isAutoSendEligibleBank(b.code))

            val sample = b.parser.parse("스타벅스", "2026-12-29 10:00:00 출금 4,500원 승인번호: TX123456", 1000L)!!
            assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, sample))
            assertFalse(AutoSendPolicy.canPilotAutoSend(true, sample))
        }
        assertNull(BankParserRegistry.findByPackage("com.unknown.bank.app"))
    }

    @Test
    fun parsesDepositAndWithdrawalAndRejectsBankNameOrHeaderAsCounterparty() {
        for (b in banks) {
            // Explicit merchant title preserved
            val merchantExp = b.parser.parse("스타벅스", "출금 4,500원 잔액 100,000원", 1000L)!!
            assertEquals(b.code, merchantExp.bankCode)
            assertEquals("EXPENSE", merchantExp.txType)
            assertEquals(4500L, merchantExp.amount)
            assertEquals("스타벅스", merchantExp.counterparty)
            assertFalse(merchantExp.confident)

            // Bank name title -> MUST NOT be stored as counterparty
            val bankTitleInc = b.parser.parse(b.bankName, "입금 50,000원", 2000L)!!
            assertEquals("INCOME", bankTitleInc.txType)
            assertEquals(50000L, bankTitleInc.amount)
            assertEquals("미확인 거래처", bankTitleInc.counterparty)
            assertFalse(bankTitleInc.confident)

            // Transaction header title -> MUST NOT be stored as counterparty
            val headerTitle = b.parser.parse("출금 10,000원", "계좌 안내", 3000L)!!
            assertEquals("미확인 거래처", headerTitle.counterparty)

            // Blank title -> missing counterparty
            val blankTitle = b.parser.parse("", "입금 20,000원", 4000L)!!
            assertEquals("미확인 거래처", blankTitle.counterparty)
        }
    }

    @Test
    fun blocksMissingAmountAmbiguousTypeCancelCorrectionAdsAndMalformedNotices() {
        for (b in banks) {
            // Missing amount
            assertEquals(ParseDropReason.AMOUNT_NULL, b.parser.parseWithReason(b.bankName, "출금 안내", 1000L).dropReason)
            // Type failure (balance only / conflict)
            assertEquals(ParseDropReason.TYPE_NULL, b.parser.parseWithReason(b.bankName, "현재잔액 500,000원", 1000L).dropReason)
            assertEquals(ParseDropReason.TYPE_CONFLICT, b.parser.parseWithReason("테스트", "입금 10,000원 출금 5,000원", 1000L).dropReason)
            // Cancel / correction stay REVIEW_REQUIRED
            val cancel = b.parser.parseWithReason("쿠팡", "결제 취소 15,000원", 2000L).event!!
            assertEquals("CANCELED", cancel.txStatus)
            assertFalse(cancel.confident)
            val corrected = b.parser.parseWithReason("마트", "정정 8,000원 출금", 3000L).event!!
            assertEquals("CORRECTED", corrected.txStatus)
            assertFalse(corrected.confident)
            // Pure ad / OTP / malformed
            assertNull(b.parser.parse("광고", "이벤트 혜택 안내", 4000L))
            assertEquals(ParseDropReason.STRONG_IGNORED, b.parser.parseWithReason(b.bankName, "인증번호 123456", 5000L).dropReason)
            assertNull(b.parser.parse("", "", 6000L))
            // Promo + tx -> WEAK_PROMO + REVIEW_REQUIRED
            val promoTx = b.parser.parse("광고", "혜택 안내 결제 9,900원", 7000L)!!
            assertTrue(ReviewFlags.hasFlag(promoTx.reviewFlags, ReviewFlags.WEAK_PROMO))
            assertFalse(promoTx.confident)
        }
    }
}
