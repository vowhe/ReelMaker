@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.storymaker.app

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()
    private val store = ProjectStore(app)

    var images by mutableStateOf<List<PhotoItem>>(emptyList())
        private set
    var selected by mutableIntStateOf(0)
    var music by mutableStateOf<MusicItem?>(null)
        private set
    var settings by mutableStateOf(StorySettings())
        private set
    var recent by mutableStateOf<List<ProjectSummary>>(emptyList())
        private set
    var importing by mutableStateOf(false)
        private set
    var status by mutableStateOf<ExportStatus>(ExportStatus.Idle)
        private set

    private var projectId = UUID.randomUUID().toString()
    private var transformer: Transformer? = null
    private var exportJob: Job? = null
    private var frameDir: File? = null

    private data class Snap(
        val photos: List<PhotoItem>,
        val music: MusicItem?,
        val settings: StorySettings,
        val selected: Int
    )

    init {
        viewModelScope.launch {
            // Resume the most recent unfinished project, then keep saving every change.
            val latest = withContext(Dispatchers.IO) { store.list().firstOrNull() }
            if (latest != null) openProjectInternal(latest.id)
            snapshotFlow { Snap(images, music, settings, selected) }.collectLatest { snap ->
                delay(700)
                persist(snap)
            }
        }
    }

    // ---------- Projects ----------

    private suspend fun persist(s: Snap) = withContext(Dispatchers.IO) {
        if (s.photos.isEmpty() && s.music == null) {
            store.delete(projectId)
        } else {
            store.save(
                projectId,
                ProjectJson.toJson(projectId, System.currentTimeMillis(), s.photos, s.music, s.settings, s.selected)
            )
        }
    }

    private suspend fun openProjectInternal(id: String) {
        val data = withContext(Dispatchers.IO) { store.load(id) } ?: return
        projectId = id
        images = data.photos
        music = data.music
        settings = data.settings
        selected = data.selected.coerceIn(0, (data.photos.size - 1).coerceAtLeast(0))
    }

    fun refreshRecent() {
        viewModelScope.launch { recent = withContext(Dispatchers.IO) { store.list() } }
    }

    fun openProject(id: String) {
        if (id == projectId || isBusy()) return
        viewModelScope.launch {
            status = ExportStatus.Idle
            openProjectInternal(id)
        }
    }

    fun newProject() {
        if (isBusy()) return
        projectId = UUID.randomUUID().toString()
        images = emptyList()
        music = null
        selected = 0
        status = ExportStatus.Idle
    }

    fun deleteProject(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            if (id == projectId) newProject()
            recent = withContext(Dispatchers.IO) { store.list() }
        }
    }

    fun isBusy() = status is ExportStatus.Preparing || status is ExportStatus.Running || status is ExportStatus.Verifying

    // ---------- Settings ----------

    fun setSettings(f: (StorySettings) -> StorySettings) {
        settings = f(settings)
    }

    /** Output size, both sides even (required by video encoders). */
    fun outputSize(): Pair<Int, Int>? {
        val s = settings
        if (!s.customRes) return 1080 to 1920
        val w = s.widthText.toIntOrNull() ?: return null
        val h = s.heightText.toIntOrNull() ?: return null
        if (w !in 64..8192 || h !in 64..8192) return null
        return (w and 1.inv()) to (h and 1.inv())
    }

    // ---------- Photos ----------

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            importing = true
            try {
                val added = withContext(Dispatchers.IO) {
                    uris.mapNotNull { runCatching { importPhoto(it) }.getOrNull() }
                }
                if (added.isNotEmpty()) {
                    val first = images.isEmpty()
                    images = images + added
                    if (first) selected = 0
                }
            } finally {
                importing = false
            }
        }
    }

    private fun displayName(uri: Uri): String? {
        var name: String? = null
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
        return name
    }

    private fun importPhoto(uri: Uri): PhotoItem {
        val name = displayName(uri) ?: "photo"
        val file = store.copyIn(projectId, ctx.contentResolver, uri, name)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        return PhotoItem(
            id = UUID.randomUUID().toString(),
            path = file.absolutePath,
            name = name,
            width = o.outWidth,
            height = o.outHeight,
            fit = settings.defaultFit
        )
    }

    fun updatePhoto(index: Int, f: (PhotoItem) -> PhotoItem) {
        if (index !in images.indices) return
        images = images.toMutableList().also { it[index] = f(it[index]) }
    }

    fun moveImage(index: Int, delta: Int) {
        val to = index + delta
        if (index !in images.indices || to !in images.indices) return
        val list = images.toMutableList()
        list.add(to, list.removeAt(index))
        images = list
        if (selected == index) selected = to else if (selected == to) selected = index
    }

    fun removeImage(index: Int) {
        if (index !in images.indices) return
        val gone = images[index]
        images = images.toMutableList().also { it.removeAt(index) }
        selected = selected.coerceIn(0, (images.size - 1).coerceAtLeast(0))
        deleteFileIfUnused(gone.path)
    }

    fun clearImages() {
        val paths = images.map { it.path }
        images = emptyList()
        selected = 0
        paths.forEach { deleteFileIfUnused(it) }
    }

    private fun deleteFileIfUnused(path: String) {
        if (images.none { it.path == path } && music?.path != path) {
            viewModelScope.launch(Dispatchers.IO) { File(path).delete() }
        }
    }

    fun applyFitToAll(fit: FitMode) {
        settings = settings.copy(defaultFit = fit)
        images = images.map { it.copy(fit = fit) }
    }

    fun applyDurationToAll(seconds: Float) {
        settings = settings.copy(durationAll = seconds)
        images = images.map { it.copy(durationSec = null) }
    }

    // ---------- Music ----------

    fun setMusic(uri: Uri) {
        viewModelScope.launch {
            val old = music?.path
            val item = withContext(Dispatchers.IO) { runCatching { importMusic(uri) }.getOrNull() } ?: return@launch
            music = item
            if (old != null) deleteFileIfUnused(old)
        }
    }

    private fun importMusic(uri: Uri): MusicItem {
        val name = displayName(uri) ?: "Audio"
        val file = store.copyIn(projectId, ctx.contentResolver, uri, name)
        var dur = 0L
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
        } finally {
            r.release()
        }
        return MusicItem(file.absolutePath, name, dur)
    }

    fun updateMusic(f: (MusicItem) -> MusicItem) {
        val m = music ?: return
        val n = f(m)
        val dur = n.durationMs
        val start = if (dur > 0) n.startMs.coerceIn(0L, (dur - 1000L).coerceAtLeast(0L)) else 0L
        val avail = (dur - start).coerceAtLeast(0L)
        val len = if (n.lengthMs <= 0L || n.lengthMs > avail) 0L else n.lengthMs
        val clip = if (len > 0) len else avail
        val half = clip / 2
        music = n.copy(
            startMs = start,
            lengthMs = len,
            volume = n.volume.coerceIn(0f, 1.5f),
            fadeInMs = n.fadeInMs.coerceIn(0L, half),
            fadeOutMs = n.fadeOutMs.coerceIn(0L, half)
        )
    }

    fun clearMusic() {
        val old = music?.path
        music = null
        settings = settings.copy(matchMusic = false)
        if (old != null) deleteFileIfUnused(old)
    }

    // ---------- Preview (same renderer as export) ----------

    private val previewCache = LruCache<String, Bitmap>(6)

    fun renderPreview(p: PhotoItem, w: Int, h: Int): Bitmap {
        val src = previewCache.get(p.path)
            ?: FrameRenderer.decode(File(p.path), 1280).also { previewCache.put(p.path, it) }
        return FrameRenderer.render(src, w, h, p.fit, p.zoom, p.offX, p.offY)
    }

    // ---------- Export ----------

    fun resetStatus() {
        if (!isBusy()) status = ExportStatus.Idle
    }

    fun export() {
        if (isBusy()) return
        val s = settings
        if (images.isEmpty()) { status = ExportStatus.Failed("Add at least one photo first."); return }
        val (w, h) = outputSize() ?: run {
            status = ExportStatus.Failed("Enter a valid custom width and height (64–8192 px)."); return
        }
        val fps = s.fpsText.toIntOrNull()?.takeIf { it in 1..120 } ?: run {
            status = ExportStatus.Failed("Enter a valid FPS (1–120)."); return
        }
        val mbps = s.bitrateText.toIntOrNull()?.takeIf { it > 0 } ?: run {
            status = ExportStatus.Failed("Enter a valid bitrate in Mbps."); return
        }
        val check = EncoderInfo.check(s.codec.mime, s.codec.label, w, h, fps, mbps * 1_000_000L)
        if (!check.ok) { status = ExportStatus.Failed(check.message); return }

        val photos = images
        val m = music
        val base = photos.map {
            ((it.durationSec ?: s.durationAll) * 1_000_000f).toLong().coerceAtLeast(300_000L)
        }
        val durations = if (s.matchMusic && m != null && m.clipLengthMs() > 0) {
            val target = m.clipLengthMs() * 1000L
            val sum = base.sum().toDouble()
            base.map { (it * target / sum).toLong().coerceAtLeast(300_000L) }
        } else base
        val totalUs = durations.sum()

        val outFile = File(ctx.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        val dir = File(ctx.cacheDir, "frames_${System.currentTimeMillis()}")
        frameDir = dir
        val hasAudio = m != null && m.clipLengthMs() > 0
        val expected = Expected(s.codec.mime, w, h, fps, totalUs, hasAudio)
        val summary = "${s.codec.label} · ${w}x$h · $fps fps · ${check.bitrateBps / 1_000_000} Mbps" +
            if (check.message.isNotEmpty()) "\n${check.message}" else ""

        exportJob = viewModelScope.launch {
            try {
                status = ExportStatus.Preparing(0, photos.size)
                // Render every photo to its final story frame (lossless PNG at the exact output size).
                val frames = withContext(Dispatchers.Default) {
                    dir.mkdirs()
                    photos.mapIndexed { i, p ->
                        ensureActive()
                        val src = FrameRenderer.decode(File(p.path), 4096)
                        val bmp = FrameRenderer.render(src, w, h, p.fit, p.zoom, p.offX, p.offY)
                        src.recycle()
                        val f = File(dir, "f$i.png")
                        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        bmp.recycle()
                        status = ExportStatus.Preparing(i + 1, photos.size)
                        FrameSpec(f, durations[i])
                    }
                }

                val composition = ExportBuilder.build(frames, m, BuildParams(w, h, fps, s.motion, s.intensity))
                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        dir.deleteRecursively()
                        finish(outFile, expected, summary)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        dir.deleteRecursively()
                        outFile.delete()
                        status = ExportStatus.Failed(
                            "Export failed: ${exportException.message ?: exportException.errorCodeName}"
                        )
                    }
                }
                val t = ExportBuilder.createTransformer(ctx, s.codec, check.bitrateBps, s.cbr, listener)
                transformer = t
                t.start(composition, outFile.absolutePath)
                val startedAt = SystemClock.elapsedRealtime()
                status = ExportStatus.Running(0, null)

                val holder = ProgressHolder()
                while (isActive && status is ExportStatus.Running) {
                    if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val p = holder.progress
                        val elapsed = SystemClock.elapsedRealtime() - startedAt
                        val eta = if (p >= 3) elapsed * (100 - p) / p / 1000 else null
                        status = ExportStatus.Running(p, eta)
                    }
                    delay(300)
                }
            } catch (e: CancellationException) {
                dir.deleteRecursively()
                throw e
            } catch (t: Throwable) {
                dir.deleteRecursively()
                outFile.delete()
                status = ExportStatus.Failed("Export failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    fun cancel() {
        exportJob?.cancel()
        transformer?.cancel()
        frameDir?.deleteRecursively()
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
        exportJob?.cancel()
        transformer?.cancel()
        super.onCleared()
    }
}
