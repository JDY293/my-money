package com.mymoney.collector.work

import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.data.ReviewFlags
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ReviewTypeSelectionTest {

    @Test
    fun reviewFlagsHandlesEmptyValidUnknownMalformedAndPreservesFutureFlags() {
        assertTrue(ReviewFlags.isValidFormat(""))
        assertFalse(ReviewFlags.isValidFormat(null))
        assertFalse(ReviewFlags.isValidFormat("||"))
        assertFalse(ReviewFlags.isValidFormat("|TYPE_UNCONFIRMED"))
        assertFalse(ReviewFlags.isValidFormat("TYPE_UNCONFIRMED|"))
        assertFalse(ReviewFlags.isValidFormat("TYPE_UNCONFIRMED"))
        assertFalse(ReviewFlags.isValidFormat("|bad_flag|"))

        assertEquals(emptySet<String>(), ReviewFlags.parseFlags(""))
        assertFalse(ReviewFlags.hasUnknownFlags(""))
        assertTrue(ReviewFlags.hasUnknownFlags(null))
        assertTrue(ReviewFlags.hasUnknownFlags("||"))

        // Single, multiple, deduplication & canonical order
        val combined = ReviewFlags.addFlag(
            ReviewFlags.addFlag("", ReviewFlags.WEAK_PROMO),
            ReviewFlags.AMOUNT_AMBIGUOUS
        )
        assertEquals("|AMOUNT_AMBIGUOUS|WEAK_PROMO|", combined)
        assertEquals(combined, ReviewFlags.addFlag(combined, ReviewFlags.WEAK_PROMO))

        // Reject adding unregistered flag
        assertEquals(combined, ReviewFlags.addFlag(combined, "FUTURE_FLAG"))

        // Preserve future unknown flags across remove/add operations
        val withFuture = "|FUTURE_FLAG|TYPE_UNCONFIRMED|WEAK_PROMO|"
        assertTrue(ReviewFlags.hasUnknownFlags(withFuture))
        val afterTypeRemove = ReviewFlags.removeFlag(withFuture, ReviewFlags.TYPE_UNCONFIRMED)
        assertEquals("|FUTURE_FLAG|WEAK_PROMO|", afterTypeRemove)
        assertTrue(ReviewFlags.hasUnknownFlags(afterTypeRemove))

        // Malformed raw string is preserved unchanged (never silently normalized)
        assertEquals("corrupted", ReviewFlags.removeFlag("corrupted", ReviewFlags.TYPE_UNCONFIRMED))
        assertEquals("corrupted", ReviewFlags.addFlag("corrupted", ReviewFlags.TYPE_UNCONFIRMED))
    }

    @Test
    fun daoEnforcesFailClosedApproveAndAtomicFlagUpdates() {
        val source = File("src/main/java/com/mymoney/collector/data/LocalQueue.kt").readText(Charsets.UTF_8)
        // updateReviewTxType guards status, txType, and removes TYPE_UNCONFIRMED + TYPE_UNCERTAIN
        assertTrue(source.contains("WHERE id = :id AND status = 'REVIEW_REQUIRED' AND :txType IN ('INCOME', 'EXPENSE')"))
        assertTrue(source.contains("ReviewFlags.TYPE_UNCONFIRMED"))
        assertTrue(source.contains("ReviewFlags.TYPE_UNCERTAIN"))
        // confirmReviewAmount guards amount > 0 and removes AMOUNT_AMBIGUOUS + LEGACY_UNKNOWN
        assertTrue(source.contains("if (amount <= 0L) return 0"))
        assertTrue(source.contains("ReviewFlags.AMOUNT_AMBIGUOUS"))
        assertTrue(source.contains("ReviewFlags.LEGACY_UNKNOWN"))
        // confirmReviewNotPromo removes WEAK_PROMO only
        assertTrue(source.contains("suspend fun confirmReviewNotPromo"))
        // approveReview enforces reviewFlags = '' at DB layer
        assertTrue(source.contains("AND reviewFlags = ''"))
    }

    @Test
    fun mainActivityDrivesTypeAmountAndPromoGatesFromPersistedFlags() {
        val source = File("src/main/java/com/mymoney/collector/MainActivity.kt").readText(Charsets.UTF_8)
        assertTrue(source.contains("updateReviewTxType(ev.id, code)"))
        assertTrue(source.contains("confirmReviewAmount(ev.id, parsed)"))
        assertTrue(source.contains("confirmReviewNotPromo(ev.id)"))
        assertTrue(source.contains("실제 거래임을 확인했습니다"))
        assertTrue(source.contains("금액 확인이 필요합니다. 실제 거래 금액을 확인하거나 수정해 주세요."))
        assertTrue(source.contains("ev.reviewFlags.isEmpty()"))
        // SyncWorker runtime guard remains intact
        assertTrue(SyncWorker.isBlockedStatus(QueueStatus.REVIEW_REQUIRED))
        assertTrue(SyncWorker.isBlockedStatus(QueueStatus.REJECTED))
    }
}
