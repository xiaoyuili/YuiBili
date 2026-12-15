package com.yuilittle.bili

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Main-thread only. Times and ages are in milliseconds. */
internal object RecommendHistory {
    private var history: ExposureHistory? = null
    private var epoch = Long.MIN_VALUE
    private var profileUid: Long? = null
    private var scope: String? = null

    private fun currentScope(context: Context): String? = synchronized(BiliSessionStore) {
        BiliSessionStore.init(context)
        val session = BiliSessionStore.snapshot()
        val uid = BiliSessionStore.cachedProfile()?.uid
        if (epoch != session.epoch || profileUid != uid) {
            scope = exposureScope(BiliSessionStore.cookie(), uid)
            epoch = session.epoch
            profileUid = uid
        }
        scope
    }

    private fun history(context: Context): ExposureHistory {
        history?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences("recommend_history", Context.MODE_PRIVATE)
        val handler = Handler(Looper.getMainLooper())
        return ExposureHistory(prefs.all, { flush -> handler.postDelayed({ flush() }, 2_000L) }) { changes ->
            val editor = prefs.edit()
            for ((key, time) in changes) {
                if (time == null) editor.remove(key) else editor.putLong(key, time)
            }
            editor.apply()
        }.also { history = it }
    }

    fun age(context: Context, id: String, now: Long): Long? {
        val owner = currentScope(context) ?: return null
        return history(context).age(owner, id, now)
    }

    fun record(context: Context, ids: Collection<String>, now: Long) {
        if (ids.isEmpty()) return
        val owner = currentScope(context) ?: return
        history(context).record(owner, ids, now)
    }
}

internal fun exposureScope(cookie: String, profileUid: Long?): String? {
    val uid = cookie.splitToSequence(';')
        .map { it.trim() }
        .filter { it.startsWith("DedeUserID=") }
        .mapNotNull { it.substringAfter('=').trim().toLongOrNull()?.takeIf { n -> n > 0 } }
        .firstOrNull() ?: profileUid?.takeIf { it > 0 }
    if (uid != null) return "u$uid"
    return if (BiliSessionStore.isLoggedIn(cookie)) null else "anon"
}

internal class ExposureHistory(
    saved: Map<String, *>,
    private val schedule: (() -> Unit) -> Unit,
    private val persist: (Map<String, Long?>) -> Unit
) {
    private val times = linkedMapOf<String, Long>()
    private val pending = mutableMapOf<String, Long?>()
    private var lastNow = Long.MIN_VALUE

    init {
        saved.entries.sortedBy { it.value as? Long }.forEach { (key, value) ->
            if (value is Long) times[key] = value else change(key, null)
        }
    }

    private fun change(key: String, time: Long?) {
        times.remove(key)
        if (time != null) times[key] = time
        val first = pending.isEmpty()
        pending[key] = time
        if (first) schedule {
            persist(pending)
            pending.clear()
        }
    }

    private fun prune(now: Long) {
        if (now < lastNow || lastNow == Long.MIN_VALUE) {
            times.filterValues { it > now || it < 0 }.keys.forEach { change(it, null) }
        }
        lastNow = now
        while (times.isNotEmpty()) {
            val oldest = times.entries.first()
            if (times.size <= 3000 && now - oldest.value < 72 * 60 * 60 * 1000L) break
            change(oldest.key, null)
        }
    }

    fun age(owner: String, id: String, now: Long): Long? {
        prune(now)
        return times["$owner:${id.trim()}"]?.let { now - it }
    }

    fun record(owner: String, ids: Collection<String>, now: Long) {
        prune(now)
        for (id in ids) {
            if (id.isBlank()) continue
            val key = "$owner:${id.trim()}"
            val previous = times[key]
            if (previous == null || now - previous >= 2_000L) change(key, now)
        }
        prune(now)
    }
}
