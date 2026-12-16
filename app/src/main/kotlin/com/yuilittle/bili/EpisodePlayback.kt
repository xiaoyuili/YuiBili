package com.yuilittle.bili

import com.yuilittle.bili.DownloadManager.LocalPlayMode

internal fun UgcEpisode.samePlaybackPart(other: UgcEpisode): Boolean = when {
    cid > 0L && other.cid > 0L -> cid == other.cid
    bvid.isNotBlank() && other.bvid.isNotBlank() -> bvid == other.bvid
    else -> aid > 0L && aid == other.aid
}

/** 合集可能只给出稿件的首 P，只有该稿件唯一出现时才可按 BV 定位。 */
internal fun List<UgcEpisode>.queueIndex(bvid: String, aid: Long, cid: Long): Int {
    val exact = playingIndex(bvid, aid, cid)
    if (exact >= 0) return exact
    var match = -1
    forEachIndexed { i, ep ->
        if ((bvid.isNotBlank() && ep.bvid == bvid) || (aid > 0L && ep.aid == aid)) {
            if (match >= 0) return -1
            match = i
        }
    }
    return match
}

/** 同 BV 的多 P 必须先匹配 cid；只有缺 cid 的条目才允许按稿件匹配。 */
internal fun List<UgcEpisode>.playingIndex(bvid: String, aid: Long, cid: Long): Int {
    if (cid > 0) indexOfFirst { it.cid == cid }.takeIf { it >= 0 }?.let { return it }
    return indexOfFirst {
        (cid <= 0 || it.cid <= 0) && ((bvid.isNotBlank() && bvid == it.bvid) || (aid > 0 && aid == it.aid))
    }
}

internal fun nextEpisodeIndex(size: Int, current: Int, mode: LocalPlayMode, automatic: Boolean): Int? {
    if (current !in 0 until size) return null
    return when {
        automatic && mode == LocalPlayMode.SINGLE_LOOP -> current
        mode == LocalPlayMode.SHUFFLE && size > 1 -> (current + kotlin.random.Random.nextInt(1, size)) % size
        mode == LocalPlayMode.LIST_LOOP -> (current + 1) % size
        current + 1 < size -> current + 1
        else -> null
    }
}

internal fun seasonForEpisode(previous: UgcSeason?, received: UgcSeason?, bvid: String, aid: Long, cid: Long): UgcSeason? {
    // 跨稿件切集时，新详情可能只返回本 BV 的多 P/单条节选；此时应保持发起连播的合集。
    if (previous != null && previous.episodes.queueIndex(bvid, aid, cid) >= 0 &&
        (received == null || received.id != previous.id || received.episodes.size < previous.episodes.size)) return previous
    return received
}
