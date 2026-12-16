package com.yuilittle.bili

import org.junit.Assert.*
import org.junit.Test

class CommentLinkParserTest {
    private val a = "BV1xx411c7mD"
    private val b = "BV17x411w7KC"
    private fun ids(text: String) = CommentLinkParser.findPlainLinks(text).map { CommentLinkParser.videoId(it.url) }

    @Test fun bareAndPunctuation() {
        assertEquals(listOf(a, b), ids("看${a}吧，[$b]"))
        assertEquals(listOf(a), ids("[doge]${a.replace("BV", "bv")}"))
    }
    @Test fun boundaries() {
        assertTrue(ids("x$a ${a}0 @$a BV123456").isEmpty())
        assertEquals(listOf(null), ids("https://example.org/video/$a"))
    }
    @Test fun urls() {
        assertEquals(listOf(a, b, a), ids("www.bilibili.com/video/$a/?p=2 b23.tv/$b https://m.bilibili.com/?bvid=$a"))
    }
    @Test fun identicalTitlesRetainTargets() {
        val raw = "标题 $a，$b $a"
        val titles = CommentLinkParser.findPlainLinks(raw).associate { it.url to "标题" }
        val (text, links) = CommentLinkParser.displayLinks(raw, titles)
        assertEquals("标题 标题，标题 标题", text)
        assertEquals(listOf(3,6,9), links.map { it.start })
        assertEquals(listOf(a,b,a), links.map { CommentLinkParser.videoId(it.url) })
    }
}
