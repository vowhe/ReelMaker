@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.reelmaker.app

import android.graphics.Matrix
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects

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
        var zoom = 1f
        var tx = 0f
        when (motion) {
            Motion.ZOOM_IN -> zoom = 1f + amount * p
            Motion.ZOOM_OUT -> zoom = 1f + amount * (1f - p)
            Motion.PAN_RIGHT -> {
                zoom = 1f + amount
                tx = (zoom - 1f) * (1f - 2f * p)
            }
            Motion.PAN_LEFT -> {
                zoom = 1f + amount
                tx = (zoom - 1f) * (2f * p - 1f)
            }
            Motion.STATIC -> Unit
        }
        val m = Matrix()
        m.setScale(zoom, zoom)
        m.postTranslate(tx, 0f)
        return m
    }
}

data class BuildParams(
    val width: Int,
    val height: Int,
    val fps: Int,
    val perImageUs: Long,
    val fill: Boolean,
    val motion: Motion,
    val intensity: Float
)

object ExportBuilder {

    fun build(images: List<ImageItem>, music: Uri?, p: BuildParams): Composition {
        val layout = if (p.fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        else Presentation.LAYOUT_SCALE_TO_FIT

        val items = images.map { img ->
            val effects = mutableListOf<Effect>()
            if (p.motion != Motion.STATIC) {
                effects += KenBurns(p.motion, p.intensity, p.perImageUs)
            }
            effects += Presentation.createForWidthAndHeight(p.width, p.height, layout)
            EditedMediaItem.Builder(MediaItem.fromUri(img.uri))
                .setDurationUs(p.perImageUs)
                .setFrameRate(p.fps)
                .setEffects(Effects(emptyList(), effects))
                .build()
        }

        val sequences = mutableListOf(EditedMediaItemSequence(items))
        if (music != null) {
            val audio = EditedMediaItem.Builder(MediaItem.fromUri(music))
                .setRemoveVideo(true)
                .build()
            // Looping: shorter music repeats, longer music is cut at the end of the video.
            sequences += EditedMediaItemSequence(listOf(audio), true)
        }
        return Composition.Builder(sequences).build()
    }
}
