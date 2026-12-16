package com.yuilittle.bili

import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuWordsTest {
    @Test fun removalSurvivesSyncAndLeavesOtherWordsAlone() {
        val words = DanmakuWords.Words(setOf("本机"), setOf("甲", "乙"), emptySet())
        val next = words.without("甲").copy(cloud = setOf("甲", "乙", "丙"))
        assertEquals(setOf("本机", "乙", "丙"), next.all)
        assertEquals(setOf("乙", "丙"), next.without("本机").all)
    }

    @Test fun overlappingWordCanBeRemovedAndAddedBackLocally() {
        val words = DanmakuWords.Words(setOf("重复"), setOf("重复"), emptySet())
        val deleted = words.without("重复")
        assertEquals(emptySet<String>(), deleted.all)
        assertEquals(setOf("重复"), deleted.copy(local = setOf("重复")).all)
        assertEquals(words.cloud, deleted.cloud)
    }
}
