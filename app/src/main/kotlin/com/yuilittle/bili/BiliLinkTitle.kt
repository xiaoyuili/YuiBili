package com.yuilittle.bili

import android.os.SystemClock
import android.util.LruCache
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * B 站链接标题解析（有界 2 线程池 + LRU 缓存 + 失败冷却 + 同资源在途合并）：
 * - 消除此前每条评论创建裸 `Thread {}` 的开销；
 * - 同一视频/番剧链接在热评中高频出现时直接命中内存缓存，零网络往返。
 */
internal object BiliLinkTitle {

    private const val CACHE_TTL_MS = 10 * 60_000L
    private const val FAIL_COOLDOWN_MS = 60_000L

    private data class CacheEntry(val title: String?, val expireAtMs: Long)

    private val titleCache = object : LruCache<String, CacheEntry>(128) {}
    private val inFlight = ConcurrentHashMap<String, MutableList<(String?) -> Unit>>()
    private val shortVideoCache = object : LruCache<String, String>(128) {}
    private val shortLinkClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .authenticator(okhttp3.Authenticator.NONE)
            .proxyAuthenticator(okhttp3.Authenticator.NONE)
            .build()
    }

    private val pool = ThreadPoolExecutor(
        2, 2, 20L, TimeUnit.SECONDS, LinkedBlockingQueue(24)
    ).apply { allowCoreThreadTimeOut(true) }

    private val VIDEO_BVID_RE = Regex("""/video/(BV[0-9A-Za-z]+)""")
    private val QUERY_BVID_RE = Regex("""[?&]bvid=(BV[0-9A-Za-z]+)""")
    private val PLAY_EP_RE = Regex("""/bangumi/play/ep(\d+)""")
    private val QUERY_EP_RE = Regex("""[?&]ep_id=(\d+)""")

    fun warm(comments: List<VideoComment>) {
        val urls = linkedSetOf<String>()
        val candidates = comments.asSequence() + comments.asSequence().flatMap { it.replies.asSequence().take(2) }
        for (comment in candidates) {
            for (link in CommentLinkParser.findPlainLinks(comment.content)) {
                if (urls.size >= 6) break
                if (canonicalKey(link.url) != null) urls.add(link.url)
            }
            if (urls.size >= 6) break
        }
        resolveBatchAsync(urls.toList()) {}
    }

    fun rememberVideo(bvid: String, title: String) {
        if (title.isBlank() || title == bvid) return
        titleCache.put("bv:$bvid", CacheEntry(title, SystemClock.elapsedRealtime() + CACHE_TTL_MS))
    }

    /** 异步解析多个链接标题，命中缓存立即返回，未命中走有界线程池与单飞合并。 */
    fun resolveBatchAsync(urls: List<String>, onDone: (Map<String, String>) -> Unit) {
        if (urls.isEmpty()) return
        val result = HashMap<String, String>()
        val pending = ArrayList<Pair<String, String>>()
        val now = SystemClock.elapsedRealtime()
        for (url in urls) {
            val key = canonicalKey(url) ?: continue
            val cached = titleCache.get(key)
            if (cached != null && now < cached.expireAtMs) {
                if (!cached.title.isNullOrBlank()) result[url] = cached.title
            } else {
                pending.add(url to key)
            }
        }
        if (result.isNotEmpty()) onDone(HashMap(result))
        if (pending.isEmpty()) return
        for ((url, key) in pending) {
            resolveSingleAsync(url, key) { title ->
                if (!title.isNullOrBlank()) {
                    val snapshot = synchronized(result) {
                        result[url] = title
                        HashMap(result)
                    }
                    onDone(snapshot)
                }
            }
        }
    }

    private fun resolveSingleAsync(url: String, key: String, callback: (String?) -> Unit) {
        synchronized(inFlight) {
            val existing = inFlight[key]
            if (existing != null) {
                existing.add(callback)
                return
            }
            inFlight[key] = arrayListOf(callback)
        }
        try {
            pool.execute {
                val resolved = resolve(url)
                val ttl = if (resolved != null && resolved != videoId(url)) CACHE_TTL_MS else FAIL_COOLDOWN_MS
                titleCache.put(key, CacheEntry(resolved, SystemClock.elapsedRealtime() + ttl))
                val callbacks = synchronized(inFlight) { inFlight.remove(key) }.orEmpty()
                callbacks.forEach { it(resolved) }
            }
        } catch (_: RejectedExecutionException) {
            val callbacks = synchronized(inFlight) { inFlight.remove(key) }.orEmpty()
            callbacks.forEach { it(null) }
        }
    }

    fun cachedTitles(urls: List<String>): Map<String, String> {
        val now = SystemClock.elapsedRealtime()
        return urls.mapNotNull { url ->
            val key = canonicalKey(url) ?: return@mapNotNull null
            val entry = titleCache.get(key)
            if (entry != null && now < entry.expireAtMs && !entry.title.isNullOrBlank()) url to entry.title else null
        }.toMap()
    }

    /** 同步解析单个链接（供后台线程或单测直接调用）。 */
    fun resolve(url: String): String? {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (!isBiliUrl(url)) return null
        val directBvid = CommentLinkParser.videoId(url)
        if (directBvid != null) return videoTitle(directBvid) ?: directBvid
        val shortKey = shortKey(url)
        if (shortKey != null) {
            val bvid = shortVideoCache.get(shortKey) ?: resolveShortVideoId(url)
            if (bvid != null) {
                shortVideoCache.put(shortKey, bvid)
                return videoTitle(bvid) ?: bvid
            }
            return null
        }
        VIDEO_BVID_RE.find(url)?.let { return videoTitle(it.groupValues[1]) }
        QUERY_BVID_RE.find(url)?.let { return videoTitle(it.groupValues[1]) }
        PLAY_EP_RE.find(url)?.let {
            return episodeTitle(it.groupValues[1].toLongOrNull() ?: return null)
        }
        QUERY_EP_RE.find(url)?.let {
            return episodeTitle(it.groupValues[1].toLongOrNull() ?: return null)
        }
        return null
    }

    private fun canonicalKey(url: String): String? {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (!isBiliUrl(url)) return null
        CommentLinkParser.videoId(url)?.let { return "bv:$it" }
        shortKey(url)?.let { return "short:$it" }
        VIDEO_BVID_RE.find(url)?.let { return "bv:${it.groupValues[1]}" }
        QUERY_BVID_RE.find(url)?.let { return "bv:${it.groupValues[1]}" }
        PLAY_EP_RE.find(url)?.let { return "ep:${it.groupValues[1]}" }
        QUERY_EP_RE.find(url)?.let { return "ep:${it.groupValues[1]}" }
        return null
    }

    /** 同步返回链接中的 BV 号，短地址仅查询已解析缓存。 */
    fun videoId(url: String): String? = CommentLinkParser.videoId(url)
        ?: shortKey(url)?.let { shortVideoCache.get(it) }

    /** 是否 B 站自家链接（用于决定显示标题还是原链接）。 */
    fun isBiliUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return host in BILI_HOSTS || host == "www.bilibili.com" || host == "m.bilibili.com"
    }

    private fun shortKey(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in SHORT_HOSTS || uri.userInfo != null || uri.port != -1) return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        return "${uri.scheme.lowercase()}://$host${uri.rawPath.orEmpty()}${uri.rawQuery?.let { "?$it" } ?: ""}"
    }

    private fun resolveShortVideoId(url: String): String? = runCatching {
        val request = okhttp3.Request.Builder().url(url).get().build()
        shortLinkClient.newCall(request).execute().use { response ->
            if (response.code !in 300..399) return null
            val location = response.header("Location") ?: return null
            val target = URI(url).resolve(location).toString()
            CommentLinkParser.videoId(target)
        }
    }.getOrNull()

    private fun videoTitle(bvid: String): String? = runCatching {
        val data = getJson("https://api.bilibili.com/x/web-interface/view?bvid=$bvid")
            .optJSONObject("data") ?: return null
        data.optString("title").takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun episodeTitle(epId: Long): String? = runCatching {
        val result = getJson("https://api.bilibili.com/pgc/view/web/season?ep_id=$epId")
            .optJSONObject("result") ?: return null
        val episodes = result.optJSONArray("episodes")
        if (episodes != null) {
            for (i in 0 until episodes.length()) {
                val ep = episodes.optJSONObject(i) ?: continue
                if (ep.optLong("id") != epId) continue
                ep.optString("share_copy").takeIf { it.isNotBlank() }?.let { return it }
                ep.optString("long_title").takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        result.optString("season_title").takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun getJson(address: String): JSONObject {
        val request = BiliHttp.request(address)
            .header("Referer", "https://www.bilibili.com/")
            .header("User-Agent", NETWORK_USER_AGENT)
            .build()
        return BiliHttp.client.newCall(request).execute().use(BiliHttp::json)
    }

    private val BILI_HOSTS = setOf("bilibili.com", "b23.tv", "bili2233.cn", "acg.tv")
    private val SHORT_HOSTS = setOf("b23.tv", "bili2233.cn", "acg.tv")
}
