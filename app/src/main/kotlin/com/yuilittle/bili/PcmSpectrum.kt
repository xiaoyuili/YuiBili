package com.yuilittle.bili

import java.nio.ByteBuffer
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

private const val SIZE = 2048
private const val BANDS = 32

internal class PcmSpectrum {
    @Volatile private var session: Session? = null
    val enabled get() = session != null

    fun setEnabled(enabled: Boolean) {
        if (enabled == (session != null)) return
        val old = session
        session = if (enabled) Session().also { it.worker.start() } else null
        old?.worker?.interrupt()
    }

    fun offer(buffer: ByteBuffer, sampleRate: Int, channels: Int) {
        session?.offer(buffer, sampleRate, channels)
    }

    fun flush() {
        session?.flush()
    }

    fun read(out: FloatArray) {
        val count = minOf(out.size, BANDS)
        val current = session
        if (current == null) out.fill(0f, 0, count)
        else synchronized(current.levels) { current.levels.copyInto(out, endIndex = count) }
    }

    private class Session : Runnable {
        val worker = Thread(this, "PcmSpectrum")
        val levels = FloatArray(BANDS)
        private val samples = FloatArray(SIZE)
        private val frame = FloatArray(SIZE)
        private var used = 0
        private var rate = 0
        private var generation = 0
        private var frameRate = 0
        private var frameGeneration = 0
        @Volatile private var ready = false

        fun flush() {
            used = 0
            synchronized(levels) {
                generation++
                levels.fill(0f)
            }
        }

        fun offer(buffer: ByteBuffer, sampleRate: Int, channels: Int) {
            if (sampleRate <= 0 || channels <= 0 || channels > buffer.remaining() / 2) return
            if (rate != sampleRate) {
                if (rate != 0) flush()
                rate = sampleRate
            }
            var pos = buffer.position()
            val scale = 1f / (32768f * channels)
            while (pos <= buffer.limit() - channels * 2) {
                var sum = 0f
                repeat(channels) {
                    sum += buffer.getShort(pos).toInt()
                    pos += 2
                }
                samples[used++] = sum * scale
                if (used == SIZE) {
                    used = 0
                    // ready 为 true 时 frame 归 FFT 线程，渲染线程直接跳过这一窗。
                    if (!ready) {
                        samples.copyInto(frame)
                        frameRate = rate
                        frameGeneration = generation
                        ready = true
                        LockSupport.unpark(worker)
                    }
                }
            }
        }

        override fun run() {
            val fft = SpectrumFft()
            while (!worker.isInterrupted) {
                if (!ready) {
                    LockSupport.park()
                    continue
                }
                val result = fft.analyze(frame, frameRate)
                synchronized(levels) {
                    if (frameGeneration == generation) result.copyInto(levels)
                }
                ready = false
            }
        }
    }
}

internal class SpectrumFft {
    private val real = FloatArray(SIZE)
    private val imag = FloatArray(SIZE)
    private val window = FloatArray(SIZE) { (0.5 - 0.5 * cos(2 * PI * it / SIZE)).toFloat() }
    private val cosine = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }
    private val sine = FloatArray(SIZE / 2) { -sin(2 * PI * it / SIZE).toFloat() }
    private val reversed = IntArray(SIZE) { Integer.reverse(it) ushr Integer.numberOfLeadingZeros(SIZE - 1) }
    private val edges = IntArray(BANDS + 1)
    private val levels = FloatArray(BANDS)
    private var rate = 0

    fun analyze(samples: FloatArray, sampleRate: Int): FloatArray {
        if (rate != sampleRate) {
            rate = sampleRate
            val top = minOf(20000.0, rate / 2.0)
            // 低频段至少覆盖一个 FFT bin，高频段逐渐加宽。
            edges[0] = 1
            for (i in 1..BANDS) {
                val hz = 160 * ((1 + top / 160).pow(i.toDouble() / BANDS) - 1)
                edges[i] = maxOf(edges[i - 1] + 1, (hz * SIZE / rate).toInt() + 1)
            }
        }
        for (i in real.indices) real[reversed[i]] = samples[i] * window[i]
        imag.fill(0f)
        var half = 1
        while (half < SIZE) {
            val stride = SIZE / (half * 2)
            for (base in 0 until SIZE step (half * 2)) {
                for (j in 0 until half) {
                    val a = base + j
                    val b = a + half
                    val c = cosine[j * stride]
                    val s = sine[j * stride]
                    val x = real[b] * c - imag[b] * s
                    val y = real[b] * s + imag[b] * c
                    real[b] = real[a] - x
                    imag[b] = imag[a] - y
                    real[a] += x
                    imag[a] += y
                }
            }
            half *= 2
        }
        for (band in levels.indices) {
            var power = 0f
            for (k in edges[band] until edges[band + 1]) {
                power = maxOf(power, real[k] * real[k] + imag[k] * imag[k])
            }
            // Hann 窗下满幅正弦峰值为 N/4，显示 -72..0 dBFS。
            val normalized = power * 16f / (SIZE * SIZE)
            levels[band] = if (normalized <= 0f) 0f else
                (1f + 10f * log10(normalized) / 72f).coerceIn(0f, 1f)
        }
        return levels
    }
}
