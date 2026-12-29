package com.mymoney.collector.parser

import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Tests reproducing the real IBK (deposit/withdraw) and Woori (withdraw) notification
 * structures using strictly synthetic/anonymized placeholder values (NO real PII).
 * All parsers remain ParserStatus.UNVERIFIED and blocked from auto-send.
 */
class IbkWooriRealSampleParserTest {

    private val ibk = IbkBankParser()
    private val woori = WooriBankParser()
    private val hana = HanaBankParser()
    private val postedMillis = ZonedDateTime.of(2026, 12, 29, 14, 30, 0, 0, ZoneId.of("Asia/Seoul"))
        .toInstant().toEpochMilli()

    @Test
    fun ibkParsesDepositAndWithdrawSeparatingCounterpartyAndMaskedAccount() {
        val dep = ibk.parseWithReason("입출금내역 알림", "[입금] 5,000원 가나다 123-***-456\n12/29 14:20", postedMillis)
        assertNull(dep.dropReason)
        assertNotNull(dep.event)
        assertEquals("IBK", dep.event!!.bankCode)
        assertEquals("INCOME", dep.event!!.txType)
        assertEquals(5000L, dep.event!!.amount)
        assertEquals("가나다", dep.event!!.counterparty)
        assertFalse(dep.event!!.counterparty.contains("*"))
        assertFalse(dep.event!!.counterparty.contains("123"))
        assertFalse(dep.event!!.confident)
        assertTrue(ReviewFlags.hasFlag(dep.event!!.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

        val wd = ibk.parseWithReason("입출금내역 알림", "[출금] 5,000원 라마바 010-***-999\n12/29 14:21", postedMillis)
        assertNull(wd.dropReason)
        assertNotNull(wd.event)
        assertEquals("EXPENSE", wd.event!!.txType)
        assertEquals(5000L, wd.event!!.amount)
        assertEquals("라마바", wd.event!!.counterparty)
        assertFalse(wd.event!!.counterparty.contains("*"))
        assertFalse(wd.event!!.confident)

        // Merchant name containing digits must NOT be stripped
        val numericName = ibk.parseWithReason("입출금내역 알림", "[출금] 3,500원 카페24 123-***-789\n12/29 14:22", postedMillis)
        assertEquals("카페24", numericName.event!!.counterparty)

        // Missing year keeps EventId deterministic for same MM/DD HH:mm across postTimes & forces review
        val repost = ibk.parseWithReason("입출금내역 알림", "[입금] 5,000원 가나다 123-***-456\n12/29 14:20", postedMillis + 60_000L)
        assertEquals(dep.event!!.eventId, repost.event!!.eventId)
    }

    @Test
    fun ibkHandlesMissingFieldsCancelAdsAndIsolation() {
        assertEquals(ParseDropReason.AMOUNT_NULL, ibk.parseWithReason("입출금내역 알림", "[출금] 가나다\n12/29 14:20", postedMillis).dropReason)
        assertEquals(ParseDropReason.TYPE_NULL, ibk.parseWithReason("입출금내역 알림", "5,000원 안내", postedMillis).dropReason)
        assertEquals(ParseDropReason.STRONG_IGNORED, ibk.parseWithReason("IBK기업은행", "OTP 123456", postedMillis).dropReason)
        assertNull(ibk.parse("광고", "이벤트 혜택 안내", postedMillis))

        val cancel = ibk.parseWithReason("입출금내역 알림", "[출금] 취소 5,000원 가나다\n12/29 14:25", postedMillis)
        assertNotNull(cancel.event)
        assertEquals("CANCELED", cancel.event!!.txStatus)
        assertFalse(cancel.event!!.confident)

        // IBK must stay blocked from auto-send
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, cancel.event!!))
        assertFalse(AutoSendPolicy.canPilotAutoSend(true, cancel.event!!))
    }

    @Test
    fun wooriParsesWithdrawSeparatingAmountMaskedAccountAndBalance() {
        val wd = woori.parseWithReason(
            "우리WON뱅킹 입출금알림",
            "[출금] 가나다상점 5,000원 1002-***-123456 계좌 잔액 123,456원 12/29 14:25:30",
            postedMillis
        )
        assertNull(wd.dropReason)
        assertNotNull(wd.event)
        assertEquals("WOORI", wd.event!!.bankCode)
        assertEquals("EXPENSE", wd.event!!.txType)
        assertEquals(5000L, wd.event!!.amount) // MUST be 5,000, NOT balance 123,456
        assertEquals("가나다상점", wd.event!!.counterparty)
        assertFalse(wd.event!!.counterparty.contains("*"))
        assertFalse(wd.event!!.counterparty.contains("1002"))
        assertFalse(wd.event!!.confident)
        assertTrue(ReviewFlags.hasFlag(wd.event!!.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

        // Same MM/DD HH:mm:ss repost produces deterministic EventId
        val repost = woori.parseWithReason(
            "우리WON뱅킹 입출금알림",
            "[출금] 가나다상점 5,000원 1002-***-123456 계좌 잔액 123,456원 12/29 14:25:30",
            postedMillis + 30_000L
        )
        assertEquals(wd.event!!.eventId, repost.event!!.eventId)
    }

    @Test
    fun wooriRejectsIncompleteWithdrawAndKeepsOtherBanksUnverified() {
        // Missing balance -> must NOT guess amount
        assertEquals(
            ParseDropReason.AMOUNT_NULL,
            woori.parseWithReason("우리WON뱅킹 입출금알림", "[출금] 가나다상점 5,000원 1002-***-123456 12/29 14:25:30", postedMillis).dropReason
        )
        // Missing amount
        assertEquals(
            ParseDropReason.AMOUNT_NULL,
            woori.parseWithReason("우리WON뱅킹 입출금알림", "[출금] 가나다상점 1002-***-123456 계좌 잔액 123,456원 12/29 14:25:30", postedMillis).dropReason
        )
        // Cancel / ad / OTP
        val cancel = woori.parseWithReason("우리WON뱅킹 입출금알림", "[출금] 취소 5,000원 가나다상점", postedMillis)
        assertNotNull(cancel.event)
        assertEquals("CANCELED", cancel.event!!.txStatus)
        assertFalse(cancel.event!!.confident)
        assertNull(woori.parse("광고", "이벤트 혜택 안내", postedMillis))
        assertEquals(ParseDropReason.STRONG_IGNORED, woori.parseWithReason("우리은행", "인증번호 123456", postedMillis).dropReason)

        // All three banks stay UNVERIFIED and blocked from auto-send
        assertEquals(ParserStatus.UNVERIFIED, ibk.status)
        assertEquals(ParserStatus.UNVERIFIED, woori.status)
        assertEquals(ParserStatus.UNVERIFIED, hana.status)
        assertFalse(AutoSendPolicy.isAutoSendEligibleBank("IBK"))
        assertFalse(AutoSendPolicy.isAutoSendEligibleBank("WOORI"))
        assertFalse(AutoSendPolicy.isAutoSendEligibleBank("HANA"))
    }
}
