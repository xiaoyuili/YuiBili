package com.yuilittle.bili

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

internal data class FollowingLoad(val refresh: Boolean, val offset: String, val skipped: Int = 0)

internal class FollowingPages(private val video: Boolean) {
    private val ids = HashSet<String>()
    val items = ArrayList<SpaceDynamic>()
    var cursor = ""
        private set
    var loaded = false
        private set

    fun start(refresh: Boolean) = FollowingLoad(refresh, if (refresh) "" else cursor)

    private fun key(item: SpaceDynamic) = if (video) item.video?.bvid?.takeIf { it.isNotBlank() } ?: item.id else item.id

    fun accept(load: FollowingLoad, page: CursorPage<SpaceDynamic>): FollowingLoad? {
        val next = page.nextOffset?.takeIf { page.hasMore && it.isNotBlank() && it != load.offset }.orEmpty()
        val fresh = page.items.filter { load.refresh || key(it) !in ids }
        if (fresh.isEmpty() && next.isNotEmpty()) {
            // 追加时已扫描的空页可以提交。刷新链的偏移量只属于本次请求，不能用来续接旧列表。
            if (!load.refresh) cursor = next
            if (load.skipped < 3) return load.copy(offset = next, skipped = load.skipped + 1)
            if (load.refresh && items.isNotEmpty()) return null
        }
        if (load.refresh) {
            items.clear()
            ids.clear()
        }
        fresh.forEach { if (ids.add(key(it))) items.add(it) }
        cursor = next
        loaded = true
        return null
    }
}

internal class FollowingFeedView(context: Context) : FrameLayout(context) {
    private val activity = context as Activity
    private val tablet = LayoutMode.isTablet
    private val c = Ds.colors
    private val pager = RootPager(context)
    private var active = false
    private var selected = 0
    private var session = BiliSessionStore.snapshot()
    private val panels = Array(2) { Panel(it == 1) }
    private val tabs = Array(2) { index ->
        TextView(context).apply {
            text = if (index == 0) "全部" else "视频"
            textSize = 15f
            gravity = Gravity.CENTER
            isFocusable = true
            setOnClickListener {
                if (selected == index) scrollToTop() else pager.showPage(index, !MotionTokens.isReduced(context))
            }
        }
    }

