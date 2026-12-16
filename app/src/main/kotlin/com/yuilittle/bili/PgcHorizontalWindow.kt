package com.yuilittle.bili

import android.content.Context
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout

internal fun pgcWindow(count: Int, stride: Int, left: Int, viewport: Int, gap: Int = 0): IntRange {
    if (count == 0 || viewport <= 0) return IntRange.EMPTY
    val first = ((left + gap).coerceAtLeast(0) / stride).coerceAtMost(count - 1)
    val last = ((left + viewport - 1).coerceAtLeast(0) / stride).coerceAtMost(count - 1)
    return (first - 1).coerceAtLeast(0)..(last + 1).coerceAtMost(count - 1)
}

internal class PgcCard(context: Context) : LinearLayout(context) {
    val cover = ImageView(context)
}

internal open class PgcHorizontalWindow(
    context: Context,
    private val cardWidth: Int,
    private val gap: Int,
    private val inset: Int = 0,
    private val bottomInset: Int = 0,
    private val trailingGap: Int = 0,
    private val createCard: (PgcMedia) -> PgcCard
) : HorizontalScrollView(context) {
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }
    private val stride = cardWidth + gap
    private var items: List<PgcMedia> = emptyList()
    private var first = 0
    private val end get() = first + row.childCount

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = false
        addView(row, FrameLayout.LayoutParams(-2, -2))
    }

    fun submit(results: List<PgcMedia>) {
        recycleAll()
        items = results
        scrollTo(0, 0)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // ListView 首次量头部时还没有 width，必须在同一遍测量中给出卡片高度和完整滚动宽度。
        updateWindow(MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        updateWindow(width)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateWindow(width)
    }

    override fun onDetachedFromWindow() {
        recycleAll()
        super.onDetachedFromWindow()
    }

    private fun recycleAll() {
        while (row.childCount > 0) recycle(row.childCount - 1)
        first = 0
    }

    private fun recycle(at: Int) {
        val card = row.getChildAt(at) as PgcCard
        CoverLoader.clear(card.cover)
        row.removeViewAt(at)
    }

    private fun mount(index: Int, at: Int) {
        row.addView(createCard(items[index]), at, LinearLayout.LayoutParams(cardWidth, -2).apply {
            if (index > 0) leftMargin = gap
        })
    }

    private fun updateWindow(viewport: Int) {
        val range = pgcWindow(items.size, stride, scrollX - inset, viewport, gap)
        if (range.isEmpty() || first == range.first && end == range.last + 1) return
        while (row.childCount > 0 && first < range.first) {
            recycle(0)
            first++
        }
        while (row.childCount > 0 && end > range.last + 1) recycle(row.childCount - 1)
        if (row.childCount == 0) first = range.first
        while (first > range.first) mount(--first, 0)
        while (end <= range.last) mount(end, row.childCount)
        // 首张已挂载卡片若有左间距，它已包含在前面折叠的步长内。
        val leading = if (first == 0) 0 else first * stride - gap
        row.setPadding(inset + leading, 0, inset + (items.size - end) * stride + trailingGap, bottomInset)
    }
}
