package com.storymaker.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.log10

/**
 * Measures how close a frame decoded from the finished MP4 is to the exact frame that was fed to
 * the encoder (the lossless PNG). This is a measurement, not a lossless guarantee.
 */
object Fidelity {

    data class Result(val psnrDb: Double, val shiftR: Double, val shiftG: Double, val shiftB: Double)

    fun measure(video: File, frame: File, timeUs: Long): Result? {
        val ref = BitmapFactory.decodeFile(frame.absolutePath) ?: return null
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.absolutePath)
            var got = r.getScaledFrameAtTime(
                timeUs, MediaMetadataRetriever.OPTION_CLOSEST, ref.width, ref.height
            ) ?: return null
            if (got.config == Bitmap.Config.HARDWARE) {
                got = got.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            if (got.width != ref.width || got.height != ref.height) {
                got = Bitmap.createScaledBitmap(got, ref.width, ref.height, true)
            }
            val w = ref.width
            val h = ref.height
            val n = w * h
            val a = IntArray(n)
            val b = IntArray(n)
            ref.getPixels(a, 0, w, 0, 0, w, h)
            got.getPixels(b, 0, w, 0, 0, w, h)
            var se = 0.0
            var sr = 0L
            var sg = 0L
            var sb = 0L
            for (i in 0 until n) {
                val p = a[i]
                val q = b[i]
                val dr = ((q shr 16) and 255) - ((p shr 16) and 255)
                val dg = ((q shr 8) and 255) - ((p shr 8) and 255)
                val db = (q and 255) - (p and 255)
                se += (dr * dr + dg * dg + db * db).toDouble()
                sr += dr
                sg += dg
                sb += db
            }
            val mse = se / (3.0 * n)
            val psnr = if (mse == 0.0) 99.0 else 10.0 * log10(255.0 * 255.0 / mse)
            return Result(psnr, sr.toDouble() / n, sg.toDouble() / n, sb.toDouble() / n)
        } catch (_: Throwable) {
            return null
        } finally {
            r.release()
        }
    }

    fun describe(index: Int, res: Result): Check {
        val verdict = when {
            res.psnrDb >= 45 -> "visually identical"
            res.psnrDb >= 38 -> "very close"
            res.psnrDb >= 32 -> "slight softening or banding possible"
            else -> "visible differences"
        }
        return Check(
            "Photo $index fidelity",
            res.psnrDb >= 32,
            "%.1f dB (%s). Average color shift R%+.1f G%+.1f B%+.1f of 255".format(
                res.psnrDb, verdict, res.shiftR, res.shiftG, res.shiftB
            ),
            false
        )
    }
}
