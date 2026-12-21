package com.storymaker.app

import android.media.MediaCodecInfo
import android.media.MediaCodecList

/**
 * Which encoder will be used, and how. Many phones' hardware encoders accept 2560x1440 landscape
 * but reject 1080x1920 portrait (height is capped at 1440). So we look for an encoder that really
 * supports the requested portrait size, and only fall back to "sideways frames + rotation tag"
 * when none does.
 */
data class EncoderPlan(
    val ok: Boolean,
    val message: String,
    val bitrateBps: Int,
    val nativePortrait: Boolean,
    val info: MediaCodecInfo?,
    val encoderLabel: String
)

object EncoderInfo {

    private fun encoders(mime: String): List<MediaCodecInfo> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { info -> info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
            .sortedBy { it.isSoftwareOnly } // hardware first

    fun isAvailable(mime: String): Boolean = encoders(mime).isNotEmpty()

    /** Highest bitrate (in Mbps) the best encoder accepts for this codec, or null if no encoder. */
    fun maxBitrateMbps(mime: String): Int? {
        val info = encoders(mime).firstOrNull() ?: return null
        return info.getCapabilitiesForType(mime).videoCapabilities.bitrateRange.upper / 1_000_000
    }

    private fun supports(info: MediaCodecInfo, mime: String, w: Int, h: Int, fps: Int): Boolean {
        val vc = info.getCapabilitiesForType(mime).videoCapabilities
        if (!vc.isSizeSupported(w, h)) return false
        return try {
            fps <= vc.getSupportedFrameRatesFor(w, h).upper + 0.5
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    private fun describe(info: MediaCodecInfo) = info.name + if (info.isSoftwareOnly) " (software)" else " (hardware)"

    fun plan(
        mime: String,
        label: String,
        w: Int,
        h: Int,
        fps: Int,
        requestedBps: Long,
        preferHardware: Boolean
    ): EncoderPlan {
        val all = encoders(mime)
        if (all.isEmpty()) return EncoderPlan(false, "This device has no $label encoder.", 0, true, null, "")
        val hw = all.filter { !it.isSoftwareOnly }
        val sw = all.filter { it.isSoftwareOnly }
        val wantPortrait = h > w

        // (encoders to try, frames stored upright?)
        val attempts: List<Pair<List<MediaCodecInfo>, Boolean>> =
            if (preferHardware) listOf(hw to true, hw to false, sw to true)
            else listOf(hw to true, sw to true, hw to false)

        for ((list, native) in attempts) {
            if (!native && !wantPortrait) continue // rotation fallback only makes sense for portrait
            val ew = if (native) w else h
            val eh = if (native) h else w
            val info = list.firstOrNull { supports(it, mime, ew, eh, fps) } ?: continue
            val range = info.getCapabilitiesForType(mime).videoCapabilities.bitrateRange
            val bps = requestedBps.coerceIn(range.lower.toLong(), range.upper.toLong()).toInt()
            val notes = mutableListOf<String>()
            if (info.isSoftwareOnly) notes += "The phone's hardware encoder can't encode ${w}x$h frames, so the software encoder is used (slower)."
            if (!native) notes += "The hardware encoder can't encode ${w}x$h directly, so frames are stored sideways with a rotation tag (plays and uploads as portrait)."
            if (bps.toLong() != requestedBps) notes += "Bitrate adjusted to ${bps / 1_000_000} Mbps (limit of this encoder)."
            return EncoderPlan(true, notes.joinToString("\n"), bps, native, info, describe(info))
        }

        val vc = all.first().getCapabilitiesForType(mime).videoCapabilities
        return EncoderPlan(
            false,
            "$label on this device can't encode ${w}x$h at $fps fps " +
                "(largest it reports: ${vc.supportedWidths.upper} x ${vc.supportedHeights.upper}). Try a smaller size or H.264.",
            0, true, null, ""
        )
    }
}
