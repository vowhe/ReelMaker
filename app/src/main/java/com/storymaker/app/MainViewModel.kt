@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.storymaker.app

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
    var notice by mutableStateOf<String?>(null)
        private set

    // Live preview of the whole story (photos + motion + music) and the song audition.
    var previewActive by mutableStateOf(false)
        private set
    var previewPlaying by mutableStateOf(false)
        private set
    var previewTimeMs by mutableLongStateOf(0L)
        private set
    var auditionPlaying by mutableStateOf(false)
        private set
    var auditionPosMs by mutableLongStateOf(0L)
        private set

    private var player: MediaPlayer? = null
    private var playerPath: String? = null
    private var previewJob: Job? = null
    private var auditionJob: Job? = null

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
        stopAllPlayback()
        releasePlayer()
        projectId = id
        images = data.photos
        auditionPosMs = data.music?.startMs ?: 0L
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
        stopAllPlayback()
        releasePlayer()
        auditionPosMs = 0L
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
            stopAllPlayback()
            releasePlayer()
            auditionPosMs = 0L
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
        if (!auditionPlaying && start != m.startMs) auditionPosMs = start
        music = n.copy(
            startMs = start,
            lengthMs = len,
            volume = n.volume.coerceIn(0f, 1f),
            fadeInMs = n.fadeInMs.coerceIn(0L, half),
            fadeOutMs = n.fadeOutMs.coerceIn(0L, half)
        )
    }

    fun clearMusic() {
        val old = music?.path
        stopAllPlayback()
        releasePlayer()
        auditionPosMs = 0L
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

    // ---------- Story timing (shared by preview and export) ----------

    fun storyDurationsUs(): List<Long> {
        val s = settings
        val m = music
        val base = images.map {
            ((it.durationSec ?: s.durationAll) * 1_000_000f).toLong().coerceAtLeast(300_000L)
        }
        if (s.matchMusic && m != null && m.clipLengthMs() > 0 && base.isNotEmpty()) {
            val target = m.clipLengthMs() * 1000L
            val sum = base.sum().toDouble()
            return base.map { (it * target / sum).toLong().coerceAtLeast(300_000L) }
        }
        return base
    }

    fun storyTotalMs(): Long = storyDurationsUs().sum() / 1000L

    /** Which photo is on screen at time tMs, and how far (0..1) through its own duration. */
    fun photoAt(tMs: Long): Pair<Int, Float> {
        val durs = storyDurationsUs()
        val t = tMs * 1000L
        var acc = 0L
        for ((i, d) in durs.withIndex()) {
            if (t < acc + d) return i to ((t - acc).toFloat() / d.toFloat()).coerceIn(0f, 1f)
            acc += d
        }
        return durs.lastIndex.coerceAtLeast(0) to 1f
    }

    // ---------- Playback: song audition + story preview ----------

    private fun ensurePlayer(path: String): MediaPlayer? {
        if (player != null && playerPath == path) return player
        releasePlayer()
        return try {
            val mp = MediaPlayer()
            mp.setDataSource(path)
            mp.prepare()
            mp.setOnCompletionListener { auditionPlaying = false }
            player = mp
            playerPath = path
            mp
        } catch (_: Throwable) {
            null
        }
    }

    private fun releasePlayer() {
        try { player?.release() } catch (_: Throwable) { }
        player = null
        playerPath = null
    }

    fun stopAllPlayback() {
        pauseAudition()
        stopStoryPreview()
    }

    fun toggleAudition() {
        val m = music ?: return
        if (auditionPlaying) { pauseAudition(); return }
        pauseStoryPreview()
        val mp = ensurePlayer(m.path) ?: return
        if (m.durationMs > 0 && auditionPosMs >= m.durationMs - 200) auditionPosMs = m.startMs
        mp.setVolume(m.volume, m.volume)
        mp.seekTo(auditionPosMs, MediaPlayer.SEEK_CLOSEST)
        mp.start()
        auditionPlaying = true
        auditionJob?.cancel()
        auditionJob = viewModelScope.launch {
            while (isActive && auditionPlaying) {
                player?.let { auditionPosMs = it.currentPosition.toLong() }
                delay(100)
            }
        }
    }

    fun pauseAudition() {
        auditionJob?.cancel()
        if (auditionPlaying) {
            try { player?.pause() } catch (_: Throwable) { }
            auditionPlaying = false
        }
    }

    fun seekAudition(ms: Long) {
        auditionPosMs = ms.coerceAtLeast(0L)
        if (auditionPlaying) player?.seekTo(auditionPosMs, MediaPlayer.SEEK_CLOSEST)
    }

    /** "This is where I want the song to start." */
    fun setStartFromAudition() {
        val pos = auditionPosMs
        updateMusic { it.copy(startMs = pos) }
    }

    fun toggleStoryPreview() {
        if (images.isEmpty()) return
        if (previewPlaying) { pauseStoryPreview(); return }
        pauseAudition()
        val total = storyTotalMs()
        if (!previewActive || previewTimeMs >= total) previewTimeMs = 0L
        previewActive = true
        runPreviewLoop(previewTimeMs)
    }

    private fun runPreviewLoop(fromMs: Long) {
        previewJob?.cancel()
        previewPlaying = true
        val m = music
        val totalMs = storyTotalMs()
        val clipMs = if (m != null) minOf(m.clipLengthMs(), totalMs) else 0L
        var audioOn = false
        if (m != null && clipMs > 0 && fromMs < clipMs) {
            val mp = ensurePlayer(m.path)
            if (mp != null) {
                mp.seekTo(m.startMs + fromMs, MediaPlayer.SEEK_CLOSEST)
                mp.setVolume(0f, 0f)
                mp.start()
                audioOn = true
            }
        } else {
            try { player?.pause() } catch (_: Throwable) { }
        }
        val startWall = SystemClock.elapsedRealtime()
        previewJob = viewModelScope.launch {
            while (isActive && previewPlaying) {
                val t = fromMs + (SystemClock.elapsedRealtime() - startWall)
                if (t >= totalMs) {
                    previewTimeMs = totalMs
                    pauseStoryPreview()
                    break
                }
                previewTimeMs = t
                if (m != null && audioOn) {
                    if (t >= clipMs) {
                        try { player?.pause() } catch (_: Throwable) { }
                        audioOn = false
                    } else {
                        val g = FadeMath.gain(t.toDouble(), m.volume, m.fadeInMs, m.fadeOutMs, clipMs).toFloat()
                        player?.setVolume(g, g)
                    }
                }
                delay(33)
            }
        }
    }

    fun pauseStoryPreview() {
        previewJob?.cancel()
        previewPlaying = false
        try { if (!auditionPlaying) player?.pause() } catch (_: Throwable) { }
    }

    fun stopStoryPreview() {
        pauseStoryPreview()
        previewActive = false
        previewTimeMs = 0L
    }

    fun seekStory(ms: Long) {
        previewActive = true
        previewTimeMs = ms.coerceIn(0L, storyTotalMs())
        if (previewPlaying) runPreviewLoop(previewTimeMs)
    }

    // ---------- Lossless frames + encoder hint ----------

    fun dismissNotice() {
        notice = null
    }

    /** Saves the exact story frames (what the encoder is given) as lossless PNG images. */
    fun saveLosslessFrames() {
        if (images.isEmpty() || isBusy()) return
        val (w, h) = outputSize() ?: run { notice = "Enter a valid custom size first."; return }
        val photos = images
        viewModelScope.launch {
            notice = "Saving lossless PNG frames…"
            val saved = withContext(Dispatchers.IO) {
                var count = 0
                val stamp = System.currentTimeMillis()
                photos.forEachIndexed { i, p ->
                    val src = FrameRenderer.decode(File(p.path), 4096)
                    val bmp = FrameRenderer.render(src, w, h, p.fit, p.zoom, p.offX, p.offY)
                    src.recycle()
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "story_frame_${stamp}_${i + 1}.png")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/StoryMaker")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = ctx.contentResolver
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        count++
                    }
                    bmp.recycle()
                }
                count
            }
            notice = "Saved $saved lossless PNG frame(s) to Pictures/StoryMaker."
        }
    }

    /** Explains when the chosen codec forces the slower software encoder, and what to try instead. */
    fun encoderHint(): String? {
        val s = settings
        val (w, h) = outputSize() ?: return null
        val fps = s.fpsText.toIntOrNull() ?: return null
        val bps = (s.bitrateText.toIntOrNull() ?: return null) * 1_000_000L
        val plan = EncoderInfo.plan(s.codec.mime, s.codec.label, w, h, fps, bps, s.preferHardware)
        val info = plan.info
        if (!plan.ok || info == null || !info.isSoftwareOnly) return null
        val other = if (s.codec == Codec.H264) Codec.H265 else Codec.H264
        val alt = EncoderInfo.plan(other.mime, other.label, w, h, fps, bps, s.preferHardware)
        val altInfo = alt.info
        val altGood = alt.ok && alt.nativePortrait && altInfo != null && !altInfo.isSoftwareOnly
        return "${s.codec.label} at ${w}x$h uses the software encoder on this phone: slower and capped at " +
            "${plan.bitrateBps / 1_000_000} Mbps, so fine detail can soften." +
            if (altGood) " ${other.label} can use the hardware encoder here at true portrait size (up to " +
                "${alt.bitrateBps / 1_000_000} Mbps). Choose it for the best quality." else ""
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
        val plan = EncoderInfo.plan(s.codec.mime, s.codec.label, w, h, fps, mbps * 1_000_000L, s.preferHardware)
        if (!plan.ok) { status = ExportStatus.Failed(plan.message); return }
        stopAllPlayback()

        val photos = images
        val m = music
        val durations = storyDurationsUs()
        val totalUs = durations.sum()

        val outFile = File(ctx.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        val dir = File(ctx.cacheDir, "frames_${System.currentTimeMillis()}")
        frameDir = dir
        val hasAudio = m != null && m.clipLengthMs() > 0
        val expected = Expected(s.codec.mime, w, h, fps, totalUs, hasAudio, plan.nativePortrait)
        val summary = "${s.codec.label} · ${w}x$h · $fps fps · ${plan.bitrateBps / 1_000_000} Mbps\n" +
            "Encoder: ${plan.encoderLabel}" +
            if (plan.message.isNotEmpty()) "\n${plan.message}" else ""

        exportJob = viewModelScope.launch {
            try {
                status = ExportStatus.Preparing(0, photos.size)
                // Render every photo to its final story frame (lossless PNG at the exact output size).
                val cropNotes = mutableListOf<String>()
                val frames = withContext(Dispatchers.Default) {
                    dir.mkdirs()
                    photos.mapIndexed { i, p ->
                        ensureActive()
                        val src = FrameRenderer.decode(File(p.path), 4096)
                        val shown = FrameRenderer.visibleFraction(src.width, src.height, w, h, p.fit, p.zoom)
                        cropNotes += if (shown >= 0.995f) "Photo ${i + 1}: the whole photo is visible."
                        else "Photo ${i + 1}: %d%% of the photo is cropped out of the frame.".format(Math.round((1f - shown) * 100f))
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
                        finish(outFile, expected, summary + "\n" + cropNotes.joinToString("\n"), frames, durations, dir)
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
                val t = ExportBuilder.createTransformer(ctx, s.codec, plan, s.cbr, listener)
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

    private fun finish(
        file: File,
        expected: Expected,
        summary: String,
        frames: List<FrameSpec>,
        durationsUs: List<Long>,
        frameDir: File
    ) {
        viewModelScope.launch {
            status = ExportStatus.Verifying
            try {
                val base = withContext(Dispatchers.IO) { Verifier.verify(file, expected) }
                // Compare what the encoder was given (lossless PNG) with what the finished MP4 decodes to.
                val fidelity = withContext(Dispatchers.IO) {
                    var start = 0L
                    frames.take(6).mapIndexedNotNull { i, fr ->
                        val mid = start + durationsUs[i] / 2
                        start += durationsUs[i]
                        Fidelity.measure(file, fr.file, mid)?.let { Fidelity.describe(i + 1, it) }
                    }
                }
                val report = VerifyReport(base.checks + fidelity)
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
            } finally {
                frameDir.deleteRecursively()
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
        releasePlayer()
        exportJob?.cancel()
        transformer?.cancel()
        super.onCleared()
    }
}
