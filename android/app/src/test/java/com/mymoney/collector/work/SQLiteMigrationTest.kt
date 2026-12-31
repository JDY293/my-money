package com.mymoney.collector.work

import androidx.sqlite.db.SupportSQLiteDatabase
import com.mymoney.collector.data.CollectorDatabase
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/**
 * Executes the real Room MIGRATION_1_2 and MIGRATION_2_3 objects against an actual
 * SQLite database engine (via sqlite-jdbc) using a temporary file deleted after each test.
 */
class SQLiteMigrationTest {

    private fun withTempSqlite(block: (Connection, SupportSQLiteDatabase) -> Unit) {
        val dbFile = File.createTempFile("mymoney_migration_test_", ".db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
                val adapter = Proxy.newProxyInstance(
                    SupportSQLiteDatabase::class.java.classLoader,
                    arrayOf(SupportSQLiteDatabase::class.java)
                ) { _, method, args ->
                    when (method.name) {
                        "execSQL" -> {
                            val sql = args?.firstOrNull()?.toString()
                                ?: throw IllegalArgumentException("SQL is required")
                            conn.createStatement().use { stmt -> stmt.execute(sql) }
                            null
                        }
                        else -> throw UnsupportedOperationException("Unexpected SupportSQLiteDatabase call: ${method.name}")
                    }
                } as SupportSQLiteDatabase
                block(conn, adapter)
            }
        } finally {
            dbFile.delete()
        }
    }

    private fun createV2Table(conn: Connection) {
        conn.createStatement().use { s ->
            s.execute(
                """
                CREATE TABLE notification_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    eventId TEXT NOT NULL,
                    bankCode TEXT NOT NULL,
                    txType TEXT NOT NULL,
                    amount INTEGER NOT NULL,
                    occurredDate TEXT NOT NULL,
                    counterparty TEXT NOT NULL,
                    status TEXT NOT NULL,
                    txStatus TEXT NOT NULL DEFAULT 'NORMAL',
                    retryCount INTEGER NOT NULL,
                    lastError TEXT,
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            s.execute("CREATE UNIQUE INDEX index_notification_events_eventId ON notification_events (eventId)")
        }
    }

    private fun createV1Table(conn: Connection) {
        conn.createStatement().use { s ->
            s.execute(
                """
                CREATE TABLE notification_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    eventId TEXT NOT NULL,
                    bankCode TEXT NOT NULL,
                    txType TEXT NOT NULL,
                    amount INTEGER NOT NULL,
                    occurredDate TEXT NOT NULL,
                    counterparty TEXT NOT NULL,
                    status TEXT NOT NULL,
                    retryCount INTEGER NOT NULL,
                    lastError TEXT,
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            s.execute("CREATE UNIQUE INDEX index_notification_events_eventId ON notification_events (eventId)")
        }
    }

    @Test
    fun migration2To3PreservesAllDataAndTransitionsPendingFailedOnRealSqlite() {
        withTempSqlite { conn, adapter ->
            createV2Table(conn)
            val rows = listOf(
                arrayOf<Any?>(1L, "evt-pending-01", "KAKAOBANK", "EXPENSE", 1000L, "2026-12-28", "스타벅스", "PENDING", "NORMAL", 0, null, 1000L, 1001L),
                arrayOf<Any?>(2L, "evt-failed-02", "TOSSBANK", "EXPENSE", 2000L, "2026-12-28", "GS25", "FAILED", "NORMAL", 2, "HTTP_500", 2000L, 2002L),
                arrayOf<Any?>(3L, "evt-sent-03", "KB", "INCOME", 3000L, "2026-12-27", "급여", "SENT", "NORMAL", 0, null, 3000L, 3003L),
                arrayOf<Any?>(4L, "evt-rejected-04", "SHINHAN", "EXPENSE", 4000L, "2026-12-26", "광고", "REJECTED", "NORMAL", 0, null, 4000L, 4004L),
                arrayOf<Any?>(5L, "evt-review-05", "HANA", "EXPENSE", 5000L, "2026-12-25", "쿠팡", "REVIEW_REQUIRED", "CANCELED", 0, null, 5000L, 5005L),
                arrayOf<Any?>(6L, "evt-sending-06", "WOORI", "EXPENSE", 6000L, "2026-12-24", "배민", "SENDING", "NORMAL", 1, null, 6000L, 6006L)
            )
            conn.prepareStatement(
                """
                INSERT INTO notification_events
                (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, retryCount, lastError, createdAt, updatedAt)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { ps ->
                for (r in rows) {
                    for (i in r.indices) ps.setObject(i + 1, r[i])
                    ps.executeUpdate()
                }
            }

            // Execute the REAL CollectorDatabase.MIGRATION_2_3 object against SQLite
            CollectorDatabase.MIGRATION_2_3.migrate(adapter)

            // A. Verify schema via PRAGMA table_info
            val columns = mutableMapOf<String, Pair<Int, String?>>()
            conn.createStatement().use { s ->
                s.executeQuery("PRAGMA table_info(notification_events)").use { rs ->
                    while (rs.next()) {
                        columns[rs.getString("name")] = rs.getInt("notnull") to rs.getString("dflt_value")
                    }
                }
            }
            assertTrue(columns.containsKey("reviewFlags"))
            assertEquals(1, columns["reviewFlags"]!!.first)
            assertEquals("'|LEGACY_UNKNOWN|'", columns["reviewFlags"]!!.second)
            val expectedOriginalCols = listOf(
                "id", "eventId", "bankCode", "txType", "amount", "occurredDate",
                "counterparty", "status", "txStatus", "retryCount", "lastError", "createdAt", "updatedAt"
            )
            for (col in expectedOriginalCols) {
                assertTrue("Missing original column: $col", columns.containsKey(col))
            }

            // B/C/D. Verify state transitions, reviewFlags, and 100% preservation of existing fields
            val expectedStatus = mapOf(
                1L to "REVIEW_REQUIRED", // PENDING -> REVIEW_REQUIRED
                2L to "REVIEW_REQUIRED", // FAILED -> REVIEW_REQUIRED
                3L to "SENT",            // SENT preserved
                4L to "REJECTED",        // REJECTED preserved
                5L to "REVIEW_REQUIRED", // REVIEW_REQUIRED preserved
                6L to "SENDING"          // SENDING preserved
            )
            var count = 0
            conn.createStatement().use { s ->
                s.executeQuery("SELECT * FROM notification_events ORDER BY id ASC").use { rs ->
                    while (rs.next()) {
                        val orig = rows[count]
                        val id = rs.getLong("id")
                        assertEquals(orig[0], id)
                        assertEquals(orig[1], rs.getString("eventId"))
                        assertEquals(orig[2], rs.getString("bankCode"))
                        assertEquals(orig[3], rs.getString("txType"))
                        assertEquals(orig[4], rs.getLong("amount"))
                        assertEquals(orig[5], rs.getString("occurredDate"))
                        assertEquals(orig[6], rs.getString("counterparty"))
                        assertEquals(expectedStatus[id], rs.getString("status"))
                        assertEquals(orig[8], rs.getString("txStatus"))
                        assertEquals(orig[9], rs.getInt("retryCount"))
                        assertEquals(orig[10], rs.getString("lastError"))
                        assertEquals(orig[11], rs.getLong("createdAt"))
                        assertEquals(orig[12], rs.getLong("updatedAt"))
                        val flags = rs.getString("reviewFlags")
                        assertNotNull(flags)
                        assertEquals("|LEGACY_UNKNOWN|", flags)
                        count++
                    }
                }
            }
            assertEquals(6, count)

            // Verify fail-closed runtime SQL queries on the actual migrated SQLite DB
            conn.createStatement().use { s ->
                s.executeQuery(
                    "SELECT COUNT(*) FROM notification_events WHERE status IN ('PENDING', 'FAILED') AND reviewFlags = '' AND txType IN ('INCOME', 'EXPENSE') AND amount > 0"
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
                val approved = s.executeUpdate(
                    "UPDATE notification_events SET status = 'PENDING', lastError = NULL, updatedAt = 9999 WHERE status = 'REVIEW_REQUIRED' AND txType IN ('INCOME', 'EXPENSE') AND amount > 0 AND reviewFlags = ''"
                )
                assertEquals(0, approved)
                // Stale SENDING with |LEGACY_UNKNOWN| recovers to REVIEW_REQUIRED, not PENDING
                val toReview = s.executeUpdate(
                    "UPDATE notification_events SET status = 'REVIEW_REQUIRED', updatedAt = 9999 WHERE status = 'SENDING' AND updatedAt <= 9000 AND (reviewFlags != '' OR reviewFlags IS NULL OR txType NOT IN ('INCOME', 'EXPENSE') OR amount <= 0)"
                )
                assertEquals(1, toReview)
            }
        }
    }

    @Test
    fun continuousMigration1To2To3PreservesAllRowsOnRealSqlite() {
        withTempSqlite { conn, adapter ->
            createV1Table(conn)
            conn.createStatement().use { s ->
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, retryCount, lastError, createdAt, updatedAt) VALUES (1, 'evt-v1-a', 'KAKAOBANK', 'EXPENSE', 1500, '2026-12-20', '카페', 'PENDING', 0, NULL, 100, 100)")
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, retryCount, lastError, createdAt, updatedAt) VALUES (2, 'evt-v1-b', 'KAKAOBANK', 'INCOME', 2500, '2026-12-21', '입금', 'SENT', 0, NULL, 200, 200)")
            }

            CollectorDatabase.MIGRATION_1_2.migrate(adapter)
            CollectorDatabase.MIGRATION_2_3.migrate(adapter)

            conn.createStatement().use { s ->
                s.executeQuery("SELECT id, eventId, status, txStatus, reviewFlags FROM notification_events ORDER BY id ASC").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("evt-v1-a", rs.getString("eventId"))
                    assertEquals("REVIEW_REQUIRED", rs.getString("status"))
                    assertEquals("NORMAL", rs.getString("txStatus"))
                    assertEquals("|LEGACY_UNKNOWN|", rs.getString("reviewFlags"))

                    assertTrue(rs.next())
                    assertEquals("evt-v1-b", rs.getString("eventId"))
                    assertEquals("SENT", rs.getString("status"))
                    assertEquals("NORMAL", rs.getString("txStatus"))
                    assertEquals("|LEGACY_UNKNOWN|", rs.getString("reviewFlags"))

                    assertFalse(rs.next())
                }
            }
        }
    }

    @Test
    fun reRunningMigration2To3IsRejectedBySqliteDuplicateColumnCheck() {
        withTempSqlite { conn, adapter ->
            createV2Table(conn)
            CollectorDatabase.MIGRATION_2_3.migrate(adapter)
            val ex = assertThrows(Throwable::class.java) {
                CollectorDatabase.MIGRATION_2_3.migrate(adapter)
            }
            val root = if (ex is java.lang.reflect.UndeclaredThrowableException) ex.cause ?: ex else ex
            assertTrue("Expected SQLException, got ${root.javaClass}", root is SQLException)
            assertTrue(root.message.orEmpty().lowercase().contains("duplicate column"))
        }
    }

    @Test
    fun migration3To4AddsNullableMaskedAccountNumberAndPreservesRows() {
        withTempSqlite { conn, adapter ->
            createV2Table(conn)
            CollectorDatabase.MIGRATION_2_3.migrate(adapter)
            conn.createStatement().use { s ->
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt) VALUES (1, 'evt-v3-legacy', 'KAKAOBANK', 'EXPENSE', 5000, '2026-12-28', '카페', 'PENDING', 'NORMAL', '', 0, NULL, 100, 100)")
            }

            CollectorDatabase.MIGRATION_3_4.migrate(adapter)

            val columns = mutableMapOf<String, Pair<Int, String?>>()
            conn.createStatement().use { s ->
                s.executeQuery("PRAGMA table_info(notification_events)").use { rs ->
                    while (rs.next()) {
                        columns[rs.getString("name")] = rs.getInt("notnull") to rs.getString("dflt_value")
                    }
                }
            }
            assertTrue(columns.containsKey("maskedAccountNumber"))
            assertEquals(0, columns["maskedAccountNumber"]!!.first)

            conn.createStatement().use { s ->
                s.executeQuery("SELECT eventId, status, maskedAccountNumber FROM notification_events WHERE id = 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("evt-v3-legacy", rs.getString("eventId"))
                    assertEquals("PENDING", rs.getString("status"))
                    assertNull(rs.getString("maskedAccountNumber"))
                }
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt, maskedAccountNumber) VALUES (2, 'evt-v4-new', 'WOORI', 'EXPENSE', 2000, '2026-12-29', '마트', 'PENDING', 'NORMAL', '', 0, NULL, 200, 200, '1002-255-135***')")
                s.executeQuery("SELECT maskedAccountNumber FROM notification_events WHERE id = 2").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("1002-255-135***", rs.getString("maskedAccountNumber"))
                }
            }
        }
    }

    @Test
    fun migration4To5AddsNullableTransferDetectedPreservesAllRowsAndSupportsThreeStates() {
        withTempSqlite { conn, adapter ->
            // 1. Create Room v4 schema and insert existing legacy rows
            createV2Table(conn)
            CollectorDatabase.MIGRATION_2_3.migrate(adapter)
            CollectorDatabase.MIGRATION_3_4.migrate(adapter)
            conn.createStatement().use { s ->
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt, maskedAccountNumber) VALUES (1, 'evt-v4-pending', 'KAKAOBANK', 'EXPENSE', 5000, '2026-12-30', '가맹점A', 'PENDING', 'NORMAL', '', 2, 'TIMEOUT', 100, 150, '3333-**-1234')")
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt, maskedAccountNumber) VALUES (2, 'evt-v4-sent', 'WOORI', 'INCOME', 12000, '2026-12-30', '상대방B', 'SENT', 'NORMAL', '', 0, NULL, 200, 250, '1002-**-5678')")
            }

            // 2. Run REAL CollectorDatabase.MIGRATION_4_5
            CollectorDatabase.MIGRATION_4_5.migrate(adapter)

            // 3. Verify transferDetected column exists, is nullable (notnull=0), default NULL
            val columns = mutableMapOf<String, Pair<Int, String?>>()
            conn.createStatement().use { s ->
                s.executeQuery("PRAGMA table_info(notification_events)").use { rs ->
                    while (rs.next()) {
                        columns[rs.getString("name")] = rs.getInt("notnull") to rs.getString("dflt_value")
                    }
                }
            }
            assertTrue(columns.containsKey("transferDetected"))
            assertEquals(0, columns["transferDetected"]!!.first)
            assertTrue(columns["transferDetected"]!!.second == null || columns["transferDetected"]!!.second.equals("NULL", ignoreCase = true))

            // 4. Verify legacy rows preserve ALL fields and transferDetected is strictly NULL
            conn.createStatement().use { s ->
                s.executeQuery("SELECT id, eventId, status, retryCount, lastError, maskedAccountNumber, transferDetected FROM notification_events ORDER BY id ASC").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1L, rs.getLong("id"))
                    assertEquals("evt-v4-pending", rs.getString("eventId"))
                    assertEquals("PENDING", rs.getString("status"))
                    assertEquals(2, rs.getInt("retryCount"))
                    assertEquals("TIMEOUT", rs.getString("lastError"))
                    assertEquals("3333-**-1234", rs.getString("maskedAccountNumber"))
                    assertNull(rs.getObject("transferDetected"))

                    assertTrue(rs.next())
                    assertEquals(2L, rs.getLong("id"))
                    assertEquals("evt-v4-sent", rs.getString("eventId"))
                    assertEquals("SENT", rs.getString("status"))
                    assertEquals(0, rs.getInt("retryCount"))
                    assertNull(rs.getString("lastError"))
                    assertEquals("1002-**-5678", rs.getString("maskedAccountNumber"))
                    assertNull(rs.getObject("transferDetected"))

                    assertFalse(rs.next())
                }

                // 5. Insert & read back new TRUE (1), FALSE (0), NULL rows after migration
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt, maskedAccountNumber, transferDetected) VALUES (3, 'evt-v5-true', 'KAKAOBANK', 'EXPENSE', 1000, '2026-12-31', '이체상대', 'PENDING', 'NORMAL', '', 0, NULL, 300, 300, '1111', 1)")
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt, maskedAccountNumber, transferDetected) VALUES (4, 'evt-v5-false', 'KAKAOBANK', 'EXPENSE', 2000, '2026-12-31', '결제가맹점', 'PENDING', 'NORMAL', '', 0, NULL, 400, 400, '1111', 0)")
                s.execute("INSERT INTO notification_events (id, eventId, bankCode, txType, amount, occurredDate, counterparty, status, txStatus, reviewFlags, retryCount, lastError, createdAt, updatedAt, maskedAccountNumber, transferDetected) VALUES (5, 'evt-v5-null', 'IBK', 'EXPENSE', 3000, '2026-12-31', '미확인거래', 'PENDING', 'NORMAL', '', 0, NULL, 500, 500, '2222', NULL)")

                s.executeQuery("SELECT id, transferDetected FROM notification_events WHERE id >= 3 ORDER BY id ASC").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt("transferDetected"))
                    assertFalse(rs.wasNull())

                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt("transferDetected"))
                    assertFalse(rs.wasNull())

                    assertTrue(rs.next())
                    assertNull(rs.getObject("transferDetected"))
                }
            }
        }
    }
}
