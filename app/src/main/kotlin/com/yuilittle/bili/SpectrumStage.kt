package com.yuilittle.bili

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

internal class SpectrumStage(context: Context, private val sample: (FloatArray) -> Unit) : View(context) {
    private val bands = FloatArray(32)
    private val envelope = FloatArray(32)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val wave = Path()
    private val reduced = MotionTokens.isReduced(context)
    private val sky = Color.rgb(90, 191, 239)
    private val iris = Color.rgb(157, 112, 247)
    private val rose = Ds.colors.accent
    private val colors = intArrayOf(rose, iris, sky, iris, rose)
    private val spectrum = SweepGradient(0f,0f,colors,null)
    private val halo = RadialGradient(0f,0f,150f,intArrayOf(iris,rose,Color.TRANSPARENT),null,Shader.TileMode.CLAMP)
    private val x = FloatArray(192) { cos(it*PI/96).toFloat() }
    private val y = FloatArray(192) { sin(it*PI/96).toFloat() }
    private val radius = FloatArray(192)
    private var last = 0L
    private var phase = 0f
    private var active = false
    private var pulse = 0f
    private var previousBass = 0f
    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        last = 0L
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = (now-last).coerceIn(1L,50L)*.001f
        last = now
        if (active && !reduced) sample(bands) else bands.fill(0f)
        var low = 0f; var mid = 0f; var high = 0f
        for (i in bands.indices) {
            val v = envelope[i]
            envelope[i] = v + (bands[i]-v)*min(1f,dt*if (bands[i]>v) 28f else 7f)
            when (i) {
                in 0..7 -> low = max(low,envelope[i])
                in 8..21 -> mid = max(mid,envelope[i])
                else -> high = max(high,envelope[i])
            }
        }
        if (low-previousBass > .09f && pulse < .5f) pulse = 1f
        previousBass = low
        pulse = max(0f,pulse-dt*1.65f)
        if (active && !reduced) phase = (phase+dt*(.17f+mid*.9f+high*.5f)) % (2f*PI.toFloat())
        canvas.save()
        canvas.translate(width/2f,height/2f)
        val scale = min(width,height)/330f
        canvas.scale(scale,scale)
        pen.style = Paint.Style.FILL; pen.shader = halo; pen.alpha = (38+50*low).toInt()
        canvas.drawCircle(0f,0f,150f,pen)
        pen.shader = spectrum; pen.style = Paint.Style.STROKE
        if (pulse>0f) {
            pen.alpha = (pulse*100).toInt(); pen.strokeWidth = 1.6f*pulse
            canvas.drawCircle(0f,0f,148f-70f*pulse,pen)
        }
        canvas.rotate(phase*57.29578f)
        for (i in x.indices) {
            val t = i*PI.toFloat()/96f
            val bin = min(i,192-i)/3f
            val j = bin.toInt().coerceAtMost(31)
            val power = envelope[j]+(envelope[min(j+1,31)]-envelope[j])*(bin-j)
            val r = 67f+low*16f+sin(3*t+phase*2)*(6+8*mid)+sin(5*t-phase*3)*4f
            radius[i] = r+power*23f
            pen.alpha = (90+160*power).toInt(); pen.strokeWidth = 1.65f
            val end = r+4f+power*43f
            canvas.drawLine(x[i]*r,y[i]*r,x[i]*end,y[i]*end,pen)
        }
        for (layer in 0..2) {
            wave.rewind()
            for (i in x.indices) {
                val r = radius[i]-layer*8f+sin(i*PI.toFloat()/24+layer*2+phase*4)*(3f+mid*7)
                if (i==0) wave.moveTo(x[i]*r,y[i]*r) else wave.lineTo(x[i]*r,y[i]*r)
            }
            wave.close(); pen.alpha = 230-layer*58; pen.strokeWidth = 2.1f-layer*.55f
            canvas.drawPath(wave,pen)
        }
        pen.style = Paint.Style.FILL; pen.shader = null
        canvas.rotate(-phase*114.59156f)
        for (i in x.indices) {
            val energy = envelope[i%32]
            val orbit = (i*.618034f+phase/PI.toFloat())%1f
            val r = 89f+orbit*59f+energy*15f
            pen.color = colors[i%4]; pen.alpha = ((.25f+high*.45f+energy*.3f)*sin(orbit*PI)*254).toInt().coerceIn(0,255)
            canvas.drawCircle(x[i]*r,y[i]*r,.7f+(i%5)*.22f+energy*1.6f,pen)
        }
        canvas.restore()
        if (active && !reduced) postInvalidateOnAnimation()
    }
}
