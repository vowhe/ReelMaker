package com.reelmaker.app

import android.net.Uri

enum class Format(val label: String, val w: Int, val h: Int) {
    REEL("9:16", 9, 16),
    PORTRAIT("4:5", 4, 5),
    SQUARE("1:1", 1, 1)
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

data class ImageItem(val uri: Uri, val name: String, val width: Int, val height: Int)

data class MusicItem(val uri: Uri, val name: String, val durationMs: Long)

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
    val hasAudio: Boolean
)

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data class Running(val percent: Int) : ExportStatus
    data object Verifying : ExportStatus
    data class Done(val report: VerifyReport, val uri: Uri, val summary: String) : ExportStatus
    data class Failed(val message: String) : ExportStatus
}
