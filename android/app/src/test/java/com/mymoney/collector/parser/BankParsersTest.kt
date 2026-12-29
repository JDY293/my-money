package com.mymoney.collector.parser

import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.data.ReviewFlags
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

    @Test
    fun extractsTransactionAmountAcrossMultipleLabeledAmounts() {
        val parser = KakaoBankParser()

        // 1. 누적 사용액이 거래 금액보다 먼저 나오는 알림
        val cum = parser.parse("스타벅스", "누적사용액 150,000원 결제 4,500원", 1000L)
        assertNotNull(cum)
        assertEquals(4500L, cum!!.amount)
        assertFalse(cum.confident)

        // 2. 출금 가능 금액이 거래 금액보다 먼저 나오는 알림
        val avail = parser.parse("카카오뱅크", "출금가능금액 500,000원 출금 12,000원", 2000L)
        assertNotNull(avail)
        assertEquals(12000L, avail!!.amount)
        assertFalse(avail.confident)

        // 3. 할인 금액과 실제 결제 금액이 함께 있는 알림
        val discount = parser.parse("배달의민족", "할인금액 2,000원 결제 18,000원", 3000L)
        assertNotNull(discount)
        assertEquals(18000L, discount!!.amount)
        assertFalse(discount.confident)

        // 4. 결제 예정 금액과 실제 결제 금액이 함께 있는 알림
        val expected = parser.parse("쿠팡", "결제예정금액 320,000원 결제 29,900원", 4000L)
        assertNotNull(expected)
        assertEquals(29900L, expected!!.amount)
        assertFalse(expected.confident)

        // 5. 잔액과 실제 거래 금액이 함께 있는 알림
        val withBal = parser.parse("편의점", "잔액 100,000원 출금 3,500원", 5000L)
        assertNotNull(withBal)
        assertEquals(3500L, withBal!!.amount)
        assertFalse(withBal.confident)

        // 6. 구분 불가능한 복수 금액 후보 -> REVIEW_REQUIRED(낮은 confidence)
        val ambiguous = parser.parse("테스트", "결제 5,000원 출금 7,000원", 6000L)
        assertNotNull(ambiguous)
        assertFalse(ambiguous!!.confident)
        assertEquals(35, ambiguous.confidence)

        // 7. 천 단위 쉼표 금액 및 음수 비정상 금액 방어
        val comma = parser.parse("월세", "출금 1,234,567원", 7000L)
        assertNotNull(comma)
        assertEquals(1234567L, comma!!.amount)
        assertNull(parser.parse("오류", "출금 -4,500원", 8000L))
    }

    @Test
    fun filtersStrongNonTxKeywordsWithoutDroppingPromoContainingTransactions() {
        val parser = KakaoBankParser()

        // 1. 쿠폰 문구가 포함된 정상 결제
        val coupon = parser.parse("스타벅스", "쿠폰 적용 결제 4,500원", 1000L)
        assertNotNull(coupon)
        assertEquals(4500L, coupon!!.amount)
        assertFalse(coupon.confident)

        // 2. 할인 문구가 포함된 정상 결제
        val discount = parser.parse("올리브영", "할인 결제 15,000원", 2000L)
        assertNotNull(discount)
        assertEquals(15000L, discount!!.amount)
        assertFalse(discount.confident)

        // 3. 이벤트 문구가 포함된 정상 입금
        val eventDeposit = parser.parse("카카오뱅크", "이벤트 캐시백 입금 1,000원", 3000L)
        assertNotNull(eventDeposit)
        assertEquals(1000L, eventDeposit!!.amount)
        assertEquals("INCOME", eventDeposit.txType)
        assertFalse(eventDeposit.confident)

        // 4. 순수 광고 알림 무시
        assertNull(parser.parse("광고", "지금 이벤트 혜택 받아가세요", 4000L))
        // 5. OTP 알림 무시
        assertNull(parser.parse("KB", "OTP 번호 123456 입력", 5000L))
        // 6. 비밀번호 안내 무시
        assertNull(parser.parse("신한", "비밀번호 5회 오류 안내", 6000L))

        // 7. 광고 문구와 실제 거래 패턴 동시 존재 -> 누락하지 않고 REVIEW_REQUIRED
        val adAndTx = parser.parse("광고", "혜택 안내 10,000원 결제 완료", 7000L)
        assertNotNull(adAndTx)
        assertEquals(10000L, adAndTx!!.amount)
        assertFalse(adAndTx.confident)
        assertEquals(35, adAndTx.confidence)
    }

    @Test
    fun classifiesCancelAndRefundTypesSafely() {
        val parser = KakaoBankParser()

        // 1. 명확한 카드 결제 취소
        val cardCancel = parser.parse("쿠팡", "결제 취소 25,000원", 1000L)
        assertNotNull(cardCancel)
        assertEquals("EXPENSE", cardCancel!!.txType)
        assertEquals("CANCELED", cardCancel.txStatus)
        assertFalse(cardCancel.confident)

        // 2. 명확한 출금 취소
        val wdCancel = parser.parse("카카오뱅크", "출금 취소 12,000원", 2000L)
        assertNotNull(wdCancel)
        assertEquals("EXPENSE", wdCancel!!.txType)
        assertEquals("CANCELED", wdCancel.txStatus)
        assertFalse(wdCancel.confident)

        // 3. 명확한 입금 취소
        val depCancel = parser.parse("카카오뱅크", "입금 취소 30,000원", 3000L)
        assertNotNull(depCancel)
        assertEquals("INCOME", depCancel!!.txType)
        assertEquals("CANCELED", depCancel.txStatus)
        assertFalse(depCancel.confident)

        // 4. 환불 입금 -> REVIEW_REQUIRED
        val refundDeposit = parser.parse("네이버페이", "환불 입금 15,000원", 4000L)
        assertNotNull(refundDeposit)
        assertEquals("INCOME", refundDeposit!!.txType)
        assertEquals("CANCELED", refundDeposit.txStatus)
        assertFalse(refundDeposit.confident)
        assertEquals(35, refundDeposit.confidence)

        // 5. 입금·출금 유형이 불명확한 취소 -> REVIEW_REQUIRED(낮은 confidence)
        val unclearCancel = parser.parse("카카오뱅크", "취소 9,900원", 5000L)
        assertNotNull(unclearCancel)
        assertEquals("CANCELED", unclearCancel!!.txStatus)
        assertFalse(unclearCancel.confident)
        assertEquals(35, unclearCancel.confidence)

        // 6. 입금과 출금 키워드가 동시에 나타나는 취소 -> REVIEW_REQUIRED(낮은 confidence)
        val conflictCancel = parser.parse("카카오뱅크", "결제 취소 환불 입금 8,000원", 6000L)
        assertNotNull(conflictCancel)
        assertEquals("CANCELED", conflictCancel!!.txStatus)
        assertFalse(conflictCancel.confident)
        assertEquals(35, conflictCancel.confidence)
    }

    @Test
    fun emitsExpectedReviewFlagsForAmbiguousTypePromoAndUnverifiedEvents() {
        val parser = KakaoBankParser()

        val ambiguous = parser.parse("테스트", "결제 5,000원 출금 7,000원", 1000L)!!
        assertTrue(ReviewFlags.hasFlag(ambiguous.reviewFlags, ReviewFlags.AMOUNT_AMBIGUOUS))
        assertTrue(ReviewFlags.hasFlag(ambiguous.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

        val conflict = parser.parse("카카오뱅크", "결제 취소 환불 입금 8,000원", 2000L)!!
        assertTrue(ReviewFlags.hasFlag(conflict.reviewFlags, ReviewFlags.TYPE_UNCERTAIN))
        assertTrue(ReviewFlags.hasFlag(conflict.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

        val promo = parser.parse("광고", "혜택 안내 10,000원 결제 완료", 3000L)!!
        assertTrue(ReviewFlags.hasFlag(promo.reviewFlags, ReviewFlags.WEAK_PROMO))
        assertTrue(ReviewFlags.hasFlag(promo.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))

        val normalUnverified = parser.parse("스타벅스", "4,500원 결제", 4000L)!!
        assertTrue(ReviewFlags.hasFlag(normalUnverified.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
        assertFalse(ReviewFlags.hasFlag(normalUnverified.reviewFlags, ReviewFlags.AMOUNT_AMBIGUOUS))
        assertFalse(ReviewFlags.hasFlag(normalUnverified.reviewFlags, ReviewFlags.WEAK_PROMO))
    }

    @Test
    fun tierA_approvalNumberProducesStableEventIdAcrossDifferentPostTimes() {
        val kakao = KakaoBankParser()
        val kb = KbBankParser()

        val e1 = kakao.parse("스타벅스", "결제 4,500원 승인번호: AB12-3456", 1000L)!!
        val e2 = kakao.parse("스타벅스", "결제 4,500원 승인번호: ab123456", 999999L)!!
        val diffBank = kb.parse("스타벅스", "결제 4,500원 승인번호: AB12-3456", 1000L)!!
        val canceled = kakao.parse("스타벅스", "결제 취소 4,500원 승인번호: AB12-3456", 1000L)!!
        val corrected = kakao.parse("스타벅스", "결제 정정 4,500원 승인번호: AB12-3456", 1000L)!!

        assertEquals(40, e1.eventId.length)
        assertTrue(e1.eventId.matches(Regex("^[0-9a-f]{40}$")))
        assertEquals(e1.eventId, e2.eventId)
        assertNotEquals(e1.eventId, diffBank.eventId)
        assertNotEquals(e1.eventId, canceled.eventId)
        assertNotEquals(canceled.eventId, corrected.eventId)

        // Same approval number with different amount or counterparty must NOT collide
        val diffAmount = kakao.parse("스타벅스", "결제 9,000원 승인번호: AB12-3456", 1000L)!!
        val diffMerchant = kakao.parse("투썸플레이스", "결제 4,500원 승인번호: AB12-3456", 1000L)!!
        val normMerchant = kakao.parse("스타벅스!", "결제 4,500원 승인번호: AB12-3456", 2000L)!!
        assertNotEquals(e1.eventId, diffAmount.eventId)
        assertNotEquals(e1.eventId, diffMerchant.eventId)
        assertEquals(e1.eventId, normMerchant.eventId)
    }

    @Test
    fun tierB_bodyDateTimeAndCounterpartyPreventRepostDuplicatesAndCollisions() {
        val parser = KakaoBankParser()

        val r1 = parser.parse("GS25!", "2026-12-28 14:30:05 결제 2,500원", 1000L)!!
        val r2 = parser.parse("gs25", "2026-12-28 14:30:05 결제 2,500원", 888888L)!!
        val diffTime = parser.parse("GS25", "2026-12-28 14:30:06 결제 2,500원", 1000L)!!
        val diffMerchant = parser.parse("CU", "2026-12-28 14:30:05 결제 2,500원", 1000L)!!
        val shortDt1 = parser.parse("카페", "12/28 09:15 결제 4,000원", 1000L)!!
        val shortDt2 = parser.parse("카페", "12/28 09:15 결제 4,000원", 555555L)!!

        assertEquals(r1.eventId, r2.eventId)
        assertNotEquals(r1.eventId, diffTime.eventId)
        assertNotEquals(r1.eventId, diffMerchant.eventId)
        assertEquals(shortDt1.eventId, shortDt2.eventId)

        // MM/DD year inference across different years and year-end delayed delivery
        val jan2026Millis = java.time.ZonedDateTime.of(2026, 1, 2, 10, 0, 0, 0, java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()
        val dec2025Millis = java.time.ZonedDateTime.of(2025, 12, 31, 23, 55, 0, 0, java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()
        val dec2026Millis = java.time.ZonedDateTime.of(2026, 12, 31, 23, 55, 0, 0, java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()

        val delayedDec2025 = parser.parse("편의점", "12/31 23:50 결제 3,000원", jan2026Millis)!!
        val onTimeDec2025 = parser.parse("편의점", "12/31 23:50 결제 3,000원", dec2025Millis)!!
        val onTimeDec2026 = parser.parse("편의점", "12/31 23:50 결제 3,000원", dec2026Millis)!!

        assertEquals(onTimeDec2025.eventId, delayedDec2025.eventId)
        assertNotEquals(onTimeDec2025.eventId, onTimeDec2026.eventId)
        assertFalse(delayedDec2025.confident)
        assertTrue(ReviewFlags.hasFlag(delayedDec2025.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
    }

    @Test
    fun tierC_incompleteNotificationFallsBackToPostTimeAndForcesReviewRequired() {
        val parser = KakaoBankParser()

        val missingDt = parser.parse("스타벅스", "결제 4,500원", 1000L)!!
        val missingDtLater = parser.parse("스타벅스", "결제 4,500원", 2000L)!!
        val missingMerchant = parser.parse("", "2026-12-28 14:30 결제 4,500원", 1000L)!!

        assertNotEquals(missingDt.eventId, missingDtLater.eventId)
        assertFalse(missingDt.confident)
        assertTrue(ReviewFlags.hasFlag(missingDt.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
        assertFalse(missingMerchant.confident)
        assertTrue(ReviewFlags.hasFlag(missingMerchant.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED))
    }
}
