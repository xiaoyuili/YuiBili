package com.yuilittle.bili

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

internal data class VideoFilters(val order: String = "", val duration: Int = 0)

internal class SearchResultTabs(private val host: Activity, private val applyFilters: () -> Unit) : LinearLayout(host) {
    val pager = RootPager(host).apply { prioritizeHorizontalGestures = true }
    private val users = SearchUsersView(host)
    private val filter = FrameLayout(host)
    private val labels = listOf("视频", "用户").map { TextView(host).apply { text = it } }
    private var popup: PopupWindow? = null
    private var keyword = ""
    private var loaded = false
    var filters = VideoFilters()
        private set

    init {
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        val group = FrameLayout(host)
        val line = View(host).apply { background = Ds.pill(host, Ds.colors.accent) }
        val tabs = LinearLayout(host)
        labels.forEachIndexed { index, label ->
            label.gravity = Gravity.CENTER
            label.textSize = 15f
            label.setOnClickListener { pager.showPage(index, !MotionTokens.isReduced(host)) }
            tabs.addView(label, LayoutParams(dp(62), dp(44)))
        }
        group.addView(tabs)
        group.addView(line, FrameLayout.LayoutParams(dp(22), dp(3), Gravity.BOTTOM).apply {
            leftMargin = dp(20)
            bottomMargin = dp(3)
        })
        addView(group)
        addView(View(host), LayoutParams(0, 1, 1f))
        addView(filter, LayoutParams(dp(56), dp(44)))
        Ds.bindPressFeedback(filter, 0.92f)
        filter.setOnClickListener { showPopup() }
        pager.setOnPageScrollListener { line.translationX = dp(62) * it }
        pager.setOnPageSelectedListener { select(it) }
        select(0)
        updateIcon()
    }

    fun attach(video: View) {
        pager.addPage(video)
        pager.addPage(users)
    }

    fun start(query: String, state: VideoFilters = filters, page: Int = pager.currentIndex()) {
        filters = state
        updateIcon()
        if (keyword != query || query.isEmpty()) {
            keyword = query
            loaded = false
            users.clear()
        }
        pager.showPage(page, false)
    }

    private fun select(index: Int) {
        labels.forEachIndexed { i, label ->
            label.isSelected = i == index
            label.typeface = if (i == index) Ds.display() else Ds.body()
            label.setTextColor(if (i == index) Ds.colors.accent else Ds.colors.muted)
        }
        filter.visibility = if (index == 0) VISIBLE else INVISIBLE
        if (index == 1 && !loaded && keyword.isNotEmpty()) {
            loaded = true
            users.search(keyword)
        }
    }

    private fun updateIcon() {
        val active = filters != VideoFilters()
        filter.contentDescription = if (active) "视频筛选，已启用" else "视频筛选"
        filter.removeAllViews()
        filter.addView(Ds.filterIcon(host, if (active) Ds.colors.accent else Ds.colors.text), FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER))
        if (active) filter.addView(View(host).apply { background = Ds.circle(Ds.colors.accent) }, FrameLayout.LayoutParams(dp(6), dp(6), Gravity.END).apply {
            rightMargin = dp(11)
            topMargin = dp(9)
        })
    }

    fun commit(next: VideoFilters) {
        if (filters == next) return
        filters = next
        updateIcon()
        applyFilters()
    }

    fun dismiss() { popup?.dismiss() }

    private fun showPopup() {
        if (popup != null) return
        val c = Ds.colors
        val panel = LinearLayout(host).apply {
            orientation = VERTICAL
            background = Ds.card(host, c.surface, c.line, Ds.Radius.card)
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        val body = LinearLayout(host).apply { orientation = VERTICAL }
        val scroll = ScrollView(host).apply { addView(body) }
        panel.addView(scroll, LayoutParams(-1, 0, 1f))
        var draft = filters
        val styles = mutableListOf<() -> Unit>()
        fun section(title: String, entries: List<String>, selected: () -> Int, choose: (Int) -> Unit) {
            body.addView(TextView(host).apply {
                text = title
                typeface = Ds.display()
                textSize = 14f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(c.text)
            }, LayoutParams(-1, dp(36)))
            val columns = if (rootView.width < dp(330) || resources.configuration.fontScale > 1.2f) 2 else 3
            var row = LinearLayout(host)
            entries.forEachIndexed { index, value ->
                if (index % columns == 0) {
                    row = LinearLayout(host)
                    body.addView(row, LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
                }
                val chip = TextView(host).apply {
                    text = value
                    gravity = Gravity.CENTER
                    setPadding(dp(3), dp(7), dp(3), dp(7))
                    textSize = 13f
                    minimumHeight = dp(36)
                    Ds.bindPressFeedback(this)
                    setOnClickListener { choose(index); styles.forEach { it() } }
                }
                styles += {
                    val active = index == selected()
                    chip.isSelected = active
                    chip.setTextColor(if (active) c.accent else c.text)
                    chip.typeface = Ds.body(active)
                    chip.background = Ds.pill(host, if (active) c.accentSoft else c.surfaceRaised)
                }
                row.addView(chip, LayoutParams(0, -2, 1f).apply { if (index % columns != 0) marginStart = dp(8) })
            }
            while (row.childCount < columns) row.addView(View(host), LayoutParams(0, 1, 1f).apply { marginStart = dp(8) })
        }
        val orders = listOf("", "click", "pubdate", "dm", "stow", "scores")
        section("排序方式", listOf("综合", "最多播放", "最新发布", "最多弹幕", "最多收藏", "最多评论"), { orders.indexOf(draft.order) }) { draft = draft.copy(order = orders[it]) }
        section("视频时长", listOf("全部时长", "10分钟以下", "10–30分钟", "30–60分钟", "60分钟以上"), { draft.duration }) { draft = draft.copy(duration = it) }
        styles.forEach { it() }
        val buttons = LinearLayout(host)
        listOf("重置", "应用").forEachIndexed { index, title ->
            val btn = TextView(host).apply {
                text = title
                textSize = 14f
                typeface = Ds.body(true)
                gravity = Gravity.CENTER
                background = Ds.pill(host, if (index == 0) c.surfaceRaised else c.accent)
                setTextColor(if (index == 0) c.text else c.onAccent)
                Ds.bindPressFeedback(this)
                setOnClickListener {
                    if (index == 0) { draft = VideoFilters(); styles.forEach { it() }; scroll.scrollTo(0, 0) }
                    else { dismiss(); commit(draft) }
                }
            }
            buttons.addView(btn, LayoutParams(0, dp(40), 1f).apply { if (index == 1) marginStart = dp(12) })
        }
        panel.addView(buttons, LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val xy = IntArray(2)
        filter.getLocationInWindow(xy)
        val w = minOf(dp(350), rootView.width - dp(24))
        val x = (xy[0] - w - dp(4)).coerceAtLeast(dp(12))
        val y = xy[1] + if (x + w > xy[0]) filter.height else 0
        val visible = android.graphics.Rect()
        getWindowVisibleDisplayFrame(visible)
        val origin = IntArray(2)
        rootView.getLocationOnScreen(origin)
        val available = (visible.bottom - origin[1] - y - dp(12)).coerceAtLeast(dp(140))
        panel.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST))
        val h = panel.measuredHeight
        val window = PopupWindow(panel, w, h, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = dp(5).toFloat()
            setOnDismissListener { popup = null }
        }
        popup = window
        window.showAtLocation(filter, Gravity.TOP or Gravity.LEFT, x, y)
    }

    override fun onDetachedFromWindow() {
        dismiss()
        super.onDetachedFromWindow()
    }
}
