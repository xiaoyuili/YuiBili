package com.yuilittle.bili

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

internal object DanmakuWords {
    data class Words(val local: Set<String>, val cloud: Set<String>, val removed: Set<String>) {
        val activeCloud = cloud - removed
        val all = local + activeCloud
        fun without(word: String) = copy(local = local - word,
            removed = if (word in cloud) removed + word else removed)
    }

    fun uid(): Long {
        if (!BiliSessionStore.isLoggedIn()) return 0L
        return BiliSessionStore.cookie().substringAfter("DedeUserID=", "").substringBefore(';').trim()
            .toLongOrNull()?.takeIf { it > 0 } ?: BiliSessionStore.cachedProfile()?.uid ?: -1L
    }

    private fun prefs(context: Context) = context.getSharedPreferences("danmaku_words", Context.MODE_PRIVATE)

    fun read(context: Context): Words {
        val id = uid()
        val store = prefs(context)
        return Words(store.getStringSet("local", null).orEmpty(),
            if (id > 0L) store.getStringSet("cloud_$id", null).orEmpty() else emptySet(),
            if (id > 0L) store.getStringSet("removed_$id", null).orEmpty() else emptySet())
    }

    fun save(context: Context, words: Words) {
        val id = uid()
        val editor = prefs(context).edit().putStringSet("local", words.local)
        if (id > 0L) editor.putStringSet("removed_$id", words.removed)
        editor.apply()
        DanmakuSettingsStore.refreshWords()
    }

    fun sync(context: Context, done: (String) -> Unit): Call? {
        val id = uid()
        if (id <= 0L) {
            done(if (id == 0L) "请先登录 B 站账号" else "暂未取得账号信息，请稍后再试")
            return null
        }
        val app = context.applicationContext
        val session = BiliSessionStore.snapshot()
        val handler = Handler(Looper.getMainLooper())
        val request = BiliHttp.request("https://api.bilibili.com/x/dm/filter/user")
            .header("Cookie", session.cookie).build()
        val call = BiliHttp.client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post { if (!call.isCanceled()) done("网络异常，保留上次同步结果") }
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    val root = response.use { check(it.isSuccessful); BiliHttp.json(it) }
                    check(root.optInt("code", -1) == 0)
                    val rules = root.getJSONObject("data").getJSONArray("rule")
                    buildSet<String> {
                        for (i in 0 until rules.length()) {
                            val rule = rules.getJSONObject(i)
                            if (rule.getInt("type") != 0 || !rule.optBoolean("opened", true)) continue
                            val word = rule.getString("filter").trim()
                            if (word.isNotEmpty()) add(word)
                        }
                    }
                }.getOrNull()
                handler.post {
                    if (call.isCanceled()) return@post
                    when {
                        !BiliSessionStore.isCurrent(session) || uid() != id -> done("账号已切换，请重新同步")
                        result == null -> done("同步失败，保留上次同步结果")
                        else -> {
                            prefs(app).edit().putStringSet("cloud_$id", result).apply()
                            DanmakuSettingsStore.refreshWords()
                            done("同步完成，本机启用 ${read(app).activeCloud.size} 个云端关键词")
                        }
                    }
                }
            }
        })
        return call
    }
}
