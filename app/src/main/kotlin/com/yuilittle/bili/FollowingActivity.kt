package com.yuilittle.bili

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

internal data class FollowingUser(val mid: Long, val name: String, val face: String, val sign: String, val verification: Int?, val mutual: Boolean)

internal object FollowingVisits {
    var revision = 0L
    fun uid(): Long = BiliSessionStore.cookie().substringAfter("DedeUserID=", "").substringBefore(';').trim().toLongOrNull()
        ?: BiliSessionStore.cachedProfile()?.uid ?: 0L

    fun read(context: Context, uid: Long): List<Long> = context.getSharedPreferences("following_visits", Context.MODE_PRIVATE)
        .getString(uid.toString(), "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    fun record(context: Context, mid: Long) {
        val uid = uid()
        if (uid <= 0 || uid == mid || !BiliSessionStore.isLoggedIn()) return
        val recent = listOf(mid) + read(context, uid).filterNot { it == mid }.take(99)
        context.getSharedPreferences("following_visits", Context.MODE_PRIVATE).edit()
            .putString(uid.toString(), recent.joinToString(",")).apply()
    }
}

class FollowingActivity : Activity() {
    private val session by lazy { BiliSessionStore.snapshot() }
    private val uid by lazy { FollowingVisits.uid() }
    private val records = linkedMapOf<Long, FollowingUser>()
    private var visible = emptyList<FollowingUser>()
    private val pending = mutableSetOf<Long>()
    private val changes = mutableMapOf<Long, Boolean>()
    private var recent = emptyMap<Long, Int>()
    private var visits = true
    private var query = ""
    private var page = 1
    private var total = -1
    private var ended = false
    private var failure: String? = null
    private var request: BiliRequest? = null
    private var opened = 0L
    private lateinit var list: ListView
    private lateinit var footer: TextView
    private lateinit var count: TextView
    private lateinit var tabs: List<TextView>
    private val adapter = Cards()
    private var columns = 1
    private val next = Runnable { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        LayoutMode.applyScreenOrientation(this)
        Theme.applySystemBars(this)
        if (uid <= 0L || !BiliSessionStore.isLoggedIn(session.cookie)) {
            Toast.makeText(this, "请重新登录后查看关注", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        visits = savedInstanceState?.getBoolean("visits", true) ?: true
        val c = Ds.colors
        val wide = LayoutMode.isWideScreen(this)
        columns = when {
            !wide -> 1
            resources.configuration.screenWidthDp >= 820 -> 3
            else -> 2
        }
        val inset = dp(if (wide) 24 else 14)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.bg)
        }
        val heading = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(inset - dp(10), dp(6), inset, dp(6))
        }
        heading.addView(Ds.backIcon(this, c.text) { finish() }.apply { contentDescription = "返回" }, LinearLayout.LayoutParams(dp(44), dp(44)))
        heading.addView(TextView(this).apply {
            text = "我的关注"
            textSize = 18f
            typeface = Ds.display()
            setTextColor(c.text)
        })
        count = TextView(this).apply {
            textSize = 13f
            setTextColor(c.muted)
            setPadding(dp(8), 0, 0, 0)
        }
        heading.addView(count)
        root.addView(heading, LinearLayout.LayoutParams(-1, -2))
        val field = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.pill(context, c.surface, c.lineSoft)
            setPadding(dp(14), 0, 0, 0)
        }
        field.addView(Ds.searchIcon(this), LinearLayout.LayoutParams(dp(17), dp(17)))
        val input = EditText(this).apply {
            background = null
            textSize = 14f
            hint = "搜索已关注的 UP 主"
            setHintTextColor(c.subtle)
            setTextColor(c.text)
            setSingleLine()
            setPadding(dp(9), 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ ->
                getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
                true
            }
        }
        field.addView(input, LinearLayout.LayoutParams(0, -1, 1f))
        val clear = FrameLayout(this).apply {
            visibility = View.INVISIBLE
            contentDescription = "清空输入"
            addView(Ds.closeIcon(context), FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
            setOnClickListener { input.text.clear() }
        }
        field.addView(clear, LinearLayout.LayoutParams(dp(42), -1))
        if (wide) {
            heading.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            heading.addView(field, LinearLayout.LayoutParams(dp(310), dp(42)))
        } else root.addView(field, LinearLayout.LayoutParams(-1, dp(42)).apply { setMargins(inset, 0, inset, dp(4)) })
        val strip = LinearLayout(this).apply { setPadding(inset, 0, inset, 0) }
        tabs = listOf("最近访问", "最近关注").mapIndexed { index, title ->
            TextView(this).apply {
                text = title
                textSize = 14f
                gravity = Gravity.CENTER
                Ds.bindPressFeedback(this)
                setOnClickListener {
                    if (visits != (index == 0)) {
                        visits = index == 0
                        restart()
                    }
                }
                strip.addView(this, LinearLayout.LayoutParams(dp(88), dp(36)).apply { marginEnd = dp(4) })
            }
        }
        root.addView(strip, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, dp(6)) })
        footer = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            minimumHeight = dp(60)
            setOnClickListener { failure = null; load() }
        }
        list = FollowingList(this).apply {
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            clipToPadding = false
            setPadding(inset, dp(4), inset, dp(20))
            addFooterView(footer, null, false)
            adapter = this@FollowingActivity.adapter
            setRecyclerListener { row -> (row as? Row)?.release() }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) = Unit
                override fun onScroll(view: AbsListView, first: Int, shown: Int, all: Int) {
                    if (shown > 0 && first + shown >= all - 1 && records.isNotEmpty()) scheduleMore()
                }
            })
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        input.setText(savedInstanceState?.getString("query").orEmpty())
        query = input.text.toString().trim()
        clear.visibility = if (query.isBlank()) View.INVISIBLE else View.VISIBLE
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s.toString().trim()
                clear.visibility = if (s.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
                list.removeCallbacks(next)
                render(true)
            }
        })
        restart()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("visits", visits)
        out.putString("query", query)
        super.onSaveInstanceState(out)
    }

    private fun restart() {
        request?.cancel()
        request = null
        list.removeCallbacks(next)
        tabs.forEachIndexed { index, tab ->
            val active = visits == (index == 0)
            tab.isSelected = active
            tab.typeface = Ds.body(active)
            tab.setTextColor(if (active) Ds.colors.accent else Ds.colors.muted)
            tab.background = if (active) Ds.pill(this, Ds.colors.accentSoft) else null
        }
        recent = FollowingVisits.read(this, uid).withIndex().associate { it.value to it.index }
        records.clear()
        total = -1
        page = 1
        ended = false
        failure = null
        load()
    }

    private fun scheduleMore() {
        if (request != null || failure != null || ended) return
        list.removeCallbacks(next)
        list.postDelayed(next, 250L)
    }

    private fun load() {
        if (request != null || ended || !BiliSessionStore.isCurrent(session)) return
        request = BiliApi.followings(session, uid, page, visits) { users, size, error ->
            request = null
            if (isDestroyed || isFinishing) return@followings
            failure = error
            if (error == null) {
                val before = records.size
                users.forEach { records[it.mid] = it }
                total = size
                ended = before == records.size || if (size >= 0) records.size >= size else users.size < 50
                page++
            }
            render(page == 2)
        }
        if (page == 1) render(true) else status()
    }

    private fun render(reset: Boolean) {
        val matches = records.values.filter { it.name.contains(query, ignoreCase = true) }
        visible = if (visits && recent.isNotEmpty()) matches.sortedBy { recent[it.mid] ?: Int.MAX_VALUE } else matches
        adapter.notifyDataSetChanged()
        if (reset) list.setSelection(0)
        status()
        if (query.isNotBlank() || visits && recent.isNotEmpty() && recent.keys.any { it !in records }) scheduleMore()
    }

    private fun status() {
        count.text = when {
            query.isNotEmpty() -> "匹配 ${visible.size} 人"
            total >= 0 -> total.toString()
            else -> ""
        }
        footer.text = when {
            failure != null -> "${failure}，点击重试"
            request != null -> if (query.isBlank()) "正在加载关注…" else "正在查找…"
            !ended -> "加载更多"
            visible.isNotEmpty() -> "没有更多关注了"
            query.isNotEmpty() -> "没有找到相关 UP 主"
            else -> "还没有关注 UP 主"
        }
        footer.isClickable = request == null && !ended
        footer.setTextColor(if (footer.isClickable) Ds.colors.accent else Ds.colors.muted)
    }

    private fun toggle(user: FollowingUser) {
        if (!BiliSessionStore.isCurrent(session) || !pending.add(user.mid)) return
        val target = !(changes[user.mid] ?: LikeStateBridge.resolveFollow(user.mid, true))
        adapter.notifyDataSetChanged()
        BiliApi.modifyRelation(user.mid, target) { ok, error ->
            pending.remove(user.mid)
            if (!BiliSessionStore.isCurrent(session)) return@modifyRelation
            if (ok) {
                LikeStateBridge.rememberFollow(user.mid, target)
                BiliSpaceApi.invalidateProfileCache(user.mid)
                FollowingVisits.revision++
                changes[user.mid] = target
            }
            if (isDestroyed || isFinishing) return@modifyRelation
            if (!ok) Toast.makeText(this, error ?: "操作失败，请重试", Toast.LENGTH_SHORT).show()
            adapter.notifyDataSetChanged()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::list.isInitialized) return
        if (!BiliSessionStore.isCurrent(session)) { finish(); return }
        if (opened > 0) {
            changes.remove(opened)
            recent = FollowingVisits.read(this, uid).withIndex().associate { it.value to it.index }
            opened = 0L
            render(visits)
        }
    }

    override fun onDestroy() {
        request?.cancel()
        if (::list.isInitialized) list.removeCallbacks(next)
        super.onDestroy()
    }

    private class FollowingList(context: Context) : ListView(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val density = resources.displayMetrics.density
        private val reduced = MotionTokens.isReduced(context)
        private var position = 0f
        private var lastFrame = 0L

        init {
            isVerticalScrollBarEnabled = false
            isSmoothScrollbarEnabled = true
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val range = computeVerticalScrollRange() - computeVerticalScrollExtent()
            if (childCount == 0 || range <= 0 || (!canScrollVertically(-1) && !canScrollVertically(1))) {
                lastFrame = 0L
                return
            }
            val target = when {
                !canScrollVertically(-1) -> 0f
                !canScrollVertically(1) -> 6f
                else -> (computeVerticalScrollOffset() * 6f / range).coerceIn(0f, 6f)
            }
            val now = drawingTime
            val delta = target - position
            if (reduced || lastFrame == 0L || kotlin.math.abs(delta) < 0.005f) {
                position = target
            } else {
                val elapsed = (now - lastFrame).coerceIn(1L, 32L)
                position += delta * (1f - kotlin.math.exp(-4f * elapsed / MotionTokens.smallMs))
                postInvalidateOnAnimation()
            }
            lastFrame = now
            val colors = Ds.colors
            val x = width - paddingRight / 2f
            val step = minOf(12f * density, height / 8f)
            for (index in 0..6) {
                val distance = kotlin.math.abs(position - index)
                val weight = (1f - distance * 0.5f).coerceAtLeast(0f)
                val emphasis = weight * weight * (3f - 2f * weight)
                paint.color = colors.subtle
                paint.alpha = 120
                val y = height * 0.5f + (index - 3) * step
                val radius = (1.65f + emphasis * 2.1f) * density
                canvas.drawCircle(x, y, radius, paint)
                if (emphasis > 0f) {
                    paint.color = colors.accent
                    paint.alpha = (255 * emphasis).toInt()
                    canvas.drawCircle(x, y, radius, paint)
                }
            }
        }
    }

    private inner class Cards : BaseAdapter() {
        override fun getCount() = (visible.size + columns - 1) / columns
        override fun getItem(position: Int) = visible[position * columns]
        override fun getItemId(position: Int) = getItem(position).mid
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View =
            (recycled as? Row ?: Row()).apply { bind(position * columns) }
    }

    private inner class Row : LinearLayout(this@FollowingActivity) {
        init {
            isBaselineAligned = false
            setPadding(0, 0, 0, dp(9))
            repeat(columns) { addView(Card(), LayoutParams(0, -1, 1f).apply { if (it > 0) marginStart = dp(10) }) }
        }
        fun bind(start: Int) {
            for (i in 0 until childCount) {
                val card = getChildAt(i) as Card
                val user = visible.getOrNull(start + i)
                card.visibility = if (user == null) INVISIBLE else VISIBLE
                if (user == null) card.release() else card.bind(user)
            }
        }
        fun release() { for (i in 0 until childCount) (getChildAt(i) as Card).release() }
    }

    private inner class Card : LinearLayout(this@FollowingActivity) {
        private val avatar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ds.circle(Ds.colors.cover)
            Ds.clipRounded(this, Ds.Radius.round)
        }
        private val name = TextView(context).apply {
            textSize = 15f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.text)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val sign = TextView(context).apply {
            textSize = 12f
            setTextColor(Ds.colors.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val button = LinearLayout(context).apply { gravity = Gravity.CENTER; isFocusable = true }
        private val badge = LinearLayout(context).apply { gravity = Gravity.CENTER }
        private val label = TextView(context).apply { textSize = 12f; typeface = Ds.body(true) }
        private val tick = Ds.checkIcon(context, Ds.colors.muted, 1.6f)
        private val plus = Ds.plusIcon(context, Ds.colors.accent, 1.7f)
        private var bound: FollowingUser? = null
        init {
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.card(context)
            setPadding(dp(12), dp(10), dp(6), dp(10))
            val edge = dp(if (columns == 1) 48 else 42)
            addView(avatar, LayoutParams(edge, edge))
            val info = LinearLayout(context).apply { orientation = VERTICAL; addView(name); addView(sign) }
            addView(info, LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            badge.addView(tick, LayoutParams(dp(14), dp(14)))
            badge.addView(plus, LayoutParams(dp(14), dp(14)))
            badge.addView(label, LayoutParams(-2, -2).apply { marginStart = dp(2) })
            button.addView(badge, LayoutParams(dp(68), dp(32)))
            addView(button, LayoutParams(dp(80), dp(48)))
            Ds.bindPressFeedback(button)
            button.setOnClickListener { bound?.let { toggle(it) } }
            setOnClickListener {
                bound?.let { user ->
                    opened = user.mid
                    SpaceActivity.open(this@FollowingActivity, user.mid, user.name, user.face, user.verification)
                }
            }
        }
        fun bind(user: FollowingUser) {
            if (bound != user) {
                release()
                bound = user
                name.text = user.name
                sign.text = user.sign.ifBlank { "UID ${user.mid}" }
                AvatarVerification.bind(avatar, user.mid, user.verification)
                if (user.face.isNotBlank()) CoverLoader.load(avatar, user.face, thumbEdge = dp(64))
            }
            val following = changes[user.mid] ?: LikeStateBridge.resolveFollow(user.mid, true)
            val busy = user.mid in pending
            val c = Ds.colors
            tick.visibility = if (following && !busy) VISIBLE else GONE
            plus.visibility = if (!following && !busy) VISIBLE else GONE
            label.text = when { busy -> "处理中…"; following -> "已关注"; else -> "关注" }
            label.setTextColor(if (following) c.muted else c.accent)
            badge.background = Ds.pill(context, if (following) c.surfaceRaised else c.accentSoft)
            button.isEnabled = !busy
            button.contentDescription = (if (following) "取消关注" else "关注") + user.name
        }
        fun release() {
            bound = null
            CoverLoader.clear(avatar)
            AvatarVerification.bind(avatar, null, null)
        }
    }
}
