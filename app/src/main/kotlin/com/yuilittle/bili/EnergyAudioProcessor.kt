package com.yuilittle.bili

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
internal class EnergyAudioProcessor(private val spectrum: PcmSpectrum) : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun onFlush() = spectrum.flush()

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val out = replaceOutputBuffer(inputBuffer.remaining())
        // 频谱用绝对索引读取，不改变音频缓冲区的位置。
        if (spectrum.enabled) {
            val pcm = if (inputBuffer.order() == ByteOrder.LITTLE_ENDIAN) inputBuffer
                else inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            spectrum.offer(pcm, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        }
        out.put(inputBuffer)
        out.flip()
    }
}
