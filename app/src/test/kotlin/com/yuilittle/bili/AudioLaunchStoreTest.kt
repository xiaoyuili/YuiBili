package com.yuilittle.bili

import org.junit.Assert.*
import org.junit.Test

class AudioLaunchStoreTest {
    private val entry = UgcEpisode("BV1abc123456", 1, 2, "第 2 集", 100)

    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @Test fun coldReadRecoversLargeQueueWithoutMemory() {
        val dir = temp.newFolder()
        val key = java.util.UUID.randomUUID().toString()
        val ids = (1L..5000L).toList()
        LaunchPayloads.persist(dir, key, ids.joinToString(","))
        assertEquals(ids, LaunchPayloads.restore(dir, key) { it.split(',').map(String::toLong) })
        assertNull(LaunchPayloads.restore(dir, key) { it.toLong() })
        assertNull(LaunchPayloads.restore(dir, "missing") { it })
    }

    @Test fun diskQueueBudgetKeepsNewestEvenWithTiedTimestamps() {
        val dir = temp.newFolder()
        val keys = List(16) { java.util.UUID.randomUUID().toString() }
        keys.forEachIndexed { index, key -> LaunchPayloads.persist(dir, key, index.toString()) }
        assertEquals(12, dir.listFiles()!!.size)
        assertEquals("15", LaunchPayloads.restore(dir, keys.last()) { it })
    }

    @Test fun tracksPart123AcrossLargeQueueAndSort() {
        val parts = List(1500) { entry.copy(cid = it + 1L, publishedAt = it + 1L) }
        val current = parts[122]
        val launch = OnlineAudioLaunch(current, 0, UgcSeason(1, "分集", "", parts, true))
        val queue = launch.audioSourceQueue()
        assertEquals(1500, queue.size)
        assertEquals(122, queue.audioIndex(current))
        val sorted = DownloadManager.sortEpisodes(queue, DownloadManager.SeasonSortOrder.NEWEST_FIRST)
        assertEquals(1377, sorted.audioIndex(current))
        assertEquals(122, queue.audioIndex(current))
        assertEquals(0, queue.audioIndex(parts.first()))
        assertEquals(1499, queue.audioIndex(parts.last()))
    }

    @Test fun keepsParentSlotWhenPlayingLaterPartFromCollectionOrFavorites() {
        val items = List(200) { entry.copy(bvid = "BV$it", aid = it + 1L, cid = it + 101L) }
        val current = items[122].copy(cid = 2000L)
        val season = OnlineAudioLaunch(current, 0, UgcSeason(1, "合集", "", items))
        val favorite = OnlineAudioLaunch(current, 0, favorite = FavoritePlayback(1, "收藏", items.map { it.copy(cid = 0L) }))
        for (launch in listOf(season, favorite)) {
            val queue = launch.audioSourceQueue()
            assertEquals(items.size, queue.size)
            assertEquals(122, queue.audioIndex(current))
            assertEquals(current, queue[122])
        }
    }

    @Test fun exactCidTakesPriorityOverPlaceholderForSameVideo() {
        val queue = listOf(entry.copy(cid = 0), entry.copy(cid = 1), entry)
        assertEquals(2, queue.audioIndex(entry))
        assertEquals(-1, queue.audioIndex(null))
    }

    @Test fun largeQueueSurvivesRepeatedReads() {
        val store = LaunchMemory()
        val episodes = List(5000) { entry.copy(cid = it + 1L, title = "第 ${it + 1} 集") }
        val launch = OnlineAudioLaunch(entry, 45231, UgcSeason(1, "合集", "", episodes))
        val key = store.put(launch)
        assertEquals(36, key.length)
        assertSame(launch, store.get(key))
        assertEquals(5000, (store.get(key) as? OnlineAudioLaunch)?.season?.episodes?.size)
        assertEquals(45231L, (store.get(key) as? OnlineAudioLaunch)?.startPositionMs)
    }

    @Test fun differentQueuesStayIsolatedAndOldEntriesExpire() {
        val store = LaunchMemory()
        val first = store.put(OnlineAudioLaunch(entry, 0))
        val fav = FavoritePlayback(2, "收藏夹", listOf(entry.copy(cid = 0L)))
        val second = store.put(OnlineAudioLaunch(entry, 123, favorite = fav))
        assertNotEquals(first, second)
        repeat(2) { store.put(OnlineAudioLaunch(entry, it.toLong())) }
        assertNull(store.get(first))
        assertSame(fav, (store.get(second) as? OnlineAudioLaunch)?.favorite)
    }
}
