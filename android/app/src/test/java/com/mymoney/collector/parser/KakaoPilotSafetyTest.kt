package com.mymoney.collector.parser

import com.mymoney.collector.security.DeviceTokenStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class KakaoPilotSafetyTest {

    @Test
    fun duplicateWindowIsFailClosedOnClockRollbackAndBoundaries() {
        val window = AutoSendPolicy.PILOT_DUPLICATE_WINDOW_MS
        assertEquals(300_000L, window)
        // Never seen before
        assertFalse(DeviceTokenStore.isWithinDuplicateWindow(0L, 1_000_000L, window))
        // Exactly at boundary -> duplicate
        assertTrue(DeviceTokenStore.isWithinDuplicateWindow(1_000_000L, 1_000_000L + window, window))
        // Just past boundary -> allowed
        assertFalse(DeviceTokenStore.isWithinDuplicateWindow(1_000_000L, 1_000_000L + window + 1L, window))
        // Clock rollback (now < lastAt) -> fail-closed (treated as duplicate)
        assertTrue(DeviceTokenStore.isWithinDuplicateWindow(1_000_000L, 900_000L, window))
    }

    @Test
    fun listenerSerializesFingerprintCheckAndStoreUsesCommitForDurability() {
        val listenerSrc = File("src/main/java/com/mymoney/collector/BankNotificationListener.kt").readText(Charsets.UTF_8)
        assertTrue(listenerSrc.contains("synchronized(pilotLock)"))
        val storeSrc = File("src/main/java/com/mymoney/collector/security/DeviceTokenStore.kt").readText(Charsets.UTF_8)
        assertTrue(storeSrc.contains("editor.commit()"))
        assertTrue(storeSrc.contains("prefs.edit().putLong(\"pilot_fp_\$fingerprint\", nowMillis)"))
    }

    @Test
    fun concurrentCheckAndReserveAllowsOnlyOneFallbackRepost() {
        val lock = Any()
        var lastAt = 0L
        val allowedCount = AtomicInteger(0)
        val latch = CountDownLatch(1)
        val threads = (1..5).map {
            Thread {
                latch.await()
                val allowed = synchronized(lock) {
                    val isDup = DeviceTokenStore.isWithinDuplicateWindow(lastAt, 1_000_000L, AutoSendPolicy.PILOT_DUPLICATE_WINDOW_MS)
                    if (!isDup) {
                        lastAt = 1_000_000L
                        true
                    } else {
                        false
                    }
                }
                if (allowed) allowedCount.incrementAndGet()
            }
        }
        threads.forEach { it.start() }
        latch.countDown()
        threads.forEach { it.join(2000) }
        assertEquals(1, allowedCount.get())
    }
}
