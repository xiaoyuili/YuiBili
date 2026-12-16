package com.yuilittle.bili

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class PcmSpectrumTest {
    private fun tone(bin: Int) = FloatArray(2048) { sin(2 * PI * it * bin / 2048).toFloat() }

    @Test fun tonesMoveFromBassToTrebleAndSilenceClearsAllBands() {
        val fft = SpectrumFft()
        for (rate in listOf(44100, 48000)) {
            var previous = -1
            for (bin in listOf(4, 42, 512)) {
                val levels = fft.analyze(tone(bin), rate)
                assertEquals(32, levels.size)
                assertTrue(levels.all { it in 0f..1f })
                val peak = levels.indices.maxByOrNull { levels[it] }!!
                assertTrue(peak > previous)
                assertTrue(levels[peak] > 0.99f)
                previous = peak
            }
            assertArrayEquals(FloatArray(32), fft.analyze(FloatArray(2048), rate), 0f)
        }
    }

    @Test fun simultaneousTonesHaveIndependentPeaks() {
        val fft = SpectrumFft()
        val low = tone(4)
        val high = tone(512)
        val levels = fft.analyze(FloatArray(2048) { (low[it] + high[it]) * 0.5f }, 48000)
        assertTrue(levels.take(6).any { it > 0.9f })
        assertTrue(levels.takeLast(6).any { it > 0.9f })
        assertTrue(levels.slice(10..20).all { it < 0.01f })
    }

    @Test fun splitStereoBuffersRemainIntactAndSessionsClearOnFlushAndDisable() {
        val spectrum = PcmSpectrum()
        val out = FloatArray(33) { -1f }
        spectrum.read(out)
        assertTrue(out.take(32).all { it == 0f })
        assertEquals(-1f, out.last(), 0f)
        val pcm = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in tone(42)) {
            pcm.putShort(0)
            pcm.putShort((sample * 32767).toInt().toShort())
        }
        val original = pcm.array().copyOf()
        spectrum.setEnabled(true)
        try {
            pcm.position(0)
            pcm.limit(4096)
            spectrum.offer(pcm, 48000, 2)
            assertEquals(0, pcm.position())
            assertEquals(4096, pcm.limit())
            pcm.limit(8192)
            pcm.position(4096)
            spectrum.offer(pcm, 48000, 2)
            assertEquals(4096, pcm.position())
            assertArrayEquals(original, pcm.array())
            val deadline = System.nanoTime() + 2_000_000_000L
            do {
                spectrum.read(out)
                if (out.any { it > 0.9f }) break
                Thread.sleep(2)
            } while (System.nanoTime() < deadline)
            assertTrue(out.any { it > 0.9f })
            spectrum.flush()
            spectrum.read(out)
            assertTrue(out.take(32).all { it == 0f })
            pcm.position(0)
            spectrum.offer(pcm, 48000, 2)
            spectrum.setEnabled(false)
            spectrum.setEnabled(true)
            spectrum.read(out)
            assertTrue(out.take(32).all { it == 0f })
        } finally {
            spectrum.setEnabled(false)
        }
    }
}
