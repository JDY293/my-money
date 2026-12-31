package com.mymoney.collector.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object QueueStatus {
    const val PENDING = "PENDING"
    const val SENDING = "SENDING"
    const val SENT = "SENT"
    const val FAILED = "FAILED"
    const val REVIEW_REQUIRED = "REVIEW_REQUIRED"
    const val REJECTED = "REJECTED"
    const val STUCK_SENDING_TIMEOUT_MS = 5L * 60L * 1000L // 5 minutes
}

object ReviewFlags {
    const val AMOUNT_AMBIGUOUS = "AMOUNT_AMBIGUOUS"
    const val TYPE_UNCERTAIN = "TYPE_UNCERTAIN"
    const val TYPE_UNCONFIRMED = "TYPE_UNCONFIRMED"
    const val WEAK_PROMO = "WEAK_PROMO"
    const val LEGACY_UNKNOWN = "LEGACY_UNKNOWN"

    val ALLOWED: Set<String> = setOf(
        AMOUNT_AMBIGUOUS,
        TYPE_UNCERTAIN,
        TYPE_UNCONFIRMED,
        WEAK_PROMO,
        LEGACY_UNKNOWN
    )

    private val tokenRegex = Regex("^[A-Z0-9_]+$")

    fun isValidFormat(raw: String?): Boolean {
        if (raw == null) return false
        if (raw.isEmpty()) return true
        if (!raw.startsWith("|") || !raw.endsWith("|")) return false
        if (raw.length < 3 || raw.contains("||")) return false
        val parts = raw.substring(1, raw.length - 1).split("|")
        return parts.all { it.isNotEmpty() && tokenRegex.matches(it) }
    }

    fun parseFlags(raw: String?): Set<String> {
        if (!isValidFormat(raw) || raw.isNullOrEmpty()) return emptySet()
        return raw.substring(1, raw.length - 1).split("|").toCollection(linkedSetOf())
    }

    fun hasUnknownFlags(raw: String?): Boolean {
        if (!isValidFormat(raw)) return true
        return parseFlags(raw).any { it !in ALLOWED }
    }

    fun hasFlag(raw: String?, flag: String): Boolean {
        if (!isValidFormat(raw)) return false
        return parseFlags(raw).contains(flag)
    }

    fun serializeFlags(flags: Set<String>): String {
        val cleaned = flags.filter { it.isNotEmpty() && tokenRegex.matches(it) }.toSortedSet()
        return if (cleaned.isEmpty()) "" else "|${cleaned.joinToString("|")}|"
    }

    fun addFlag(raw: String, flag: String): String {
        if (flag !in ALLOWED || !isValidFormat(raw)) return raw
        val next = parseFlags(raw).toMutableSet()
        next.add(flag)
        return serializeFlags(next)
    }

    fun removeFlag(raw: String, flag: String): String {
        if (flag !in ALLOWED || !isValidFormat(raw)) return raw
        val next = parseFlags(raw).toMutableSet()
        next.remove(flag)
        return serializeFlags(next)
    }
}

@Entity(
    tableName = "notification_events",
    indices = [Index(value = ["eventId"], unique = true)]
)
data class NotificationEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventId: String,
    val bankCode: String,
    val txType: String,
    val amount: Long,
    val occurredDate: String,
    val counterparty: String,
    val status: String,
    val txStatus: String = "NORMAL",
    val reviewFlags: String = "",
    val retryCount: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val maskedAccountNumber: String? = null,
    val transferDetected: Boolean? = null
)

