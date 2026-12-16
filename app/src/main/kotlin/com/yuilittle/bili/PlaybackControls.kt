package com.yuilittle.bili

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.HorizontalScrollView
import android.widget.TextView
import com.yuilittle.bili.DownloadManager.LocalPlayMode

internal fun playerTapDetector(context: Context, single: () -> Unit, armDouble: () -> Unit, double: (Float) -> Unit): GestureDetector {
    val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    return GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        private var downX = 0f
        private var downY = 0f
        private var moved = false
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { single(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { armDouble(); return true }
        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = e.x; downY = e.y; moved = false
            } else if (kotlin.math.abs(e.x - downX) > slop || kotlin.math.abs(e.y - downY) > slop) moved = true
            if (e.actionMasked == MotionEvent.ACTION_UP && !moved &&
                e.eventTime - e.downTime < android.view.ViewConfiguration.getLongPressTimeout()) double(e.x)
            return true
        }
    }).apply { setIsLongpressEnabled(false) }
}

internal fun cancelTapDetector(detector: GestureDetector, event: MotionEvent) {
    val cancel = MotionEvent.obtain(event)
    cancel.action = MotionEvent.ACTION_CANCEL
    detector.onTouchEvent(cancel)
    cancel.recycle()
}

internal fun showPlayerSpeedMenu(anchor: View, host: View, speeds: FloatArray, selected: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit): PopupWindow? {
    val ctx = anchor.context
    val vertical = !LayoutMode.isTablet
    val row = LinearLayout(ctx).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        setPadding(dp(6), dp(4), dp(6), dp(4))
    }
    val scroll = (if (vertical) android.widget.ScrollView(ctx) else HorizontalScrollView(ctx)).apply {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        background = Ds.plate(0xE6181A20.toInt(), 0x26FFFFFF, Ds.hairline(ctx), ctx.dp(12).toFloat())
        addView(row)
    }
    val popup = PopupWindow(scroll, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = true
        elevation = ctx.dp(4).toFloat()
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    }
    speeds.forEachIndexed { i, speed ->
        val choice = TextView(ctx).apply {
            text = "${speed}×"
            setSingleLine()
            textSize = if (vertical) 14f else 13f
            typeface = Ds.body(true)
            includeFontPadding = false
            gravity = Gravity.CENTER
            isSelected = i == selected
            isFocusable = true
            contentDescription = "$speed 倍速"
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setTextColor(if (isSelected) Ds.colors.accent else Color.WHITE)
            if (isSelected) background = rounded(0x28F27D9E, dp(8))
            setOnClickListener { popup.dismiss(); onPick(i) }
            Ds.bindPressFeedback(this, 0.96f)
        }
        row.addView(choice, LinearLayout.LayoutParams(
            if (vertical) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).also {
            choice.minWidth = ctx.dp(if (vertical) 72 else 48)
            choice.minHeight = ctx.dp(if (vertical) 36 else 48)
        })
    }
    val bounds = android.graphics.Rect()
    if (!host.getGlobalVisibleRect(bounds)) { onDismiss(); return null }
    val rootLocation = IntArray(2)
    host.rootView.getLocationOnScreen(rootLocation)
    bounds.offset(rootLocation[0], rootLocation[1])
    val windowBounds = android.graphics.Rect()
    host.getWindowVisibleDisplayFrame(windowBounds)
    if (!bounds.intersect(windowBounds) || bounds.width() <= ctx.dp(16)) { onDismiss(); return null }
    val margin = ctx.dp(8)
    row.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    popup.width = minOf(row.measuredWidth, (bounds.width() - margin * 2).coerceAtLeast(1))
    popup.height = minOf(row.measuredHeight, bounds.height().coerceAtLeast(1))
    val location = IntArray(2)
    anchor.getLocationOnScreen(location)
    val left = (location[0] + anchor.width - popup.width)
        .coerceIn(bounds.left + margin, maxOf(bounds.left + margin, bounds.right - margin - popup.width))
    val top = (location[1] - popup.height - margin)
        .coerceIn(bounds.top, maxOf(bounds.top, bounds.bottom - popup.height))
    val layoutListener = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (l != ol || t != ot || r != or || b != ob) popup.dismiss()
    }
    host.addOnLayoutChangeListener(layoutListener)
    popup.setOnDismissListener {
        host.removeOnLayoutChangeListener(layoutListener)
        onDismiss()
    }
    popup.showAsDropDown(anchor, left - location[0], top - location[1] - anchor.height, Gravity.LEFT)
    scroll.post {
        val item = row.getChildAt(selected)
        if (vertical) scroll.scrollTo(0, item.top + (item.height - popup.height) / 2)
        else scroll.scrollTo(item.left + (item.width - popup.width) / 2, 0)
    }
    return popup
}

