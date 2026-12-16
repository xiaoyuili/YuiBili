package com.yuilittle.bili

import android.content.Context
import android.content.Intent
import org.json.JSONObject

internal data class OnlineAudioLaunch(
    val entry: UgcEpisode,
    val startPositionMs: Long,
    val season: UgcSeason? = null,
    val favorite: FavoritePlayback? = null
)

internal fun List<UgcEpisode>.audioIndex(current: UgcEpisode?): Int =
    if (current == null) -1 else playingIndex(current.bvid, current.aid, current.cid)

internal fun OnlineAudioLaunch.audioSourceQueue(): ArrayList<UgcEpisode> {
    val queue = ArrayList(favorite?.entries ?: season?.episodes.orEmpty())
    val index = if (favorite == null && season?.isMultiPage == true) queue.audioIndex(entry)
        else queue.queueIndex(entry.bvid, entry.aid, entry.cid)
    if (index < 0) queue.add(0, entry)
    else if (queue[index].cid != entry.cid && entry.cid > 0) {
        // 合集或收藏夹可能只给父稿件的首 P，保留它在原队列里的位置。
        queue[index] = entry
    }
    return queue
}

internal object OnlineAudioLauncher {
    private fun encode(launch: OnlineAudioLaunch) = JSONObject().apply {
        put("entry", listOf(launch.entry).toEpisodeJson())
        put("position", launch.startPositionMs)
        launch.season?.let { season ->
            put("season", JSONObject().apply {
                put("id", season.id)
                put("title", season.title)
                put("cover", season.cover)
                put("parts", season.isMultiPage)
                put("items", season.episodes.toEpisodeJson())
            })
        }
        launch.favorite?.let { put("favorite", FavoritePlaybackLauncher.toJson(it)) }
    }.toString()

    private fun decode(text: String): OnlineAudioLaunch {
        val json = JSONObject(text)
        val season = json.optJSONObject("season")?.let {
            UgcSeason(it.getLong("id"), it.getString("title"), it.getString("cover"),
                it.getJSONArray("items").readEpisodes(), it.getBoolean("parts"))
        }
        return OnlineAudioLaunch(json.getJSONArray("entry").readEpisodes().single(), json.getLong("position"),
            season, json.optJSONObject("favorite")?.let(FavoritePlaybackLauncher::fromJson))
    }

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
            putExtra(EXTRA_QUEUE, LaunchPayloads.put(context, launch, ::encode))
            putExtra(EXTRA_BVID, entry.bvid)
            putExtra(EXTRA_AID, entry.aid)
            putExtra(EXTRA_CID, entry.cid)
            putExtra(EXTRA_TITLE, entry.title.take(512))
            putExtra(EXTRA_DURATION, entry.duration)
            putExtra(EXTRA_COVER, entry.cover.takeIf { it.length <= 4096 }.orEmpty())
            putExtra(EXTRA_PUBLISHED_AT, entry.publishedAt)
            putExtra(EXTRA_START_MS, launch.startPositionMs)
        }

    fun read(context: Context, intent: Intent): OnlineAudioLaunch? {
        intent.getStringExtra(EXTRA_QUEUE)?.let { key -> LaunchPayloads.read(context, key, ::decode)?.let { return it } }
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