@Dao
interface NotificationEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(event: NotificationEventEntity): Long

    @Query("SELECT * FROM notification_events ORDER BY createdAt DESC LIMIT 100")
    suspend fun listRecent(): List<NotificationEventEntity>

    // Strictly excludes REVIEW_REQUIRED, REJECTED, any reviewFlags (including unknown/corrupted), invalid txType, or non-positive amount
    @Query(
        "SELECT * FROM notification_events " +
            "WHERE status IN ('PENDING', 'FAILED') " +
            "AND reviewFlags = '' " +
            "AND txType IN ('INCOME', 'EXPENSE') " +
            "AND amount > 0 " +
            "ORDER BY createdAt ASC LIMIT 25"
    )
    suspend fun findReadyToSend(): List<NotificationEventEntity>

    // Recover stale SENDING rows with unconfirmed/unknown/corrupted flags or invalid fields back to REVIEW_REQUIRED
    @Query(
        "UPDATE notification_events SET status = 'REVIEW_REQUIRED', updatedAt = :now " +
            "WHERE status = 'SENDING' AND updatedAt <= :staleBefore " +
            "AND (reviewFlags != '' OR reviewFlags IS NULL OR txType NOT IN ('INCOME', 'EXPENSE') OR amount <= 0)"
    )
    suspend fun resetStuckSendingToReview(staleBefore: Long, now: Long): Int

    // Recover only fully confirmed stale SENDING rows back to PENDING
    @Query(
        "UPDATE notification_events SET status = 'PENDING', updatedAt = :now " +
            "WHERE status = 'SENDING' AND updatedAt <= :staleBefore " +
            "AND reviewFlags = '' AND txType IN ('INCOME', 'EXPENSE') AND amount > 0"
    )
    suspend fun resetStuckSendingToPending(staleBefore: Long, now: Long): Int

    @Transaction
    suspend fun resetStuckSending(
        staleBefore: Long = System.currentTimeMillis() - QueueStatus.STUCK_SENDING_TIMEOUT_MS,
        now: Long = System.currentTimeMillis()
    ): Int {
        val toReview = resetStuckSendingToReview(staleBefore, now)
        val toPending = resetStuckSendingToPending(staleBefore, now)
        return toReview + toPending
    }

    @Query("SELECT reviewFlags FROM notification_events WHERE id = :id AND status = 'REVIEW_REQUIRED'")
    suspend fun getReviewFlags(id: Long): String?

    @Query(
        "UPDATE notification_events SET txType = :txType, reviewFlags = :nextFlags, updatedAt = :now " +
            "WHERE id = :id AND status = 'REVIEW_REQUIRED' AND :txType IN ('INCOME', 'EXPENSE')"
    )
    suspend fun updateReviewTxTypeSql(id: Long, txType: String, nextFlags: String, now: Long): Int

    @Transaction
    suspend fun updateReviewTxType(id: Long, txType: String, now: Long = System.currentTimeMillis()): Int {
        if (txType != "INCOME" && txType != "EXPENSE") return 0
        val currentFlags = getReviewFlags(id) ?: return 0
        val nextFlags = ReviewFlags.removeFlag(
            ReviewFlags.removeFlag(currentFlags, ReviewFlags.TYPE_UNCONFIRMED),
            ReviewFlags.TYPE_UNCERTAIN
        )
        return updateReviewTxTypeSql(id, txType, nextFlags, now)
    }

    @Query(
        "UPDATE notification_events SET amount = :amount, reviewFlags = :nextFlags, updatedAt = :now " +
            "WHERE id = :id AND status = 'REVIEW_REQUIRED' AND :amount > 0"
    )
    suspend fun confirmReviewAmountSql(id: Long, amount: Long, nextFlags: String, now: Long): Int

    @Transaction
    suspend fun confirmReviewAmount(id: Long, amount: Long, now: Long = System.currentTimeMillis()): Int {
        if (amount <= 0L) return 0
        val currentFlags = getReviewFlags(id) ?: return 0
        val nextFlags = ReviewFlags.removeFlag(
            ReviewFlags.removeFlag(currentFlags, ReviewFlags.AMOUNT_AMBIGUOUS),
            ReviewFlags.LEGACY_UNKNOWN
        )
        return confirmReviewAmountSql(id, amount, nextFlags, now)
    }

    @Query(
        "UPDATE notification_events SET reviewFlags = :nextFlags, updatedAt = :now " +
            "WHERE id = :id AND status = 'REVIEW_REQUIRED'"
    )
    suspend fun confirmReviewNotPromoSql(id: Long, nextFlags: String, now: Long): Int

    @Transaction
    suspend fun confirmReviewNotPromo(id: Long, now: Long = System.currentTimeMillis()): Int {
        val currentFlags = getReviewFlags(id) ?: return 0
        val nextFlags = ReviewFlags.removeFlag(currentFlags, ReviewFlags.WEAK_PROMO)
        return confirmReviewNotPromoSql(id, nextFlags, now)
    }

    // Fail-closed DB gate: allows approval ONLY when status is REVIEW_REQUIRED, type/amount are valid, and reviewFlags is strictly empty
    @Query(
        "UPDATE notification_events SET status = 'PENDING', lastError = NULL, updatedAt = :now " +
            "WHERE id = :id AND status = 'REVIEW_REQUIRED' " +
            "AND txType IN ('INCOME', 'EXPENSE') " +
            "AND amount > 0 " +
            "AND reviewFlags = ''"
    )
    suspend fun approveReview(id: Long, now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE notification_events SET status = 'REJECTED', updatedAt = :now WHERE id = :id AND status = 'REVIEW_REQUIRED'")
    suspend fun rejectReview(id: Long, now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE notification_events SET status = :status, retryCount = :retryCount, lastError = :err, updatedAt = :now WHERE id = :id")
    suspend fun updateState(id: Long, status: String, retryCount: Int, err: String?, now: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM notification_events WHERE status = :status")
    suspend fun countByStatus(status: String): Int
}

@Database(entities = [NotificationEventEntity::class], version = 5, exportSchema = false)
abstract class CollectorDatabase : RoomDatabase() {
    abstract fun eventDao(): NotificationEventDao

    companion object {
        @Volatile private var instance: CollectorDatabase? = null

        /**
         * Non-destructive v1 -> v2 migration adding txStatus with DEFAULT 'NORMAL'.
         * Preserves all existing queued rows and eventId deduplication records.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notification_events ADD COLUMN txStatus TEXT NOT NULL DEFAULT 'NORMAL'"
                )
            }
        }

        /**
         * Non-destructive v2 -> v3 migration adding reviewFlags with DEFAULT '|LEGACY_UNKNOWN|'
         * and moving pre-existing PENDING / FAILED rows back to REVIEW_REQUIRED for explicit confirmation.
         * Preserves SENT, REJECTED, SENDING, eventId, and all historical columns without DROP/DELETE.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notification_events ADD COLUMN reviewFlags TEXT NOT NULL DEFAULT '|LEGACY_UNKNOWN|'"
                )
                db.execSQL(
                    "UPDATE notification_events SET status = 'REVIEW_REQUIRED' WHERE status IN ('PENDING', 'FAILED')"
                )
            }
        }

        /**
         * Non-destructive v3 -> v4 migration adding nullable maskedAccountNumber column.
         * Preserves all existing queued rows (maskedAccountNumber = NULL), eventId deduplication, and statuses.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notification_events ADD COLUMN maskedAccountNumber TEXT DEFAULT NULL"
                )
            }
        }

        /**
         * Non-destructive v4 -> v5 migration adding nullable transferDetected column.
         * Preserves all existing queued rows (transferDetected = NULL means unknown, NOT false).
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notification_events ADD COLUMN transferDetected INTEGER DEFAULT NULL"
                )
            }
        }

        // No fallbackToDestructiveMigration() — preserves offline queue across upgrades
        fun get(context: Context): CollectorDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CollectorDatabase::class.java,
                    "mymoney_collector.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build().also { instance = it }
            }
    }
}
