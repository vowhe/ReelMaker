@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.storymaker.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Applies a volume level plus fade-in / fade-out to 16-bit PCM audio.
 * Time is counted in frames since the last flush, i.e. from the start of the trimmed clip.
 */
class FadeGainProcessor(
    private val volume: Float,
    private val fadeInUs: Long,
    private val fadeOutUs: Long,
    private val totalUs: Long
) : BaseAudioProcessor() {

    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only 16-bit PCM is handled; anything else is passed through untouched.
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun onFlush() {
        frames = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val channels = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate.toDouble()
        val frameBytes = 2 * channels
        val frameCount = remaining / frameBytes
        val out = replaceOutputBuffer(frameCount * frameBytes)
        for (f in 0 until frameCount) {
            val g = gain((frames + f) * 1_000_000.0 / rate)
            for (k in 0 until channels) {
                val lo = inputBuffer.get().toInt() and 0xFF
                val hi = inputBuffer.get().toInt()
                val sample = (hi shl 8) or lo
                val v = (sample * g).toInt().coerceIn(-32768, 32767)
                out.put((v and 0xFF).toByte())
                out.put(((v shr 8) and 0xFF).toByte())
            }
        }
        frames += frameCount
        out.flip()
    }

    private fun gain(tUs: Double): Double = FadeMath.gain(tUs, volume, fadeInUs, fadeOutUs, totalUs)
}

/** Volume + fade curve shared by the exporter and the live preview. Times are in the same unit. */
object FadeMath {
    fun gain(t: Double, volume: Float, fadeIn: Long, fadeOut: Long, total: Long): Double {
        var g = volume.toDouble()
        if (fadeIn > 0 && t < fadeIn) g *= t / fadeIn
        if (fadeOut > 0 && total > 0) {
            val left = total - t
            if (left < fadeOut) g *= left.coerceAtLeast(0.0) / fadeOut
        }
        return g
    }
}
