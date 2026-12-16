package com.yuilittle.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingFeedPagingTest {
    private val post = SpaceDynamic(
        id = "1", kind = DynamicKind.TEXT, authorMid = 1L, authorName = null, authorFace = null,
        pubTs = 10L, pubTime = null, text = "原文", richNodes = emptyList(), images = emptyList(),
        video = null, stats = DynamicStats(null, null), isPinned = false, visible = true, jumpUrl = null
    )

    private fun page(next: String?, vararg items: SpaceDynamic) = CursorPage(items.toList(), next, next != null)

    @Test
    fun retryAfterEmptyAndDuplicatePagesUsesLatestAppendOffset() {
        val pages = FollowingPages(video = false)
        pages.accept(pages.start(true), page("a", post))
        val b = checkNotNull(pages.accept(pages.start(false), page("b")))
        val retry = checkNotNull(pages.accept(b, page("c", post)))
        assertEquals(FollowingLoad(false, "c", 2), retry)
        assertEquals("c", pages.start(false).offset)
        assertEquals(listOf(post), pages.items)
        val other = post.copy(id = "2")
        assertNull(pages.accept(retry, page(null, post, other, other)))
        assertEquals(listOf(post, other), pages.items)
        assertEquals("", pages.cursor)
    }

    @Test
    fun refreshScanNeverAdvancesOldListAndReplacesOnlyOnCommit() {
        val pages = FollowingPages(video = false)
        pages.accept(pages.start(true), page("old", post))
        var refresh = pages.start(true)
        assertEquals("", refresh.offset)
        for (next in listOf("x", "y", "z")) {
            refresh = checkNotNull(pages.accept(refresh, page(next)))
            assertEquals("old", pages.start(false).offset)
            assertEquals(listOf(post), pages.items)
        }
        assertNull(pages.accept(refresh, page("more")))
        assertEquals("old", pages.cursor)
        assertEquals(listOf(post), pages.items)
        val updated = post.copy(text = "更新")
        assertNull(pages.accept(pages.start(true), page("new", updated)))
        assertEquals(listOf(updated), pages.items)
        assertEquals("new", pages.cursor)
    }

    @Test
    fun initialEmptyScanHasABoundedContinuationAndCanReachTerminalEmptyState() {
        val pages = FollowingPages(video = true)
        val first = checkNotNull(pages.accept(pages.start(true), page("a")))
        val retry = checkNotNull(pages.accept(first, page("b")))
        assertEquals(FollowingLoad(true, "b", 2), retry)
        assertFalse(pages.loaded)
        val last = checkNotNull(pages.accept(retry, page("c")))
        assertNull(pages.accept(last, page("d")))
        assertTrue(pages.loaded)
        assertTrue(pages.items.isEmpty())
        assertEquals(FollowingLoad(false, "d"), pages.start(false))
        val older = checkNotNull(pages.accept(pages.start(false), page("e")))
        assertEquals("e", pages.start(false).offset)
        assertNull(pages.accept(older, page("e")))
        assertEquals("", pages.cursor)
        assertTrue(pages.items.isEmpty())
    }

    @Test
    fun followingFooterWaitsForPlacementWhileSpaceKeepsItsOwnFooter() {
        assertFalse(masonryFooterVisible(true, 0, 0))
        assertFalse(masonryFooterVisible(true, 0, 12))
        assertTrue(masonryFooterVisible(true, 12, 12))
        assertFalse(masonryFooterVisible(true, 12, 24))
        assertTrue(masonryFooterVisible(true, 24, 24))
        assertTrue(masonryFooterVisible(false, 0, 0))
        assertTrue(masonryFooterVisible(false, 1, 12))
    }
}
