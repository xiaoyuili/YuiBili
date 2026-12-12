package com.yuilittle.bili

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** 保存到相册：相框 + 山峦，语义为「存成图片」。 */
internal class SaveImageIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.85f * density
        color = 0xF2FFFFFF.toInt()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xF2FFFFFF.toInt()
    }
    private val frame = RectF()
    private val mountain = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val d = density
        frame.set(cx - 7.6f * d, cy - 5.6f * d, cx + 7.6f * d, cy + 5.6f * d)
        canvas.drawRoundRect(frame, 2.2f * d, 2.2f * d, paint)
        mountain.rewind()
        mountain.moveTo(cx - 5.6f * d, cy + 3.4f * d)
        mountain.lineTo(cx - 1.4f * d, cy - 1.8f * d)
        mountain.lineTo(cx + 1.6f * d, cy + 1.4f * d)
        mountain.lineTo(cx + 3.2f * d, cy - 0.4f * d)
        mountain.lineTo(cx + 5.6f * d, cy + 3.4f * d)
        canvas.drawPath(mountain, paint)
        canvas.drawCircle(cx + 3.6f * d, cy - 2.8f * d, 1.3f * d, fillPaint)
    }
}

/** 删除：垃圾桶（桶身 + 桶盖 + 两条竖纹）。 */
internal class TrashIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.85f * density
        color = 0xF2FFFFFF.toInt()
    }
    private val body = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val d = density
        canvas.drawLine(cx - 7.2f * d, cy - 4.6f * d, cx + 7.2f * d, cy - 4.6f * d, paint)
        canvas.drawLine(cx - 2.4f * d, cy - 4.6f * d, cx - 2.0f * d, cy - 6.6f * d, paint)
        canvas.drawLine(cx - 2.0f * d, cy - 6.6f * d, cx + 2.0f * d, cy - 6.6f * d, paint)
        canvas.drawLine(cx + 2.0f * d, cy - 6.6f * d, cx + 2.4f * d, cy - 4.6f * d, paint)
        body.set(cx - 5.4f * d, cy - 3.4f * d, cx + 5.4f * d, cy + 6.8f * d)
        canvas.drawRoundRect(body, 1.8f * d, 1.8f * d, paint)
        canvas.drawLine(cx - 2.0f * d, cy - 1.2f * d, cx - 2.0f * d, cy + 4.6f * d, paint)
        canvas.drawLine(cx + 2.0f * d, cy - 1.2f * d, cx + 2.0f * d, cy + 4.6f * d, paint)
    }
}

/**
 * 截图卡片下方的「保留弹幕」勾选行：方框 + 勾，语义等同常见协议勾选，不用开关。
 * 整行可点，点击切换勾选并立即回调。
 */
internal class ScreenshotDanmakuToggle(
    context: Context,
    checked: Boolean,
    private val onChanged: (Boolean) -> Unit
) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.9f * density
    }
    private val box = RectF()
    private val check = Path()

    private var isChecked = checked
        set(value) {
            if (field == value) return
            field = value
            boxView.invalidate()
        }

    private val labelView = TextView(context).apply {
        text = "保留弹幕"
        textSize = 13f
        typeface = Ds.body(bold = false)
        includeFontPadding = false
        setTextColor(Color.WHITE)
    }

    private val boxView = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val c = Ds.colors
            val d = density
            val size = 17f * d
            val left = (width - size) / 2f
            val top = (height - size) / 2f
            box.set(left, top, left + size, top + size)
            val r = 4f * d
            if (isChecked) {
                fillPaint.color = c.accent
                canvas.drawRoundRect(box, r, r, fillPaint)
                check.rewind()
                check.moveTo(left + size * 0.24f, top + size * 0.52f)
                check.lineTo(left + size * 0.43f, top + size * 0.71f)
                check.lineTo(left + size * 0.76f, top + size * 0.30f)
                checkPaint.color = c.onAccent
                canvas.drawPath(check, checkPaint)
            } else {
                boxPaint.color = Color.WHITE
                canvas.drawRoundRect(box, r, r, boxPaint)
            }
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        contentDescription = "保留弹幕"
        setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
        addView(boxView, LayoutParams((20 * density).toInt(), (20 * density).toInt()))
        addView(labelView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            leftMargin = (7 * density).toInt()
        })
        setOnClickListener {
            isChecked = !isChecked
            onChanged(isChecked)
        }
    }
}
