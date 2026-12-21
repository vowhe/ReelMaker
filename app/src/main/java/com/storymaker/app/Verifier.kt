package com.storymaker.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Verifies the exported MP4 itself, not the export settings: stored frame size, rotation tag,
 * codec, frame count, duration and audio track.
 */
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

            // Real stored pixel size of the video stream and its rotation tag.
            val storedW = vf.getInteger(MediaFormat.KEY_WIDTH)
            val storedH = vf.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
            val sideways = !e.nativePortrait && e.height > e.width
            val wantStoredW = if (sideways) e.height else e.width
            val wantStoredH = if (sideways) e.width else e.height
            checks += Check(
                "Stored size",
                storedW == wantStoredW && storedH == wantStoredH,
                "${storedW}x$storedH (wanted ${wantStoredW}x$wantStoredH)",
                true
            )
            val rotationOk = if (sideways) (rotation == 90 || rotation == 270) else rotation == 0
            checks += Check(
                "Rotation tag",
                rotationOk,
                if (rotation == 0) "None: frames are stored upright" else "Rotation tag $rotation°",
                true
            )
            val swap = rotation == 90 || rotation == 270
            val shownW = if (swap) storedH else storedW
            val shownH = if (swap) storedW else storedH
            val wantPortrait = e.height > e.width
            checks += Check(
                "Orientation",
                if (e.height == e.width) shownW == shownH else (shownH > shownW) == wantPortrait,
                "Plays as ${shownW}x$shownH " + (if (shownH > shownW) "(portrait)" else if (shownH == shownW) "(square)" else "(landscape)"),
                true
            )

            // Second opinion from the platform's metadata reader (what a player would report).
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.absolutePath)
                val mw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val mh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val mr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val dispW = if (mr == 90 || mr == 270) mh else mw
                val dispH = if (mr == 90 || mr == 270) mw else mh
                checks += Check(
                    "Player-reported size",
                    dispW == e.width && dispH == e.height,
                    "${dispW}x$dispH (wanted ${e.width}x${e.height})",
                    true
                )
            } finally {
                r.release()
            }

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
