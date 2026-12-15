package com.yuilittle.bili

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * 空间「投稿」排序图标：最新发布 / 最多播放 / 最多收藏。
 * 三个图标共用 24×24 视觉框与 1.7dp 描边，与项目其他线性图标风格一致。
 */
internal class SpaceSortIconView(
    context: Context,
    private var order: SpaceVideoOrder,
    private var tint: Int,
    private val strokeDp: Float = 1.7f
) : View(context) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = strokeDp * density
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val rect = RectF()

    fun update(nextOrder: SpaceVideoOrder, nextTint: Int) {
        if (order == nextOrder && tint == nextTint) return
        order = nextOrder
        tint = nextTint
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = density
        val cx = width / 2f
        val cy = height / 2f
        paint.color = tint
        fillPaint.color = tint
        when (order) {
            // 最新发布：日历 + 左上角新芽，表示「按发布时间」
            SpaceVideoOrder.PUBDATE -> {
                rect.set(cx - 7.5f * d, cy - 6.5f * d, cx + 7.5f * d, cy + 7.5f * d)
                canvas.drawRoundRect(rect, 2.6f * d, 2.6f * d, paint)
                // 顶部两个挂环
                canvas.drawLine(cx - 4.2f * d, cy - 9.4f * d, cx - 4.2f * d, cy - 6.0f * d, paint)
                canvas.drawLine(cx + 4.2f * d, cy - 9.4f * d, cx + 4.2f * d, cy - 6.0f * d, paint)
                // 日期分隔线
                canvas.drawLine(cx - 7.5f * d, cy - 2.4f * d, cx + 7.5f * d, cy - 2.4f * d, paint)
                // 日期点阵
                canvas.drawPoint(cx - 4.0f * d, cy + 1.6f * d, paint)
                canvas.drawPoint(cx, cy + 1.6f * d, paint)
                canvas.drawPoint(cx + 4.0f * d, cy + 1.6f * d, paint)
                canvas.drawPoint(cx - 4.0f * d, cy + 5.2f * d, paint)
                canvas.drawPoint(cx, cy + 5.2f * d, paint)
            }
            // 最多播放：圆角播放框 + 居中实心三角
            SpaceVideoOrder.CLICK -> {
                rect.set(cx - 8.0f * d, cy - 6.4f * d, cx + 8.0f * d, cy + 6.4f * d)
                canvas.drawRoundRect(rect, 3.4f * d, 3.4f * d, paint)
                path.rewind()
                path.moveTo(cx - 2.6f * d, cy - 3.6f * d)
                path.lineTo(cx + 3.6f * d, cy)
                path.lineTo(cx - 2.6f * d, cy + 3.6f * d)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            // 最多收藏：五角星（B 站收藏图标造型）
            SpaceVideoOrder.STOW -> {
                path.rewind()
                val outerR = 8.4f * d
                val innerR = 3.7f * d
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) outerR else innerR
                    // 从正上方开始顺时针绘制
                    val angle = Math.toRadians((-90 + i * 36).toDouble())
                    val x = cx + (r * kotlin.math.cos(angle)).toFloat()
                    val y = cy + (r * kotlin.math.sin(angle)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                canvas.drawPath(path, paint)
            }
        }
    }
}