internal fun savedOnlinePlayMode(prefs: SharedPreferences): LocalPlayMode =
    LocalPlayMode.entries.firstOrNull { it.name == prefs.getString("online_queue_mode", null) } ?: LocalPlayMode.SEASON_SEQUENCE

internal class EpisodeModeButton(context: Context, mode: () -> LocalPlayMode, onPick: (LocalPlayMode) -> Unit) : android.widget.FrameLayout(context) {
    private val icon = PlayModeIconView(context, mode(), COLOR_MUTED, 1.7f)

    init {
        addView(icon, LayoutParams(dp(20), dp(20), Gravity.CENTER))
        isFocusable = true
        update(mode())
        Ds.bindPressFeedback(this, 0.92f)
        setOnClickListener {
            val modes = LocalPlayMode.entries
            showAnchoredMenu(this, modes.map { it.label() }, modes.indexOf(mode())) { i -> onPick(modes[i]) }
        }
    }

    fun update(mode: LocalPlayMode) {
        icon.update(mode, COLOR_MUTED)
        contentDescription = "播放模式：${mode.label()}"
    }
}

internal class EpisodeSheetOrder(private val count: Int) {
    var reversed = false
        private set

    fun toggle() { reversed = !reversed }
    fun sourceIndex(position: Int) = if (reversed) count - 1 - position else position
}

internal fun LinearLayout.addEpisodeSortButton(order: EpisodeSheetOrder, onChange: () -> Unit) {
    val button = android.widget.FrameLayout(context)
    val icon = SortOrderIconView(context, DownloadManager.SeasonSortOrder.OLDEST_FIRST, COLOR_MUTED, 1.7f)
    button.addView(icon, android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
    button.isFocusable = true
    button.contentDescription = "当前正序，切换为倒序"
    Ds.bindPressFeedback(button, 0.92f)
    button.setOnClickListener {
        order.toggle()
        if (order.reversed) {
            icon.update(DownloadManager.SeasonSortOrder.NEWEST_FIRST, COLOR_ROSE)
            button.contentDescription = "当前倒序，切换为正序"
        } else {
            icon.update(DownloadManager.SeasonSortOrder.OLDEST_FIRST, COLOR_MUTED)
            button.contentDescription = "当前正序，切换为倒序"
        }
        onChange()
    }
    addView(button, LinearLayout.LayoutParams(dp(44), dp(44)))
}

internal fun LinearLayout.addEpisodeActions(index: Int, total: Int, mode: () -> LocalPlayMode,
    pick: (LocalPlayMode) -> Unit, open: () -> Unit): EpisodeModeButton {
    val button = EpisodeModeButton(context, mode, pick)
    addView(button, LinearLayout.LayoutParams(dp(48), dp(48)))
    val all = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        isFocusable = true
        Ds.bindPressFeedback(this)
        setOnClickListener { open() }
        addView(TextView(context).apply {
            text = if (index >= 0) "${index + 1}/$total" else "共${total}集"
            textSize = 12f
            typeface = Ds.body(true)
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            isSingleLine = true
            setTextColor(COLOR_ROSE)
        })
        addView(TextView(context).apply {
            text = "全部"
            textSize = 13f
            includeFontPadding = false
            isSingleLine = true
            setTextColor(COLOR_MUTED)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        addView(Ds.chevronRightIcon(context, COLOR_MUTED), LinearLayout.LayoutParams(dp(16), dp(16)))
    }
    addView(all, LinearLayout.LayoutParams(-2, dp(48)))
    return button
}

/** 横条有可能在全屏隐藏状态下重建，等实际视口完成布局再居中并绑定可见卡片。 */
internal fun HorizontalScrollView.bindEpisodeViewport(index: Int, step: Int, cardWidth: Int, total: Int, bind: (Int, Int) -> Unit) {
    addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right > left && right - left != oldRight - oldLeft) post {
            if (width > 0 && isAttachedToWindow) {
                val offset = (index.coerceAtLeast(0) * step - (width - cardWidth) / 2).coerceIn(0, (total - width).coerceAtLeast(0))
                scrollTo(offset, 0)
                bind(scrollX, width)
            }
        }
    }
}
