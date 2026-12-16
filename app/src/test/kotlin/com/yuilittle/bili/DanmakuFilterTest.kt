package com.yuilittle.bili

import org.junit.Assert.*
import org.junit.Test

class DanmakuFilterTest {
    private val filter = DanmakuFilter()

    @Test fun literalKeywordsUpdateWithoutRegex() {
        filter.configure(false, setOf("ABC", "剧透", ".*", ""))
        assertTrue(filter.blocks("abcde"))
        assertTrue(filter.blocks("拒绝剧透"))
        assertFalse(filter.blocks("留下来"))
        filter.configure(false, emptySet())
        assertFalse(filter.blocks("剧透"))
    }

    @Test fun duplicateWindowAndSeek() {
        filter.configure(true, emptySet())
        assertFalse(filter.isDuplicate("好", 100))
        filter.record("好", 100)
        assertTrue(filter.isDuplicate("好", 10099))
        assertFalse(filter.isDuplicate("好", 10100))
        filter.clearHistory()
        assertFalse(filter.isDuplicate("好", 100))
        filter.record("好", 100)
        filter.configure(false, emptySet())
        assertFalse(filter.isDuplicate("好", 101))
    }
}
