package com.yuilittle.bili

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import android.widget.LinearLayout
import android.widget.ScrollView

internal fun masonryFooterVisible(waitForPlacement: Boolean, placed: Int, total: Int): Boolean =
    !waitForPlacement || (total > 0 && placed == total)

/** 双列瀑布流。每列只挂载连续的一段卡片，首尾用 padding 保持滚动范围。 */
internal class SpaceMasonryDynamicView(
    private val activity: Activity,
    horizontalPaddingDp: Int = Ds.Space.md,
    columnGapDp: Int = Ds.Space.sm,
    cardBottomGapDp: Int = Ds.Space.sm,
    private val columnsForWidth: ((Int) -> Int)? = null,
    private val makeCard: ((SpaceDynamic, Int) -> View)? = null
) : ScrollView(activity) {
    var onScrollYChanged: ((Int) -> Unit)? = null
    var onNearBottom: (() -> Unit)? = null
    var onRebuildNeeded: (() -> Unit)? = null

    private val forwardFling = OverScroller(activity)
    private val gap = dp(columnGapDp)
    private val bottomGap = dp(cardBottomGapDp)
    private val lanes = mutableListOf<Lane>()
    private val row = LinearLayout(activity).apply { isBaselineAligned = false }
    private val footerHost = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var waitForPlacement = false
    private var items: List<SpaceDynamic> = emptyList()
    private var highlight = ""
    private lateinit var openDetail: (SpaceDynamic) -> Unit
    private lateinit var openVideo: (String?, Long?) -> Unit
    private lateinit var feedback: (String) -> Unit
    private var cardWidth = 0
    private var placed = 0
    private var dispatched = -1
    private var scheduled = false
    private var resizing = false

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        val pad = dp(horizontalPaddingDp)
        setPadding(pad, dp(Ds.Space.sm), pad, dp(Ds.Space.lg))
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        configureColumns(2)
        content.addView(row, LinearLayout.LayoutParams(-1, -2))
        content.addView(footerHost, LinearLayout.LayoutParams(-1, -2))
        addView(content, LayoutParams(-1, -2))
    }

    private fun configureColumns(count: Int) {
        row.removeAllViews()
        lanes.clear()
        repeat(count) { index ->
            val lane = Lane()
            lanes.add(lane)
            row.addView(lane.column, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) leftMargin = gap
            })
        }
    }

    fun setFooter(footer: View, waitForPlacement: Boolean = false) {
        this.waitForPlacement = waitForPlacement
        footerHost.removeAllViews()
        footerHost.addView(footer, LinearLayout.LayoutParams(-1, -2))
        syncFooter()
    }

    private fun syncFooter() {
        footerHost.visibility = if (masonryFooterVisible(waitForPlacement, placed, items.size)) VISIBLE else GONE
    }

    private inner class Lane {
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val indices = ArrayList<Int>()
        private val offsets = arrayListOf(0)
        private var first = 0
        private val end get() = first + column.childCount
        val extent get() = offsets.last()
        private val top get() = offsets[first]
        private val bottom get() = offsets[end]

        fun reset() {
            while (column.childCount > 0) discard(column.childCount - 1)
            first = 0
            indices.clear()
            offsets.clear()
            offsets.add(0)
            syncPadding()
        }

        private fun discard(index: Int) {
            val card = column.getChildAt(index)
            column.removeViewAt(index)
            SpaceDynamicCardUi.clearImages(card)
        }

        fun trim(from: Int, to: Int, anchor: Int) {
            while (column.childCount > 0 && offsets[first + 1] <= from) {
                discard(0)
                first++
            }
            while (column.childCount > 0 && offsets[end - 1] >= to) discard(column.childCount - 1)
            if (column.childCount == 0) {
                val index = offsets.binarySearch(anchor)
                first = if (index >= 0) index else (-index - 2).coerceAtLeast(0)
            }
            syncPadding()
        }

        private fun syncPadding() {
            val tail = extent - bottom
            if (column.paddingTop != top || column.paddingBottom != tail) {
                column.setPadding(0, top, 0, tail)
            }
        }

        fun needsAbove(from: Int) = first > 0 && top > from
        fun needsBelow(to: Int) = end < indices.size && bottom < to

        fun restore(above: Boolean) {
            if (above) first--
            val pos = if (above) first else end
            mount(indices[pos], if (above) 0 else column.childCount, offsets[pos + 1] - offsets[pos])
            syncPadding()
        }

        fun append(index: Int) {
            val size = mount(index, column.childCount, 0)
            indices.add(index)
            offsets.add(extent + size)
        }

        private fun mount(index: Int, at: Int, knownSize: Int): Int {
            val card = makeCard?.invoke(items[index], cardWidth) ?: SpaceDynamicCardUi.createCard(
                activity, items[index], highlight, cardWidth, true, openDetail, openVideo, feedback
            )
            // 同一列宽下卡片高度固定。图片到达时不让 drawable 的原始尺寸改变列高。
            if (knownSize == 0) {
                card.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            }
            val size = if (knownSize == 0) card.measuredHeight + bottomGap else knownSize
            column.addView(card, at, LinearLayout.LayoutParams(cardWidth, size - bottomGap).apply {
                bottomMargin = bottomGap
            })
            return size
        }
    }

    fun syncItems(
        items: List<SpaceDynamic>,
        highlightKeyword: String = "",
        forceRebuild: Boolean = false,
        onOpenDetail: (SpaceDynamic) -> Unit,
        onOpenVideo: (bvid: String?, aid: Long?) -> Unit,
        onFeedback: (String) -> Unit
    ) {
        if (forceRebuild || items.size < placed || highlightKeyword != highlight) resetWindow()
        this.items = items
        syncFooter()
        highlight = highlightKeyword
        openDetail = onOpenDetail
        openVideo = onOpenVideo
        feedback = onFeedback
        schedule()
    }

    private fun resetWindow() {
        forwardFling.forceFinished(true)
        removeCallbacks(frame)
        scheduled = false
        placed = 0
        syncFooter()
        dispatched = -1
        lanes.forEach { it.reset() }
        scrollTo(0, 0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        val available = w - paddingLeft - paddingRight
        val count = columnsForWidth?.invoke(available) ?: 2
        if (count != lanes.size) {
            resetWindow()
            configureColumns(count)
        }
        val next = (available - gap * (count - 1)) / count
        if (next != cardWidth) {
            cardWidth = next
            removeCallbacks(rebuild)
            resizing = placed > 0
            if (resizing) postDelayed(rebuild, 160L)
        }
        schedule()
    }

    private val rebuild = Runnable {
        resizing = false
        val callback = onRebuildNeeded
        if (callback != null) callback() else {
            resetWindow()
            schedule()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (resizing) post(rebuild) else schedule()
    }

    override fun onDetachedFromWindow() {
        forwardFling.forceFinished(true)
        removeCallbacks(frame)
        removeCallbacks(rebuild)
        scheduled = false
        super.onDetachedFromWindow()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollYChanged?.invoke(t)
        schedule()
    }

    override fun fling(velocityY: Int) {
        if (velocityY <= 0) {
            forwardFling.forceFinished(true)
            super.fling(velocityY)
            return
        }
        // 分页会在惯性滚动中延长内容。固定松手时的下界会让系统回弹到旧页底。
        forwardFling.fling(0, scrollY, 0, velocityY, 0, 0, 0, Int.MAX_VALUE)
        postInvalidateOnAnimation()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) forwardFling.forceFinished(true)
        return super.dispatchTouchEvent(ev)
    }

    fun returnToTop() {
        forwardFling.forceFinished(true)
        smoothScrollTo(0, 0)
    }

    override fun computeScroll() {
        if (!forwardFling.computeScrollOffset()) {
            super.computeScroll()
            return
        }
        val target = forwardFling.currY
        scrollTo(0, target)
        if (scrollY < target) forwardFling.forceFinished(true)
        if (!forwardFling.isFinished) postInvalidateOnAnimation()
    }

    private fun schedule() {
        if (scheduled || resizing || !isAttachedToWindow || items.isEmpty() || cardWidth <= 0 || height <= 0) return
        scheduled = true
        postOnAnimation(frame)
    }

    private val frame = Runnable {
        scheduled = false
        if (!resizing && isAttachedToWindow && height > 0 && cardWidth > 0 && items.isNotEmpty()) fillWindow()
    }

    private fun fillWindow() {
        val start = System.nanoTime()
        val y = (scrollY - paddingTop).coerceAtLeast(0)
        val bottom = scrollY + height - paddingTop
        val ahead = bottom + height + height / 2
        // 卸载边界比预建边界宽半屏，避免在同一位置反复建卡。
        lanes.forEach { it.trim(y - height * 2, bottom + height * 2, y) }
        for (i in 0 until 2) {
            if (!fillOne(y, bottom) && !fillOne(y - height, ahead)) break
            if (i == 1 || System.nanoTime() - start >= 3_000_000L) {
                schedule()
                break
            }
        }
        if (placed == items.size && dispatched != placed &&
            lanes.maxOf { it.extent } <= ahead &&
            (scrollY > 0 || lanes.maxOf { it.extent } <= bottom)) {
            dispatched = placed
            onNearBottom?.invoke()
        }
    }

    private fun fillOne(from: Int, to: Int): Boolean {
        val shorter = lanes.minBy { it.extent }
        val below = lanes.firstOrNull { it.needsBelow(to) }
        val above = lanes.firstOrNull { it.needsAbove(from) }
        when {
            below != null -> below.restore(false)
            above != null -> above.restore(true)
            placed < items.size && shorter.extent < to -> {
                shorter.append(placed)
                placed++
                if (placed == items.size) syncFooter()
            }
            else -> return false
        }
        return true
    }
}
