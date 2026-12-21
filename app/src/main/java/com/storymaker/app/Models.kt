package com.storymaker.app

import android.net.Uri

enum class FitMode(val label: String) {
    FILL("Fill (crop)"),
    BLUR("Fit + blur"),
    ORIGINAL("Original")
}

enum class Motion(val label: String) {
    STATIC("Static"),
    ZOOM_IN("Zoom in"),
    ZOOM_OUT("Zoom out"),
    PAN_LEFT("Pan left"),
    PAN_RIGHT("Pan right")
}

enum class Codec(val label: String, val mime: String) {
    H264("H.264", "video/avc"),
    H265("H.265", "video/hevc")
}

/** One photo in the story. Offsets are fractions of the frame size, so preview == export. */
data class PhotoItem(
    val id: String,
    val path: String,
    val name: String,
    val width: Int,
    val height: Int,
    val durationSec: Float? = null,
    val fit: FitMode = FitMode.FILL,
    val zoom: Float = 1f,
    val offX: Float = 0f,
    val offY: Float = 0f
)

data class MusicItem(
    val path: String,
    val name: String,
    val durationMs: Long,
    val startMs: Long = 0L,
    val lengthMs: Long = 0L, // 0 = play to the end of the file
    val volume: Float = 1f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L
) {
    fun clipLengthMs(): Long {
        val avail = (durationMs - startMs).coerceAtLeast(0L)
        return if (lengthMs in 1..avail) lengthMs else avail
    }
}

data class StorySettings(
    val durationAll: Float = 3f,
    val matchMusic: Boolean = false,
    val motion: Motion = Motion.STATIC,
    val intensity: Float = 0.12f,
    val codec: Codec = Codec.H264,
    val customRes: Boolean = false,
    val widthText: String = "1080",
    val heightText: String = "1920",
    val fpsText: String = "30",
    val bitrateText: String = "50",
    val cbr: Boolean = false,
    val defaultFit: FitMode = FitMode.FILL,
    val preferHardware: Boolean = false
)

data class ProjectSummary(val id: String, val updatedAt: Long, val photoCount: Int, val coverPath: String?)

data class Check(val label: String, val ok: Boolean, val detail: String, val hard: Boolean)

data class VerifyReport(val checks: List<Check>) {
    val passed: Boolean get() = checks.none { it.hard && !it.ok }
}

data class Expected(
    val mime: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationUs: Long,
    val hasAudio: Boolean,
    /** true: frames stored upright at width x height. false: stored sideways + rotation tag. */
    val nativePortrait: Boolean = true
)

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data class Preparing(val done: Int, val total: Int) : ExportStatus
    data class Running(val percent: Int, val etaSec: Long?) : ExportStatus
    data object Verifying : ExportStatus
    data class Done(val report: VerifyReport, val uri: Uri, val summary: String) : ExportStatus
    data class Failed(val message: String) : ExportStatus
}

/** Zoom / pan maths shared by the exporter and the live preview, so both move identically. */
object MotionMath {
    /** Returns (zoom, shiftX) where shiftX is in -1..1 frame-half units; p is progress 0..1 through the photo. */
    fun zoomAndShift(motion: Motion, amount: Float, p: Float): Pair<Float, Float> = when (motion) {
        Motion.ZOOM_IN -> (1f + amount * p) to 0f
        Motion.ZOOM_OUT -> (1f + amount * (1f - p)) to 0f
        Motion.PAN_RIGHT -> (1f + amount) to (amount * (1f - 2f * p))
        Motion.PAN_LEFT -> (1f + amount) to (amount * (2f * p - 1f))
        Motion.STATIC -> 1f to 0f
    }
}
