package com.yuilittle.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendHistoryTest {
    @Test fun scopesByAccountProfileAndAnonymousAndNeverUsesCookieAsScope() {
        assertEquals("u123", exposureScope("SESSDATA=secret; DedeUserID=123", null))
        assertEquals("u456", exposureScope("SESSDATA=secret", 456L))
        assertEquals("anon", exposureScope("", null))
        assertNull(exposureScope("SESSDATA=secret", null))
    }

    @Test fun recordsBatchesAndCoalescesRapidDuplicateWrites() {
        val scheduled = mutableListOf<() -> Unit>()
        val writes = mutableListOf<Map<String, Long?>>()
        val history = ExposureHistory(emptyMap<String, Long>(), { scheduled += it }, { writes += it.toMap() })
        history.record("u1", listOf("a", "b"), 10_000)
        history.record("u1", listOf("a", "a"), 10_100)
        assertEquals(1, scheduled.size)
        scheduled.single().invoke()
        assertEquals(mapOf("u1:a" to 10_000L, "u1:b" to 10_000L), writes.single())
        assertEquals(100L, history.age("u1", "a", 10_100))
        assertNull(history.age("u2", "a", 10_100))
    }

    @Test fun restoresAndRefreshesAfterBatch() {
        val saved = mutableMapOf("u1:a" to 100L, "anon:a" to 200L)
        val tasks = mutableListOf<() -> Unit>()
        fun reload() = ExposureHistory(saved, { tasks += it }) { changes ->
            for ((key, time) in changes) {
                if (time == null) saved.remove(key) else saved[key] = time
            }
        }
        val history = reload()
        assertEquals(2000L, history.age("u1", "a", 2100L))
        history.record("u1", listOf("a", " "), 2100L)
        tasks.single().invoke()
        assertEquals(mapOf("u1:a" to 2100L, "anon:a" to 200L), saved)
        assertEquals(50L, reload().age("u1", "a", 2150L))
    }

    @Test fun expiresAfter72HoursAndCapsAt3000() {
        val scheduled = mutableListOf<() -> Unit>()
        val history = ExposureHistory(emptyMap<String, Long>(), { scheduled += it }, {})
        history.record("anon", listOf("old"), 1L)
        val ttl = 72 * 60 * 60 * 1000L
        assertEquals(ttl - 1, history.age("anon", "old", ttl))
        assertNull(history.age("anon", "old", 1L + 72 * 60 * 60 * 1000L))
        history.record("anon", (0..3000).map { it.toString() }, 200_000L)
        assertNull(history.age("anon", "0", 200_000L))
        assertEquals(0L, history.age("anon", "3000", 200_000L))
        assertTrue(scheduled.isNotEmpty())
    }
}
