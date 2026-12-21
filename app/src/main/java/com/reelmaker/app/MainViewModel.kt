@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.reelmaker.app

import android.app.Application
import android.content.ContentValues
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()

    var images by mutableStateOf<List<ImageItem>>(emptyList())
        private set
    var music by mutableStateOf<MusicItem?>(null)
        private set

    var format by mutableStateOf(Format.REEL)
    var fill by mutableStateOf(true)
    var secondsPerImage by mutableFloatStateOf(3f)
    var matchMusic by mutableStateOf(false)
    var motion by mutableStateOf(Motion.STATIC)
    var intensity by mutableFloatStateOf(0.12f)

    var codec by mutableStateOf(Codec.H264)
    var widthText by mutableStateOf("1080")
    var fpsText by mutableStateOf("30")
    var bitrateText by mutableStateOf("50")
    var cbr by mutableStateOf(false)

    var status by mutableStateOf<ExportStatus>(ExportStatus.Idle)
        private set

    private var transformer: Transformer? = null
    private var progressJob: Job? = null

    /** Output size, both sides even (required by video encoders). */
    fun outputSize(): Pair<Int, Int>? {
        val w = widthText.toIntOrNull() ?: return null
        if (w < 64 || w > 8192) return null
        val we = w and 1.inv()
        val h = Math.round(we.toDouble() * format.h / format.w).toInt() and 1.inv()
        return we to h
    }

    // ---------- Images ----------

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) { uris.map { readImageItem(it) } }
            images = images + added
        }
    }

    private fun readImageItem(uri: Uri): ImageItem {
        var name = "image"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        // Header-only decode: reads dimensions, never touches or rewrites the file.
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        return ImageItem(uri, name, o.outWidth, o.outHeight)
    }

    fun moveImage(index: Int, delta: Int) {
        val to = index + delta
        if (index !in images.indices || to !in images.indices) return
        val list = images.toMutableList()
        list.add(to, list.removeAt(index))
        images = list
    }

    fun removeImage(index: Int) {
        if (index in images.indices) images = images.toMutableList().also { it.removeAt(index) }
    }

    fun clearImages() { images = emptyList() }

    // ---------- Music ----------

    fun setMusic(uri: Uri) {
        viewModelScope.launch {
            music = withContext(Dispatchers.IO) {
                var name = "Audio"
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0) ?: name
                }
                var dur = 0L
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, uri)
                    dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } catch (_: Throwable) {
                } finally {
                    r.release()
                }
                MusicItem(uri, name, dur)
            }
        }
    }

    fun clearMusic() {
        music = null
        matchMusic = false
    }

    // ---------- Export ----------

    fun resetStatus() { if (status !is ExportStatus.Running && status !is ExportStatus.Verifying) status = ExportStatus.Idle }

    fun export() {
        if (status is ExportStatus.Running || status is ExportStatus.Verifying) return
        if (images.isEmpty()) { status = ExportStatus.Failed("Add at least one photo first."); return }
        val (w, h) = outputSize() ?: run {
            status = ExportStatus.Failed("Enter a valid width (64–8192 px)."); return
        }
        val fps = fpsText.toIntOrNull()?.takeIf { it in 1..120 } ?: run {
            status = ExportStatus.Failed("Enter a valid FPS (1–120)."); return
        }
        val mbps = bitrateText.toIntOrNull()?.takeIf { it > 0 } ?: run {
            status = ExportStatus.Failed("Enter a valid bitrate in Mbps."); return
        }
        val check = EncoderInfo.check(codec.mime, codec.label, w, h, fps, mbps * 1_000_000L)
        if (!check.ok) { status = ExportStatus.Failed(check.message); return }

        val m = music
        val perUs = if (matchMusic && m != null && m.durationMs > 0)
            (m.durationMs * 1000L / images.size).coerceAtLeast(500_000L)
        else (secondsPerImage * 1_000_000f).toLong().coerceAtLeast(100_000L)
        val totalUs = perUs * images.size

        val composition: Composition = ExportBuilder.build(
            images, m?.uri,
            BuildParams(w, h, fps, perUs, fill, motion, intensity)
        )

        val settings = VideoEncoderSettings.Builder()
            .setBitrate(check.bitrateBps)
            .setBitrateMode(
                if (cbr) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            )
            .build()
        val encoderFactory = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(settings)
            .setEnableFallback(false) // never silently change codec/settings
            .build()

        val outFile = File(ctx.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        val expected = Expected(codec.mime, w, h, fps, totalUs, m != null)
        val summary = "${codec.label} · ${w}x$h · $fps fps · ${check.bitrateBps / 1_000_000} Mbps" +
            if (check.message.isNotEmpty()) "\n${check.message}" else ""

        status = ExportStatus.Running(0)
        val tb = Transformer.Builder(ctx)
            .setVideoMimeType(codec.mime)
            .setAudioMimeType("audio/mp4a-latm")
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finish(outFile, expected, summary)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    outFile.delete()
                    status = ExportStatus.Failed(
                        "Export failed: ${exportException.message ?: exportException.errorCodeName}"
                    )
                }
            })
        enablePortraitEncoding(tb)
        val t = tb.build()
        transformer = t
        t.start(composition, outFile.absolutePath)

        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            val holder = ProgressHolder()
            while (isActive && status is ExportStatus.Running) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    status = ExportStatus.Running(holder.progress)
                }
                delay(300)
            }
        }
    }

    /**
     * By default Media3 encodes portrait video as landscape frames plus a rotation tag.
     * Ask it to encode real 1080x1920 portrait frames instead. Looked up by name so the
     * build works whichever name this Media3 version uses for the option.
     */
    private fun enablePortraitEncoding(b: Transformer.Builder) {
        for (name in listOf("setPortraitEncodingEnabled", "experimentalSetEnablePortraitEncoding")) {
            try {
                b.javaClass.getMethod(name, java.lang.Boolean.TYPE).invoke(b, true)
                return
            } catch (_: Throwable) {
            }
        }
    }

    fun cancel() {
        transformer?.cancel()
        status = ExportStatus.Idle
    }

    private fun finish(file: File, expected: Expected, summary: String) {
        viewModelScope.launch {
            status = ExportStatus.Verifying
            try {
                val report = withContext(Dispatchers.IO) { Verifier.verify(file, expected) }
                if (!report.passed) {
                    file.delete()
                    val bad = report.checks.filter { it.hard && !it.ok }
                        .joinToString("\n") { "• ${it.label}: ${it.detail}" }
                    status = ExportStatus.Failed("The exported file did not pass verification and was discarded:\n$bad")
                    return@launch
                }
                val uri = withContext(Dispatchers.IO) { saveToGallery(file) }
                file.delete()
                status = ExportStatus.Done(report, uri, summary)
            } catch (t: Throwable) {
                status = ExportStatus.Failed("Could not save the video: ${t.message}")
            }
        }
    }

    /** Byte-for-byte copy of the verified MP4 into Movies/StoryMaker. */
    private fun saveToGallery(file: File): Uri {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "story_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/StoryMaker")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the new file")
        resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    override fun onCleared() {
        transformer?.cancel()
        super.onCleared()
    }
}
