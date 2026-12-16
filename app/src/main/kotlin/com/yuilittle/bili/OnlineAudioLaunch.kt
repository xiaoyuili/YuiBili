package com.yuilittle.bili

import android.content.Context
import android.content.Intent
import java.util.UUID

internal data class OnlineAudioLaunch(
    val entry: UgcEpisode,
    val startPositionMs: Long,
    val season: UgcSeason? = null,
    val favorite: FavoritePlayback? = null
)

// 整个队列只在进程内交接，避免大合集占满 Binder 缓冲区。重建可重复读取同一标识。
internal class AudioLaunchStore {
    private val recent = LinkedHashMap<String, OnlineAudioLaunch>()

    @Synchronized fun put(launch: OnlineAudioLaunch): String {
        val key = UUID.randomUUID().toString()
        recent[key] = launch
        if (recent.size > 3) recent.remove(recent.keys.first())
        return key
    }

    @Synchronized fun get(key: String): OnlineAudioLaunch? = recent[key]
}

internal object OnlineAudioLauncher {
    private val launches = AudioLaunchStore()
    private const val EXTRA_QUEUE = "online_audio_queue_key"
    private const val EXTRA_BVID = "online_audio_bvid"
    private const val EXTRA_AID = "online_audio_aid"
    private const val EXTRA_CID = "online_audio_cid"
    private const val EXTRA_TITLE = "online_audio_title"
    private const val EXTRA_DURATION = "online_audio_duration"
    private const val EXTRA_COVER = "online_audio_cover"
    private const val EXTRA_PUBLISHED_AT = "online_audio_published_at"
    private const val EXTRA_START_MS = "online_audio_start_ms"

    fun intent(context: Context, launch: OnlineAudioLaunch): Intent =
        Intent(context, AudioPlayerActivity::class.java).apply {
            val entry = launch.entry
            putExtra(EXTRA_QUEUE, launches.put(launch))
            putExtra(EXTRA_BVID, entry.bvid)
            putExtra(EXTRA_AID, entry.aid)
            putExtra(EXTRA_CID, entry.cid)
            putExtra(EXTRA_TITLE, entry.title.take(512))
            putExtra(EXTRA_DURATION, entry.duration)
            putExtra(EXTRA_COVER, entry.cover.takeIf { it.length <= 4096 }.orEmpty())
            putExtra(EXTRA_PUBLISHED_AT, entry.publishedAt)
            putExtra(EXTRA_START_MS, launch.startPositionMs)
        }

    fun read(intent: Intent?): OnlineAudioLaunch? {
        if (intent == null) return null
        intent.getStringExtra(EXTRA_QUEUE)?.let { key -> launches.get(key)?.let { return it } }
        val bvid = intent.getStringExtra(EXTRA_BVID) ?: return null
        val cid = intent.getLongExtra(EXTRA_CID, 0L)
        if (bvid.isBlank() || cid <= 0L) return null
        val entry = UgcEpisode(
            bvid = bvid,
            aid = intent.getLongExtra(EXTRA_AID, 0L),
            cid = cid,
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            duration = intent.getIntExtra(EXTRA_DURATION, 0),
            cover = intent.getStringExtra(EXTRA_COVER).orEmpty(),
            publishedAt = intent.getLongExtra(EXTRA_PUBLISHED_AT, 0L)
        )
        return OnlineAudioLaunch(entry, intent.getLongExtra(EXTRA_START_MS, 0L))
    }
}
