package com.mymoney.collector.parser

import com.mymoney.collector.data.QueueStatus
import org.junit.Assert.*
import org.junit.Test

class BankParsersTest {

    @Test
    fun ignoresOtpAndPromotionalNotifications() {
        val parser = KakaoBankParser()
        assertNull(parser.parse("카카오뱅크", "인증번호 [123456]을 입력해주세요.", 1000L))
        assertNull(parser.parse("카카오뱅크", "광고: 지금 이벤트 참여하고 5,000원 받으세요", 2000L))
    }

    @Test
    fun distinguishesBalanceFromTransactionAmountAndIgnoresBalanceOnly() {
        val parser = KakaoBankParser()
        assertNull(parser.parse("카카오뱅크", "현재잔액 1,234,567원", 1000L))

        val parsed = parser.parse("스타벅스", "출금 4,500원 잔액 1,230,067원", 3000L)
        assertNotNull(parsed)
        assertEquals(4500L, parsed!!.amount)
        assertEquals("EXPENSE", parsed.txType)
        assertFalse(parsed.confident)
    }

    @Test
    fun handlesMissingCounterpartyCancelAndDateExtraction() {
        val parser = ShinhanBankParser()
        val missingMerchant = parser.parse("", "2026-12-28 12,000원 입금", 4000L)
        assertNotNull(missingMerchant)
        assertEquals("미확인 거래처", missingMerchant!!.counterparty)
        assertEquals("INCOME", missingMerchant.txType)
        assertEquals(2026, missingMerchant.occurredDate.year)

        val canceled = parser.parse("쿠팡", "승인 취소 25,000원", 5000L)
        assertNotNull(canceled)
        assertTrue(canceled!!.isCancelOrCorrection)
        assertEquals("CANCELED", canceled.txStatus)
        assertFalse(canceled.confident)

        val corrected = KakaoBankParser().parse("카카오뱅크", "정정 10,000원 출금", 6000L)
        assertNotNull(corrected)
        assertTrue(corrected!!.isCancelOrCorrection)
        assertEquals("CORRECTED", corrected.txStatus)
        assertFalse(corrected.confident)

        val normal = KakaoBankParser().parse("스타벅스", "4,500원 결제", 7000L)
        assertNotNull(normal)
        assertEquals("NORMAL", normal!!.txStatus)
        assertFalse(normal.confident)
    }

    @Test
    fun handlesMalformedNotificationsSafely() {
        val parser = KbBankParser()
        assertNull(parser.parse("", "", 1000L))
        assertNull(parser.parse("KB", "금액 없음 출금", 1000L))
        assertNull(parser.parse("KB", "0원 출금", 1000L))
    }

    @Test
    fun generatesDeterministicEventIds() {
        val parser = TossBankParser()
        val a = parser.parse("GS25", "2,000원 결제", 55555L)!!
        val b = parser.parse("GS25", "2,000원 결제", 55555L)!!
        val c = parser.parse("GS25", "2,000원 결제", 55556L)!!
        assertEquals(a.eventId, b.eventId)
        assertNotEquals(a.eventId, c.eventId)
    }

    @Test
    fun registryContainsAllEightBanksMarkedUnverifiedAndReviewStatusesExist() {
        assertEquals(8, BankParserRegistry.all.size)
        assertTrue(BankParserRegistry.all.all { it.status == ParserStatus.UNVERIFIED })
        assertEquals("REVIEW_REQUIRED", QueueStatus.REVIEW_REQUIRED)
        assertEquals("REJECTED", QueueStatus.REJECTED)
        val expectedCodes = setOf("KAKAOBANK", "TOSSBANK", "KB", "SHINHAN", "WOORI", "HANA", "NH", "IBK")
        assertEquals(expectedCodes, BankParserRegistry.all.map { it.bankCode }.toSet())
        assertEquals("KAKAOBANK", BankParserRegistry.findByPackage("com.kakaobank.channel")?.bankCode)
        assertEquals("TOSSBANK", BankParserRegistry.findByPackage("viva.republica.toss")?.bankCode)
        assertNull(BankParserRegistry.findByPackage("com.unknown.app"))
    }
}
