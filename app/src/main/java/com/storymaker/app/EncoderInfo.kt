package com.storymaker.app

import android.media.MediaCodecInfo
import android.media.MediaCodecList

data class EncoderCheck(val ok: Boolean, val message: String, val bitrateBps: Int)

object EncoderInfo {

    private fun find(mime: String): MediaCodecInfo? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
        return list.firstOrNull { !it.isSoftwareOnly } ?: list.firstOrNull()
    }

    fun isAvailable(mime: String): Boolean = find(mime) != null

    /** Highest bitrate (in Mbps) the device encoder accepts for this codec, or null if no encoder. */
    fun maxBitrateMbps(mime: String): Int? {
        val info = find(mime) ?: return null
        return info.getCapabilitiesForType(mime).videoCapabilities.bitrateRange.upper / 1_000_000
    }

    fun check(mime: String, label: String, w: Int, h: Int, fps: Int, requestedBps: Long): EncoderCheck {
        val info = find(mime)
            ?: return EncoderCheck(false, "This device has no $label encoder.", 0)
        val vc = info.getCapabilitiesForType(mime).videoCapabilities
        if (!vc.isSizeSupported(w, h)) {
            return EncoderCheck(
                false,
                "$label on this device does not support ${w}x$h. " +
                    "Try a smaller width (max ${vc.supportedWidths.upper} x ${vc.supportedHeights.upper}).",
                0
            )
        }
        val rates = vc.getSupportedFrameRatesFor(w, h)
        if (fps > rates.upper + 0.5) {
            return EncoderCheck(
                false,
                "$label supports at most ${rates.upper.toInt()} fps at ${w}x$h on this device.",
                0
            )
        }
        val range = vc.bitrateRange
        val bps = requestedBps.coerceIn(range.lower.toLong(), range.upper.toLong()).toInt()
        val note = if (bps.toLong() != requestedBps)
            "Bitrate adjusted to ${bps / 1_000_000} Mbps (encoder limit)." else ""
        return EncoderCheck(true, note, bps)
    }
}
