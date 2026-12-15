package com.yuilittle.bili

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPagingPolicyTest {
    @Test fun keepsOnlyFreshVideosAcrossMixedPages() {
        val pool = FeedPagingPolicy.Recommendations<String> { it }
        pool.add((1..12).map { it.toString() })
        pool.add(listOf("12", "13", "14", "14"))
        assertEquals(listOf("12", "13", "14"), pool.select(6, true) { if (it.toInt() < 12) 1000L else null })
        pool.clear()
        assertEquals(emptyList<String>(), pool.select(6, true) { null })
    }

    @Test fun prioritizesFreshAndBoundsOlderFallbacks() {
        val pool = FeedPagingPolicy.Recommendations<String> { it }
        pool.add(listOf("5", "6", "7", "24", "25", "26", "72", "73"))
        val age = { id: String -> id.toLong() * 3_600_000L }
        assertEquals(listOf("72", "73"), pool.select(6, false, age))
        assertEquals(listOf("72", "73", "24", "25", "6"), pool.select(6, true, age))
        assertEquals(listOf("72", "73"), pool.select(2, true, age))
    }

    @Test fun retainsUntrimmedWindowAtLimit() {
        assertEquals(0, FeedPagingPolicy.trimFromStart(468, 12))
    }

    @Test fun trimsOnlyWholeRowsAtOddAndEvenBoundaries() {
        assertEquals(122, FeedPagingPolicy.trimFromStart(470, 12))
        assertEquals(122, FeedPagingPolicy.trimFromStart(469, 12))
        assertEquals(121, 469 + 12 - FeedPagingPolicy.RETAINED_ITEMS)
    }

    @Test fun popularCanWrapFromANonemptyLastPage() {
        val cursor = FeedPagingPolicy.scannedCursor(8, endReached = true, rotatingFeed = true)
        assertEquals(1, FeedPagingPolicy.nextRefreshPage(cursor))
    }

    @Test fun scanContinuesAfterDuplicatesAndKeepsTheNonRotatingCursor() {
        assertEquals(5, FeedPagingPolicy.nextRefreshPage(FeedPagingPolicy.scannedCursor(4, false, true)))
        assertEquals(9, FeedPagingPolicy.nextRefreshPage(FeedPagingPolicy.scannedCursor(8, true, false)))
    }
}
