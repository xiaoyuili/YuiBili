package com.yuilittle.bili

import org.junit.Assert.*
import org.junit.Test

class AudioLaunchStoreTest {
    private val entry = UgcEpisode("BV1abc123456", 1, 2, "第 2 集", 100)

    @Test fun largeQueueSurvivesRepeatedReads() {
        val store = AudioLaunchStore()
        val episodes = List(5000) { entry.copy(cid = it + 1L, title = "第 ${it + 1} 集") }
        val launch = OnlineAudioLaunch(entry, 45231, UgcSeason(1, "合集", "", episodes))
        val key = store.put(launch)
        assertEquals(36, key.length)
        assertSame(launch, store.get(key))
        assertEquals(5000, store.get(key)?.season?.episodes?.size)
        assertEquals(45231L, store.get(key)?.startPositionMs)
    }

    @Test fun differentQueuesStayIsolatedAndOldEntriesExpire() {
        val store = AudioLaunchStore()
        val first = store.put(OnlineAudioLaunch(entry, 0))
        val fav = FavoritePlayback(2, "收藏夹", listOf(entry.copy(cid = 0L)))
        val second = store.put(OnlineAudioLaunch(entry, 123, favorite = fav))
        assertNotEquals(first, second)
        repeat(2) { store.put(OnlineAudioLaunch(entry, it.toLong())) }
        assertNull(store.get(first))
        assertSame(fav, store.get(second)?.favorite)
    }
}
