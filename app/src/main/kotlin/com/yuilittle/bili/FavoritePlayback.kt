package com.yuilittle.bili

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * 收藏夹「播放全部」队列：只在从收藏夹播放全部进入时携带。
 * 携带该队列时，播放页与后台音频页都以收藏夹列表为准，不再使用视频自身的 ugc_season。
 */
internal data class FavoritePlayback(
    val folderId: Long,
    val folderName: String,
    val entries: List<UgcEpisode>,
    /** 入口视频在 entries 中的下标。 */
    val startIndex: Int = 0,
    val startPositionMs: Long = 0L
)

internal object FavoritePlaybackLauncher {
    private const val EXTRA_KEY = "fav_play_key"

    internal fun normalized(playback: FavoritePlayback): FavoritePlayback? {
        // 收藏接口经常省略 cid，播放或下载时再补全。
        var start = 0
        val entries = playback.entries.filterIndexed { index, ep ->
            val valid = ep.bvid.isNotBlank()
            if (valid && index < playback.startIndex) start++
            valid
        }
        if (entries.isEmpty()) return null
        return playback.copy(
            entries = entries, startIndex = start.coerceAtMost(entries.lastIndex),
            startPositionMs = playback.startPositionMs.coerceAtLeast(0L)
        )
    }

    fun intent(context: Context, playback: FavoritePlayback): Intent =
        Intent(context, VideoDetailActivity::class.java).apply {
            val snapshot = normalized(playback) ?: return@apply
            val entry = snapshot.entries[snapshot.startIndex]
            // 缓存失效时，仍可用普通播放入口打开起始视频。
            putExtra(VideoDetailActivity.EXTRA_BVID, entry.bvid.takeIf { it.length <= 64 })
            putExtra(VideoDetailActivity.EXTRA_AID, entry.aid)
            putExtra(VideoDetailActivity.EXTRA_CID, entry.cid)
            putExtra(EXTRA_KEY, LaunchPayloads.put(context, snapshot) { toJson(it).toString() })
        }

    fun read(context: Context, intent: Intent?): FavoritePlayback? {
        val key = intent?.getStringExtra(EXTRA_KEY) ?: return null
        return LaunchPayloads.read(context, key) { fromJson(JSONObject(it)) }
    }

    fun toJson(playback: FavoritePlayback) = JSONObject().apply {
        put("folderId", playback.folderId)
        put("folderName", playback.folderName)
        put("startIndex", playback.startIndex)
        put("startPositionMs", playback.startPositionMs)
        put("entries", playback.entries.toEpisodeJson())
    }

    fun fromJson(json: JSONObject): FavoritePlayback = requireNotNull(normalized(FavoritePlayback(
        folderId = json.getLong("folderId"), folderName = json.optString("folderName"),
        entries = json.getJSONArray("entries").readEpisodes(), startIndex = json.optInt("startIndex"),
        startPositionMs = json.optLong("startPositionMs")
    )))
}

internal fun List<UgcEpisode>.toEpisodeJson() = JSONArray().also { episodes ->
    for (ep in this) episodes.put(JSONObject().apply {
        put("bvid", ep.bvid)
        put("aid", ep.aid)
        put("cid", ep.cid)
        put("title", ep.title)
        put("duration", ep.duration)
        put("cover", ep.cover)
        put("publishedAt", ep.publishedAt)
        put("charge", ep.charge)
        if (ep.owner.isNotBlank()) put("owner", ep.owner)
    })
}

internal fun JSONArray.readEpisodes(): List<UgcEpisode> = List(length()) { index ->
    val ep = getJSONObject(index)
    UgcEpisode(
        bvid = ep.optString("bvid"), aid = ep.optLong("aid"), cid = ep.optLong("cid"),
        title = ep.optString("title"), duration = ep.optInt("duration"), cover = ep.optString("cover"),
        publishedAt = ep.optLong("publishedAt"), charge = ep.optBoolean("charge"), owner = ep.optString("owner")
    )
}
