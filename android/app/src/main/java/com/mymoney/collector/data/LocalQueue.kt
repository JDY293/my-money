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
    val retryCount: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface NotificationEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(event: NotificationEventEntity): Long

    @Query("SELECT * FROM notification_events ORDER BY createdAt DESC LIMIT 100")
    suspend fun listRecent(): List<NotificationEventEntity>

    // Strictly excludes REVIEW_REQUIRED and REJECTED from server transmission
    @Query("SELECT * FROM notification_events WHERE status IN ('PENDING', 'FAILED') ORDER BY createdAt ASC LIMIT 25")
    suspend fun findReadyToSend(): List<NotificationEventEntity>

    // Recover only rows left in SENDING longer than the stale threshold (default 5 minutes)
    @Query("UPDATE notification_events SET status = 'PENDING', updatedAt = :now WHERE status = 'SENDING' AND updatedAt <= :staleBefore")
    suspend fun resetStuckSending(
        staleBefore: Long = System.currentTimeMillis() - QueueStatus.STUCK_SENDING_TIMEOUT_MS,
        now: Long = System.currentTimeMillis()
    ): Int

    @Query("UPDATE notification_events SET status = 'PENDING', lastError = NULL, updatedAt = :now WHERE id = :id AND status = 'REVIEW_REQUIRED'")
    suspend fun approveReview(id: Long, now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE notification_events SET status = 'REJECTED', updatedAt = :now WHERE id = :id AND status = 'REVIEW_REQUIRED'")
    suspend fun rejectReview(id: Long, now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE notification_events SET status = :status, retryCount = :retryCount, lastError = :err, updatedAt = :now WHERE id = :id")
    suspend fun updateState(id: Long, status: String, retryCount: Int, err: String?, now: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM notification_events WHERE status = :status")
    suspend fun countByStatus(status: String): Int
}

@Database(entities = [NotificationEventEntity::class], version = 2, exportSchema = false)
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

        // No fallbackToDestructiveMigration() — preserves offline queue across upgrades
        fun get(context: Context): CollectorDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CollectorDatabase::class.java,
                    "mymoney_collector.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build().also { instance = it }
            }
    }
}
