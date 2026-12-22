package com.storymaker.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Draws one story frame. The live preview and the exported video both call [render],
 * with the same fractional parameters, so what you see is what gets encoded.
 */
object FrameRenderer {

    /** EXIF-aware decode to sRGB 8-bit. Large photos are sampled down so the long side is <= maxSide. */
    fun decode(file: File, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val big = max(info.size.width, info.size.height)
            var sample = 1
            while (big / sample > maxSide) sample *= 2
            if (sample > 1) decoder.setTargetSampleSize(sample)
        }
    }

    fun render(src: Bitmap, w: Int, h: Int, fit: FitMode, zoom: Float, offX: Float, offY: Float): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        if (fit == FitMode.BLUR) drawBlurBackground(canvas, src, w, h, paint)

        val sw = src.width.toFloat()
        val sh = src.height.toFloat()
        val base = if (fit == FitMode.FILL) max(w / sw, h / sh) else min(w / sw, h / sh)
        val scale = base * zoom.coerceIn(0.5f, 6f)
        val dw = sw * scale
        val dh = sh * scale
        val cx = clampCenter(w / 2f + offX * w, dw, w.toFloat())
        val cy = clampCenter(h / 2f + offY * h, dh, h.toFloat())

        val bmp = reduceFor(src, dw, dh)
        canvas.drawBitmap(bmp, null, RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f), paint)
        if (bmp !== src) bmp.recycle()
        return out
    }

    /** Fraction (0..1) of the photo's area that ends up inside the frame (before manual panning). */
    fun visibleFraction(sw: Int, sh: Int, w: Int, h: Int, fit: FitMode, zoom: Float): Float {
        val fw = sw.toFloat()
        val fh = sh.toFloat()
        val base = if (fit == FitMode.FILL) max(w / fw, h / fh) else min(w / fw, h / fh)
        val scale = base * zoom.coerceIn(0.5f, 6f)
        val vw = min(fw, w / scale)
        val vh = min(fh, h / scale)
        return (vw / fw) * (vh / fh)
    }

    /** Keep the photo covering the frame when it is larger than the frame, inside it when smaller. */
    private fun clampCenter(c: Float, d: Float, len: Float): Float =
        if (d >= len) c.coerceIn(len - d / 2f, d / 2f) else c.coerceIn(d / 2f, len - d / 2f)

    /** Halve repeatedly (2x2 averaging) so large downscales do not alias. */
    private fun reduceFor(src: Bitmap, dw: Float, dh: Float): Bitmap {
        var cur = src
        while (cur.width > 2 && cur.height > 2 && cur.width / 2f >= dw && cur.height / 2f >= dh) {
            val next = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
            if (cur !== src) cur.recycle()
            cur = next
        }
        return cur
    }

    private fun drawBlurBackground(c: Canvas, src: Bitmap, w: Int, h: Int, paint: Paint) {
        val sw = max(16, w / 20)
        val sh = max(16, h / 20)
        val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val sc = Canvas(small)
        val s = max(sw / src.width.toFloat(), sh / src.height.toFloat())
        val dw = src.width * s
        val dh = src.height * s
        val reduced = reduceFor(src, dw, dh)
        sc.drawBitmap(
            reduced, null,
            RectF((sw - dw) / 2f, (sh - dh) / 2f, (sw + dw) / 2f, (sh + dh) / 2f), paint
        )
        if (reduced !== src) reduced.recycle()
        repeat(3) { boxBlur(small, 3) }
        c.drawBitmap(small, null, Rect(0, 0, w, h), paint)
        c.drawColor(0x66000000) // dim the background a little so the photo stands out
        small.recycle()
    }

    private fun boxBlur(bm: Bitmap, r: Int) {
        val w = bm.width
        val h = bm.height
        val a = IntArray(w * h)
        val b = IntArray(w * h)
        bm.getPixels(a, 0, w, 0, 0, w, h)
        blurAxis(a, b, w, h, r, true)
        blurAxis(b, a, w, h, r, false)
        bm.setPixels(a, 0, w, 0, 0, w, h)
    }

    private fun blurAxis(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sa = 0; var sr = 0; var sg = 0; var sb = 0; var n = 0
                for (k in -r..r) {
                    val xx = if (horizontal) (x + k).coerceIn(0, w - 1) else x
                    val yy = if (horizontal) y else (y + k).coerceIn(0, h - 1)
                    val p = src[yy * w + xx]
                    sa += p ushr 24
                    sr += (p shr 16) and 255
                    sg += (p shr 8) and 255
                    sb += p and 255
                    n++
                }
                dst[y * w + x] = ((sa / n) shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
            }
        }
    }
}
