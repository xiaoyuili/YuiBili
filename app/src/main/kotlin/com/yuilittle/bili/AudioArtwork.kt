package com.yuilittle.bili

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import kotlin.math.*

internal class AudioArtwork(context: Context, private val tape: Boolean) : android.widget.FrameLayout(context) {
    private val ink = Color.rgb(62, 47, 82)
    private val cream = Color.rgb(255, 249, 224)
    private val blush = Color.rgb(255, 153, 187)
    private val mint = Color.rgb(129, 231, 217)
    private val gold = Color.rgb(255, 205, 105)
    private val black = Color.rgb(18, 17, 26)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val oval = RectF()
    private val metal = LinearGradient(118f, -108f, 134f, -88f, intArrayOf(ink, Color.WHITE, Color.LTGRAY, Color.DKGRAY), null, Shader.TileMode.CLAMP)
    private val lacquer = SweepGradient(-12f, 0f, intArrayOf(black, ink, black, Color.rgb(89,95,118), black, black, Color.rgb(59,54,81), black, Color.rgb(91,82,103), black), floatArrayOf(0f,.08f,.16f,.22f,.29f,.48f,.6f,.66f,.72f,1f))
    private val shell = LinearGradient(-135f,-85f,140f,80f, intArrayOf(Color.rgb(255,209,229),blush,Color.rgb(188,162,248)),null,Shader.TileMode.CLAMP)
    private val labelClip = Path().apply { addCircle(0f,0f,52f,Path.Direction.CW) }
    val label = object : ImageView(context) {
        override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
            super.setImageDrawable(drawable)
            this@AudioArtwork.invalidate()
        }
    }
    init {
        setWillNotDraw(false)
        if (!tape) addView(label, LayoutParams(1, 1))
    }
    override fun dispatchDraw(canvas: Canvas) = Unit
    private val tapeFont = Ds.display(true)
    private var active = false
    private var last = 0L
    private var rotationDeg = 0f
    private var arm = 0f
    private var progress = 0f
    private val reduced = MotionTokens.isReduced(context)
    fun setProgress(fraction: Float) { progress = fraction.coerceIn(0f,1f); invalidate() }
    fun setSpinning(value: Boolean) {
        if (active == value) return
        active = value
        last = 0L
        invalidate()
    }
    private fun fill(color: Int, stroke: Float = 0f): Paint {
        p.shader = null
        p.color = color
        p.strokeWidth = stroke
        p.style = if (stroke == 0f) Paint.Style.FILL else Paint.Style.STROKE
        return p
    }
    private fun Canvas.box(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int, stroke: Float = 0f) =
        drawRoundRect(x,y,x+w,y+h,radius,radius,fill(color,stroke))
    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - last).coerceAtMost(50L) * .001f
        last = now
        val target = if (active) 1f else 0f
        arm = if (reduced) target else arm + (target-arm)*min(1f,dt*9f)
        if (active && !reduced) rotationDeg = (rotationDeg + dt * (if (tape) 80f else 19f)) % 360f
        val scale = min(width / 356f, height / if (tape) 240f else 326f)
        canvas.save()
        canvas.translate(width*.5f,height*.5f)
        canvas.scale(scale,scale)
        if (tape) drawTape(canvas) else drawDisc(canvas)
        canvas.restore()
        if (!reduced && (active || abs(arm-target) > .002f)) postInvalidateOnAnimation()
    }
    private fun drawDisc(c: Canvas) = with(c) {
        drawCircle(-12f,5f,146f,fill(Color.argb(38,14,8,31)))
        drawCircle(-12f,0f,146f,fill(black))
        drawCircle(-12f,0f,143f,fill(black).apply { shader = lacquer })
        for (i in 0..49) {
            val r = 61f + i * 1.6f
            drawCircle(-12f,0f,r,fill(if (i%11==0) black else Color.argb(80,0,0,0),if (i%11==0) 1.5f else .65f))
            if (i%3==0) drawCircle(-12f,0f,r+.65f,fill(Color.argb(35,230,239,255),.45f))
        }
        drawCircle(-12f,0f,144f,fill(Color.argb(100,190,198,221),.8f))
        drawCircle(-12f,0f,59f,fill(black))
        drawCircle(-12f,0f,56f,fill(cream))
        save(); translate(-12f,0f); rotate(rotationDeg)
        drawCircle(0f,0f,54f,fill(Ds.colors.accent))
        val art = label.drawable
        if (art != null) {
            save(); clipPath(labelClip)
            val w = art.intrinsicWidth.coerceAtLeast(1)
            val h = art.intrinsicHeight.coerceAtLeast(1)
            val factor = 104f / min(w,h)
            scale(factor,factor); translate(-w*.5f,-h*.5f)
            art.setBounds(0,0,w,h); art.draw(this); restore()
        }
        drawCircle(0f,0f,47f,fill(Color.argb(120,255,255,255),.65f))
        drawCircle(0f,0f,6f,fill(black)); drawCircle(0f,0f,3.5f,fill(cream)); restore()
        drawCircle(131f,-108f,20f,fill(black)); drawCircle(131f,-108f,17f,fill(cream).apply { shader = metal })
        save(); rotate(14f * arm,131f,-108f)
        path.rewind(); path.moveTo(131f,-125f); path.lineTo(131f,5f); path.quadTo(131f,15f,123f,22f); path.lineTo(107f,38f)
        drawPath(path,fill(black,8f)); drawPath(path,fill(Color.LTGRAY,5f)); drawPath(path,fill(Color.WHITE,1.25f))
        drawCircle(131f,-108f,9f,fill(black)); drawCircle(131f,-108f,5f,fill(Color.LTGRAY))
        rotate(40f,107f,38f); box(99f,26f,16f,26f,3f,black); box(101f,43f,12f,7f,1f,blush); restore()
    }
    private fun Canvas.star(x:Float,y:Float,r:Float,color:Int) {
        path.rewind(); path.moveTo(x,y-r); path.quadTo(x+r*.1f,y-r*.12f,x+r,y)
        path.quadTo(x+r*.1f,y+r*.12f,x,y+r); path.quadTo(x-r*.1f,y+r*.12f,x-r,y)
        path.quadTo(x-r*.1f,y-r*.12f,x,y-r); drawPath(path,fill(color))
    }
    private fun drawTape(c: Canvas) = with(c) {
        translate(0f,10f)
        box(-148f,-80f,296f,182f,21f,ink)
        box(-148f,-86f,296f,182f,21f,cream)
        drawRoundRect(-148f,-86f,148f,92f,21f,21f,fill(blush).apply { shader = shell })
        box(-148f,-86f,296f,182f,21f,ink,3f)
        for (side in -1..1 step 2) {
            save(); scale(side.toFloat(),1f)
            path.rewind(); path.moveTo(48f,-79f); path.lineTo(91f,-116f); path.quadTo(98f,-122f,100f,-111f); path.lineTo(109f,-79f)
            drawPath(path,fill(cream)); drawPath(path,fill(ink,3f))
            path.rewind(); path.moveTo(65f,-84f); path.lineTo(92f,-106f); path.lineTo(98f,-84f); drawPath(path,fill(blush)); restore()
        }
        box(-128f,-70f,256f,122f,15f,cream); box(-128f,-70f,256f,122f,15f,ink,2f)
        box(-127f,-36f,254f,10f,0f,mint); box(-127f,-24f,254f,6f,0f,gold)
        box(-127f,-16f,254f,9f,0f,blush)
        p.typeface = tapeFont; p.textSize = 13f; p.textAlign = Paint.Align.CENTER
        drawText("Y U I    /    MIXTAPE",0f,-47f,fill(ink))
        star(-96f,-52f,10f,blush); star(96f,-52f,10f,mint)
        box(-109f,-31f,218f,69f,34f,ink)
        for (side in -1..1 step 2) {
            val x = side*74f
            save(); translate(x,3f); rotate(rotationDeg)
            drawCircle(0f,0f,22f+9f*sqrt(if (side<0) 1f-progress else progress),fill(if (side<0) mint else blush))
            drawCircle(0f,0f,19f,fill(cream)); drawCircle(0f,0f,9f,fill(ink))
            repeat(6) { box(-2.4f,-17f,4.8f,6f,2f,ink); rotate(60f) }; restore()
            drawCircle(side*18f,1f,3.8f,fill(cream)); drawCircle(side*17f,0f,1.2f,fill(ink))
            drawOval(side*26f-5f,7f,side*26f+5f,12f,fill(blush))
            oval.set(if (side<0) -9f else 0f,3f,if (side<0) 0f else 9f,12f)
            drawArc(oval,0f,180f,false,fill(cream,1.8f))
            for (y in -1..1 step 2) {
                drawCircle(side*136f,y*74f+5f,4f,fill(ink)); drawCircle(side*136f,y*74f+5f,2f,fill(cream))
            }
            star(side*114f,69f,10f,cream)
        }
        path.rewind(); path.moveTo(-94f,95f); path.lineTo(-82f,64f); path.lineTo(82f,64f); path.lineTo(94f,95f); path.close()
        drawPath(path,fill(cream)); drawPath(path,fill(ink,2f))
        for (i in -2..2) drawCircle(i*34f,80f,if (i%2==0) 5f else 3f,fill(ink))
    }
}
