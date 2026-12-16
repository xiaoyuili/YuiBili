package com.yuilittle.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PgcHorizontalWindowTest {
    @Test
    fun emptyAndShortRowsStayBounded() {
        assertTrue(pgcWindow(0, 114, 0, 360).isEmpty())
        assertTrue(pgcWindow(80, 114, 0, 0).isEmpty())
        assertEquals(0..1, pgcWindow(2, 246, 0, 980))
    }

    @Test
    fun phoneAccountsForInsetAndPreloadsOneStridePerSide() {
        assertEquals(0..4, pgcWindow(100, 114, -4, 360))
        assertEquals(9..13, pgcWindow(100, 114, 1140, 342))
        assertEquals(9..14, pgcWindow(100, 114, 1140, 343))
        assertEquals(95..99, pgcWindow(100, 114, 11400 + 4 - 360, 360))
    }

    @Test
    fun tabletCanReachEveryResultAndResizeAtTheEnd() {
        val count = 500
        val stride = 246
        val width = count * stride - 10
        val seen = mutableSetOf<Int>()
        for (left in 0..(width - 984) step 123) {
            val range = pgcWindow(count, stride, left, 984, gap = 10)
            assertTrue(range.count() <= 7)
            assertTrue(left / stride in range)
            assertTrue((left + 983) / stride in range)
            seen.addAll(range)
        }
        assertEquals((0 until count).toSet(), seen)
        assertEquals(494..499, pgcWindow(count, stride, width - 985, 984, gap = 10))
        assertEquals(495..499, pgcWindow(count, stride, width - 984, 984, gap = 10))
        assertEquals(497..499, pgcWindow(count, stride, width - 492, 492, gap = 10))
    }
}
