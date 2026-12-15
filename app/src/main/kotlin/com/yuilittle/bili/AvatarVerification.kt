package com.yuilittle.bili

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal object AvatarVerification {
    private const val PERSONAL = 0
    private const val ORGANIZATION = 1
    private data class Entry(val type: Int, val expires: Long)
    private val cache = LruCache<Long, Entry>(512)
    private val pending = mutableMapOf<Long, MutableList<WeakReference<View>>>()
    private val awaiting = WeakHashMap<View, Long>()

    fun type(user: JSONObject?): Int? {
        if (user == null) return null
        for (key in arrayOf("official_verify", "official", "Official", "officialVerify")) {
            val value = user.optJSONObject(key)?.optString("type")?.toIntOrNull() ?: continue
            if (value in -1..1) return value
        }
        return null
    }

    private fun cached(mid: Long): Int? = cache.get(mid)?.takeIf { it.expires > SystemClock.elapsedRealtime() }?.type

    fun bind(view: View, mid: Long?, type: Int?) {
        awaiting.remove(view)
        val uid = mid?.takeIf { it > 0L }
        if (uid != null && type != null) cache.put(uid, Entry(type, SystemClock.elapsedRealtime() + 600_000L))
        val verified = type ?: uid?.let(::cached)
        val color = when (verified) {
            PERSONAL -> Ds.colors.verificationGold
            ORGANIZATION -> Ds.colors.cold
            else -> null
        }
        val size = view.layoutParams?.width ?: 0
        val thickness = Ds.dp(view.context, 1) * if (size >= Ds.dp(view.context, 56)) 1.65f else 1.25f
        view.foreground = color?.let { Ds.circle(Color.TRANSPARENT, it, thickness.roundToInt().coerceAtLeast(1)) }
    }

    // 视频详情的 owner 常常只有昵称、头像和 UID；列表中的评论不逐条补查。
    fun bindProfile(view: View, mid: Long, type: Int? = null) {
        bind(view, mid, type)
        if (mid <= 0L || type != null || cached(mid) != null) return
        awaiting[view] = mid
        pending[mid]?.let { it.add(WeakReference(view)); return }
        pending[mid] = mutableListOf(WeakReference(view))
        val request = BiliHttp.request("https://api.bilibili.com/x/web-interface/card?mid=$mid").build()
        BiliHttp.client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = complete(mid, null)
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    val root = response.use { BiliHttp.json(it) }
                    val card = root.optJSONObject("data")?.optJSONObject("card")
                    if (root.optInt("code", -1) == 0 && card?.optLong("mid") == mid) type(card) else null
                }.getOrNull()
                complete(mid, result)
            }
        })
    }

    private fun complete(mid: Long, result: Int?) {
        Handler(Looper.getMainLooper()).post {
            val resolved = cached(mid) ?: result
            for (ref in pending.remove(mid).orEmpty()) {
                val view = ref.get() ?: continue
                if (awaiting[view] == mid) bind(view, mid, resolved)
            }
        }
    }
}

private val Ds.Palette.verificationGold: Int
    get() = if (this === Ds.palette(true)) Color.rgb(255, 209, 80) else Color.rgb(247, 185, 22)
