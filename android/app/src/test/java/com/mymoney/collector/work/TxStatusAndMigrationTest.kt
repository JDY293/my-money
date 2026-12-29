package com.mymoney.collector.work

import androidx.sqlite.db.SupportSQLiteDatabase
import com.mymoney.collector.data.CollectorDatabase
import com.mymoney.collector.data.NotificationEventEntity
import com.mymoney.collector.data.QueueStatus
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * Unit tests for Room v1->v2 non-destructive migration and txStatus normalization.
 * Uses synthetic data only — does not touch real devices or Oracle.
 */
class TxStatusAndMigrationTest {

    @Test
    fun normalizesTxStatusSafelyWithNormalDefault() {
        assertEquals("NORMAL", SyncWorker.normalizeTxStatus(null))
        assertEquals("NORMAL", SyncWorker.normalizeTxStatus(""))
        assertEquals("NORMAL", SyncWorker.normalizeTxStatus("   "))
        assertEquals("NORMAL", SyncWorker.normalizeTxStatus("normal"))
        assertEquals("CANCELED", SyncWorker.normalizeTxStatus("canceled"))
        assertEquals("CORRECTED", SyncWorker.normalizeTxStatus(" corrected "))
        assertEquals("NORMAL", SyncWorker.normalizeTxStatus("UNKNOWN"))
    }

    @Test
    fun legacyEntityDefaultsTxStatusToNormal() {
        val legacy = NotificationEventEntity(
            eventId = "evt-legacy-001",
            bankCode = "KAKAOBANK",
            txType = "EXPENSE",
            amount = 4500L,
            occurredDate = "2026-12-28",
            counterparty = "스타벅스",
            status = QueueStatus.PENDING
        )
        assertEquals("NORMAL", legacy.txStatus)
        assertEquals("evt-legacy-001", legacy.eventId)
    }

    @Test
    fun migration1To2IsNonDestructiveAlterTable() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0].toString())
            }
            null
        } as SupportSQLiteDatabase

        CollectorDatabase.MIGRATION_1_2.migrate(fakeDb)

        assertEquals(1, executedSql.size)
        val sql = executedSql.single()
        assertTrue(sql.contains("ALTER TABLE notification_events"))
        assertTrue(sql.contains("ADD COLUMN txStatus TEXT NOT NULL DEFAULT 'NORMAL'"))
        assertFalse(sql.uppercase().contains("DROP"))
        assertFalse(sql.uppercase().contains("DELETE"))
    }

    @Test
    fun migration2To3IsNonDestructiveAndQuarantinesPendingFailedRows() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0].toString())
            }
            null
        } as SupportSQLiteDatabase

        CollectorDatabase.MIGRATION_2_3.migrate(fakeDb)

        assertEquals(2, executedSql.size)
        val alterSql = executedSql[0]
        val updateSql = executedSql[1]
        assertTrue(alterSql.contains("ALTER TABLE notification_events ADD COLUMN reviewFlags TEXT NOT NULL DEFAULT '|LEGACY_UNKNOWN|'"))
        assertTrue(updateSql.contains("UPDATE notification_events SET status = 'REVIEW_REQUIRED' WHERE status IN ('PENDING', 'FAILED')"))
        for (sql in executedSql) {
            assertFalse(sql.uppercase().contains("DROP"))
            assertFalse(sql.uppercase().contains("DELETE"))
        }
    }

    @Test
    fun verifiesValidTxStatusSetMatchesBackendContract() {
        assertEquals("NORMAL", SyncWorker.normalizeTxStatus("NORMAL"))
        assertEquals("CANCELED", SyncWorker.normalizeTxStatus("CANCELED"))
        assertEquals("CORRECTED", SyncWorker.normalizeTxStatus("CORRECTED"))
        assertNotEquals("OTHER", SyncWorker.normalizeTxStatus("OTHER"))
    }
}
