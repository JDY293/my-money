package com.mymoney.collector.parser

import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class AutoSendPolicyTest {

    private fun validEvent(
        bankCode: String = "KAKAOBANK",
        txType: String = "EXPENSE",
        amount: Long = 4500L,
        txStatus: String = "NORMAL",
        isCancelOrCorrection: Boolean = false,
        reviewFlags: String = "",
        confident: Boolean = true,
        eventId: String = "a".repeat(40)
    ) = ParsedTransactionEvent(
        eventId = eventId,
        bankCode = bankCode,
        txType = txType,
        amount = amount,
        occurredDate = LocalDate.of(2026, 12, 29),
        occurredAtMillis = 1000L,
        receivedAtMillis = 1000L,
        counterparty = "스타벅스",
        isCancelOrCorrection = isCancelOrCorrection,
        txStatus = txStatus,
        reviewFlags = reviewFlags,
        confidence = if (confident) 90 else 45,
        confident = confident
    )

    @Test
    fun kakaobankUnverifiedIsAlwaysBlockedAndOtherSevenBanksNeverAllowed() {
        assertEquals(ParserStatus.UNVERIFIED, KakaoBankParser().status)
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.UNVERIFIED, true, validEvent()))

        val otherBanks = listOf("TOSSBANK", "KB", "SHINHAN", "WOORI", "HANA", "NH", "IBK")
        for (bank in otherBanks) {
            assertFalse("$bank must not be eligible", AutoSendPolicy.isAutoSendEligibleBank(bank))
            assertFalse(
                "$bank must stay blocked even if VERIFIED + enabled",
                AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(bankCode = bank))
            )
        }
    }

    @Test
    fun kakaobankRequiresBothVerifiedAndExplicitAutoSendActivation() {
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, false, validEvent()))
        assertTrue(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(txType = "EXPENSE")))
        assertTrue(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(txType = "INCOME")))
    }

    @Test
    fun blocksReviewFlagsCancelRefundCorrectionInvalidFieldsAndBadEventId() {
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(reviewFlags = "|${ReviewFlags.TYPE_UNCONFIRMED}|")))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(reviewFlags = "|${ReviewFlags.AMOUNT_AMBIGUOUS}|")))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(reviewFlags = "|${ReviewFlags.WEAK_PROMO}|")))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(txStatus = "CANCELED")))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(txStatus = "CORRECTED")))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(isCancelOrCorrection = true)))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(confident = false)))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(txType = "TRANSFER")))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(amount = 0L)))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(amount = -100L)))
        assertFalse(AutoSendPolicy.canAutoSend(ParserStatus.VERIFIED, true, validEvent(eventId = "short-id")))
    }
}