    init {
        setBackgroundColor(c.bg)
        val headerTop = if (tablet) dp(8) else dp(Ds.Space.sm) + dp(2)
        val headerHeight = if (tablet) dp(48) else dp(40) - dp(2)
        val bar = LinearLayout(context).apply {
            isBaselineAligned = false
            setPadding(dp(Ds.Space.xs), 0, dp(Ds.Space.xs), 0)
        }
        tabs.forEachIndexed { index, tab ->
            bar.addView(tab, LinearLayout.LayoutParams(dp(74), -1).apply {
                if (index == 1) leftMargin = dp(Ds.Space.sm)
            })
        }
        val marker = View(context).apply { background = Ds.card(context, c.accent, null, 2) }
        var tabProgress = 0f
        fun syncMarker(progress: Float) {
            tabProgress = progress
            val start = tabs[0].left + (tabs[0].width - marker.width) / 2f
            val end = tabs[1].left + (tabs[1].width - marker.width) / 2f
            marker.x = bar.left + homeTabIndicatorOffset(start, end, progress)
        }
        val header = FrameLayout(context).apply {
            addView(bar, LayoutParams(-2, -1, if (tablet) Gravity.START else Gravity.CENTER_HORIZONTAL))
            addView(marker, LayoutParams(dp(28), dp(3), Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(2) })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncMarker(tabProgress) }
        }
        addView(header, LayoutParams(-1, headerHeight).apply {
            topMargin = headerTop
            if (tablet) marginStart = dp(14)
        })
        pager.prioritizeHorizontalGestures = true
        panels.forEach { pager.addPage(it) }
        pager.setOnPageScrollListener(::syncMarker)
        pager.setOnPageSelectedListener { select(it) }
        pager.setOnPageRevealListener { if (active) panels[it].ensureLoaded() }
        addView(pager, LayoutParams(-1, -1).apply { topMargin = headerTop + headerHeight })
        pager.showPage(0, false)
        select(0)
    }

    private fun select(index: Int) {
        selected = index
        tabs.forEachIndexed { i, tab ->
            tab.isSelected = i == index
            tab.setTextColor(if (tab.isSelected) c.accent else c.muted)
            tab.typeface = Ds.body(tab.isSelected)
        }
        if (active) panels[index].ensureLoaded()
    }

    fun scrollToTop() = panels[selected].list.returnToTop()

    fun setActive(value: Boolean) {
        active = value
        if (!BiliSessionStore.isCurrent(session)) {
            session = BiliSessionStore.snapshot()
            panels.forEach { it.reset() }
        }
        if (active) panels[selected].ensureLoaded()
    }

    override fun onDetachedFromWindow() {
        panels.forEach { it.stopLoading() }
        super.onDetachedFromWindow()
    }

    private inner class Panel(private val video: Boolean) : FrameLayout(activity) {
        private var pages = FollowingPages(video)
        private var request: BiliRequest? = null
        private var failed = false
        private val footer = TextView(context).apply {
            setTextColor(c.muted)
            textSize = 13f
            minimumHeight = dp(48)
            gravity = Gravity.CENTER
        }
        private val message = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(c.muted)
            setLineSpacing(dp(6).toFloat(), 1f)
            setPadding(dp(24), dp(16), dp(24), dp(16))
            visibility = GONE
        }
        private val spinner = ProgressBar(context).apply {
            indeterminateTintList = ColorStateList.valueOf(c.accent)
            visibility = GONE
        }
        val list = SpaceMasonryDynamicView(activity,
            horizontalPaddingDp = if (tablet) 16 else if (video) 12 else 0,
            columnGapDp = 14, cardBottomGapDp = if (tablet || video) 14 else 0,
            columnsForWidth = { available ->
                val scale = resources.configuration.fontScale.coerceAtLeast(1f)
                when {
                    !tablet -> 1
                    video -> {
                        val minWidth = dp(216) * scale.coerceAtMost(1.25f)
                        ((available + dp(14)) / (minWidth + dp(14))).toInt().coerceIn(1, 4)
                    }
                    else -> ((available + dp(14)) / (dp(218) * scale + dp(14))).toInt().coerceIn(1, 3)
                }
            }, makeCard = { item, width ->
                if (video) followingVideoCard(activity, item, width)
                else SpaceDynamicCardUi.createCard(activity, item, cardWidthPx = width, cardMode = tablet, following = true,
                    onOpenDetail = ::openDetail, onOpenVideo = ::openVideo, onFeedback = ::feedback)
            })
        private val threshold = dp(52)
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var eligible = false
        private var dragging = false
        private var refreshPending = false

        init {
            list.setPadding(list.paddingLeft, dp(8), list.paddingRight, dp(if (tablet) 28 else 88))
            list.setFooter(footer, waitForPlacement = true)
            list.onNearBottom = { if (!failed && pages.cursor.isNotEmpty()) load(pages.start(false)) }
            addView(list, LayoutParams(-1, -1))
            addView(message, LayoutParams(-1, -2, Gravity.CENTER).apply { bottomMargin = dp(36) })
            addView(spinner, LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })
            if (tablet) {
                val top = ScrollToTopButton(context) { list.returnToTop() }
                addView(top, LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.END).apply {
                    rightMargin = dp(12); bottomMargin = dp(20)
                })
                list.onScrollYChanged = { y -> top.setShown(y > list.height) }
            }
        }

        private fun openDetail(item: SpaceDynamic) = SpaceDynamicDetailActivity.open(activity, item)
        private fun openVideo(bvid: String?, aid: Long?) = VideoDetailActivity.open(activity, bvid.orEmpty(), aid ?: 0L)
        private fun feedback(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        private fun sync(replace: Boolean) = list.syncItems(pages.items, forceRebuild = replace,
            onOpenDetail = ::openDetail, onOpenVideo = ::openVideo, onFeedback = ::feedback)

        fun reset() {
            stopLoading()
            pages = FollowingPages(video)
            failed = false
            message.visibility = GONE
            footer.visibility = GONE
            sync(true)
        }

        fun stopLoading() {
            request?.cancel()
            request = null
            spinner.visibility = GONE
            list.animate().cancel()
            list.translationY = 0f
            dragging = false
            if (pages.loaded && !failed) showPageState()
        }

        private fun showMessage(label: String, click: (() -> Unit)? = null) {
            message.text = label
            message.visibility = VISIBLE
            message.setOnClickListener { click?.invoke() }
            message.isClickable = click != null
        }

        private fun showFooter(label: String, click: (() -> Unit)? = null) {
            footer.text = label
            footer.visibility = VISIBLE
            footer.setOnClickListener { click?.invoke() }
            footer.isClickable = click != null
        }

        fun ensureLoaded() {
            if (!BiliSessionStore.isLoggedIn()) {
                showMessage("登录后查看关注的 UP 主动态\n前往我的") {
                    context.startActivity(Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(EXTRA_SWITCH_TO_ACCOUNT, true))
                }
            } else if (!pages.loaded && !failed) load(pages.start(true))
        }

        private fun showPageState() {
            val more = pages.cursor.isNotEmpty()
            when {
                pages.items.isEmpty() && more -> showMessage("继续查看更早的动态") { load(pages.start(false)) }
                pages.items.isEmpty() -> showMessage(if (video) "关注的 UP 主暂未投稿视频" else "关注的 UP 主暂无动态")
                more -> showFooter("点击加载更多") { load(pages.start(false)) }
                else -> showFooter("已经到底了")
            }
        }

        private fun load(current: FollowingLoad) {
            if (request != null || !BiliSessionStore.isCurrent(session)) return
            failed = false
            message.visibility = GONE
            footer.visibility = GONE
            if (current.refresh || pages.items.isEmpty()) {
                spinner.visibility = VISIBLE
                spinner.alpha = 1f
                if (pages.items.isNotEmpty()) moveList(dp(44).toFloat())
            } else showFooter("正在加载…")
            request = BiliSpaceApi.fetchFollowingFeed(video, current.offset) { page, error ->
                request = null
                if (!BiliSessionStore.isCurrent(session)) return@fetchFollowingFeed
                if (page == null) {
                    failed = pages.items.isEmpty() || !current.refresh
                    settle()
                    if (pages.items.isEmpty()) showMessage("${error ?: "加载失败"}\n点击重试") { load(current) }
                    else if (current.refresh) {
                        feedback(error ?: "刷新失败")
                        showPageState()
                    } else showFooter("加载失败，点击重试") { load(current) }
                    return@fetchFollowingFeed
                }
                val next = pages.accept(current, page)
                if (next != null) {
                    load(next)
                    return@fetchFollowingFeed
                }
                settle()
                sync(current.refresh)
                showPageState()
            }
        }

        private fun moveList(y: Float) {
            list.animate().cancel()
            if (MotionTokens.isReduced(context)) list.translationY = y
            else list.animate().translationY(y).setDuration(160).start()
        }
        private fun settle() {
            spinner.visibility = GONE
            moveList(0f)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x; startY = event.y
                    eligible = request == null && list.scrollY == 0 && BiliSessionStore.isLoggedIn()
                }
                MotionEvent.ACTION_MOVE -> if (eligible) {
                    val dy = event.y - startY
                    val dx = abs(event.x - startX)
                    if (dy < -slop || dx > slop && dx > dy) eligible = false
                    else if (dy > slop && dy > dx && list.scrollY == 0) {
                        dragging = true
                        refreshPending = false
                        parent.requestDisallowInterceptTouchEvent(true)
                        list.animate().cancel()
                        return true
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!dragging) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val distance = ((event.y - startY) * 0.5f).coerceIn(0f, threshold * 1.5f)
                    list.translationY = distance
                    spinner.visibility = VISIBLE
                    spinner.alpha = (distance / threshold).coerceAtMost(1f)
                    refreshPending = distance >= threshold
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    parent.requestDisallowInterceptTouchEvent(false)
                    if (refreshPending && event.actionMasked == MotionEvent.ACTION_UP) load(pages.start(true)) else settle()
                }
            }
            return true
        }
    }
}
