package com.reelmaker.app

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Structural verification of the exported MP4 (codec, size, frame count, duration, audio). */
object Verifier {

    fun verify(file: File, e: Expected): VerifyReport {
        val checks = mutableListOf<Check>()
        if (!file.exists() || file.length() == 0L) {
            return VerifyReport(listOf(Check("File written", false, "Output file is missing or empty", true)))
        }
        checks += Check("File written", true, "${file.length() / 1024} KB", true)

        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            var vIdx = -1
            var aIdx = -1
            var vf: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("video/") && vIdx < 0) { vIdx = i; vf = f }
                else if (m.startsWith("audio/") && aIdx < 0) aIdx = i
            }
            if (vIdx < 0 || vf == null) {
                checks += Check("Video track", false, "No video track found", true)
                return VerifyReport(checks)
            }

            val mime = vf.getString(MediaFormat.KEY_MIME) ?: ""
            checks += Check("Codec", mime.equals(e.mime, true), "$mime (wanted ${e.mime})", true)

            // Some encoders store frames sideways and add a rotation tag. Players (and Instagram)
            // apply that tag, so compare the size as displayed, not the raw stored size.
            val storedW = vf.getInteger(MediaFormat.KEY_WIDTH)
            val storedH = vf.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
            val swap = rotation == 90 || rotation == 270
            val w = if (swap) storedH else storedW
            val h = if (swap) storedW else storedH
            val rotNote = if (rotation != 0) ", stored ${storedW}x$storedH rotated $rotation°" else ""
            checks += Check(
                "Resolution",
                w == e.width && h == e.height,
                "${w}x$h as displayed$rotNote (wanted ${e.width}x${e.height})",
                true
            )
            val wantPortrait = e.height > e.width
            val isPortrait = h > w
            checks += Check(
                "Orientation",
                if (e.height == e.width) h == w else wantPortrait == isPortrait,
                if (h == w) "Square" else if (isPortrait) "Portrait" else "Landscape",
                true
            )

            var frames = 0
            ex.selectTrack(vIdx)
            while (ex.sampleTime >= 0) {
                frames++
                if (!ex.advance()) break
            }
            val durUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 0L
            val durTol = max(200_000L, 2_000_000L / e.fps)
            checks += Check(
                "Duration",
                abs(durUs - e.durationUs) <= durTol,
                "%.2f s (wanted %.2f s)".format(durUs / 1e6, e.durationUs / 1e6),
                false
            )

            val expFrames = (e.durationUs / 1e6 * e.fps).roundToInt()
            val frameTol = max(3, (expFrames * 0.03).roundToInt())
            checks += Check(
                "Frame count",
                abs(frames - expFrames) <= frameTol,
                "$frames frames (expected about $expFrames at ${e.fps} fps)",
                false
            )

            if (e.hasAudio) {
                checks += Check("Audio track", aIdx >= 0, if (aIdx >= 0) "Present" else "Missing", true)
            }

            if (durUs > 0) {
                val mbps = file.length() * 8.0 / (durUs / 1e6) / 1e6
                checks += Check("Average bitrate", true, "%.1f Mbps (video + audio)".format(mbps), false)
            }
        } catch (t: Throwable) {
            checks += Check("Readable MP4", false, t.message ?: "Could not read output", true)
        } finally {
            ex.release()
        }
        return VerifyReport(checks)
    }
}
