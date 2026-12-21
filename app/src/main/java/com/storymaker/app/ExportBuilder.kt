@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.storymaker.app

import android.content.Context
import android.graphics.Matrix
import android.media.MediaCodecInfo
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderSelector
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import java.io.File
import kotlin.math.min

/**
 * Slow zoom / pan. Progress is measured from the first timestamp this instance sees,
 * so it is correct no matter how Transformer offsets timestamps inside a sequence.
 */
class KenBurns(
    private val motion: Motion,
    private val amount: Float,
    private val durationUs: Long
) : MatrixTransformation {

    private var baseUs = Long.MIN_VALUE

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        if (baseUs == Long.MIN_VALUE) baseUs = presentationTimeUs
        val p = ((presentationTimeUs - baseUs).toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
        val (zoom, tx) = MotionMath.zoomAndShift(motion, amount, p)
        val m = Matrix()
        m.setScale(zoom, zoom)
        m.postTranslate(tx, 0f)
        return m
    }
}

/** A frame already rendered at the exact output size, and how long it stays on screen. */
data class FrameSpec(val file: File, val durationUs: Long)

data class BuildParams(
    val width: Int,
    val height: Int,
    val fps: Int,
    val motion: Motion,
    val intensity: Float
)

object ExportBuilder {

    fun build(frames: List<FrameSpec>, music: MusicItem?, p: BuildParams): Composition {
        val items = frames.map { fr ->
            val effects = mutableListOf<Effect>()
            if (p.motion != Motion.STATIC) {
                effects += KenBurns(p.motion, p.intensity, fr.durationUs)
            }
            // Frames are already exactly width x height, so this does not resample anything.
            effects += Presentation.createForWidthAndHeight(
                p.width, p.height, Presentation.LAYOUT_SCALE_TO_FIT
            )
            EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(fr.file)))
                .setDurationUs(fr.durationUs)
                .setFrameRate(p.fps)
                .setEffects(Effects(emptyList(), effects))
                .build()
        }

        val sequences = mutableListOf(EditedMediaItemSequence.Builder(items).build())

        if (music != null) {
            val totalMs = frames.sumOf { it.durationUs } / 1000L
            val clipMs = min(music.clipLengthMs(), totalMs)
            if (clipMs > 0) {
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(File(music.path)))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(music.startMs)
                            .setEndPositionMs(music.startMs + clipMs)
                            .build()
                    )
                    .build()
                val needsGain = music.volume != 1f || music.fadeInMs > 0 || music.fadeOutMs > 0
                val processors: List<AudioProcessor> =
                    if (needsGain) listOf(
                        FadeGainProcessor(
                            music.volume,
                            music.fadeInMs * 1000L,
                            music.fadeOutMs * 1000L,
                            clipMs * 1000L
                        )
                    ) else emptyList()
                val audio = EditedMediaItem.Builder(mediaItem)
                    .setRemoveVideo(true)
                    .setEffects(Effects(processors, emptyList()))
                    .build()
                sequences += EditedMediaItemSequence.Builder(listOf(audio)).build()
            }
        }
        return Composition.Builder(sequences).build()
    }

    /**
     * Uses the encoder chosen by [EncoderInfo.plan] (one that really supports the requested size)
     * and stores portrait frames upright when the plan says so. Without this Media3 encodes portrait
     * video as sideways landscape frames plus a rotation tag, and its default encoder choice can
     * pick a hardware encoder that rejects 1080x1920.
     */
    fun createTransformer(
        ctx: Context,
        codec: Codec,
        plan: EncoderPlan,
        cbr: Boolean,
        listener: Transformer.Listener
    ): Transformer {
        val settings = VideoEncoderSettings.Builder()
            .setBitrate(plan.bitrateBps)
            .setBitrateMode(
                if (cbr) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            )
            .build()
        val factoryBuilder = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(settings)
            .setEnableFallback(false) // never silently change codec or settings
        val info = plan.info
        if (info != null) {
            factoryBuilder.setVideoEncoderSelector(EncoderSelector { ImmutableList.of(info) })
        }
        return Transformer.Builder(ctx)
            .setVideoMimeType(codec.mime)
            .setAudioMimeType("audio/mp4a-latm")
            .setEncoderFactory(factoryBuilder.build())
            .setPortraitEncodingEnabled(plan.nativePortrait)
            .addListener(listener)
            .build()
    }
}
