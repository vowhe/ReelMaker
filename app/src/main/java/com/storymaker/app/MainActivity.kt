package com.storymaker.app

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { StoryTheme { App() } }
    }
}

@Composable
fun StoryTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFFBBA6FF), onPrimary = Color(0xFF2A0F80),
            primaryContainer = Color(0xFF4A2BB5), secondaryContainer = Color(0xFF3A3358),
            surface = Color(0xFF131218), background = Color(0xFF131218),
            surfaceVariant = Color(0xFF2A2833)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF6A3DE8), onPrimary = Color.White,
            primaryContainer = Color(0xFFE8DEFF), secondaryContainer = Color(0xFFE6DFF7),
            surface = Color(0xFFFCF8FF), background = Color(0xFFFCF8FF),
            surfaceVariant = Color(0xFFF1ECF9)
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: MainViewModel = viewModel()) {
    var showInfo by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }

    // Android system Photo Picker (browse gallery and albums). Falls back to the system file
    // chooser automatically on devices without it; "Browse files" is an explicit fallback too.
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        vm.addImages(it)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        vm.addImages(it)
    }
    // Android system document picker restricted to audio files.
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(vm::setMusic)
    }

    val busy = vm.isBusy()
    val view = LocalView.current
    SideEffect { view.keepScreenOn = busy || vm.previewPlaying || vm.auditionPlaying }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Story Maker", fontWeight = FontWeight.SemiBold) },
                actions = {
                    TextButton(onClick = { vm.refreshRecent(); showProjects = true }) { Text("Projects") }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "About quality and lossless")
                    }
                }
            )
        },
        bottomBar = { ExportBar(vm) }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { PreviewCard(vm) }

            // ---- Photos ----
            item {
                Section("Photos") {
                    Text(
                        "Photos are copied byte-for-byte into this project. Your originals are never modified.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = {
                                pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            enabled = !busy
                        ) {
                            Icon(Icons.Filled.Add, null)
                            Text(" Add photos")
                        }
                        OutlinedButton(onClick = { pickFiles.launch(arrayOf("image/*")) }, enabled = !busy) {
                            Text("Browse files")
                        }
                    }
                    if (vm.importing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (vm.images.isNotEmpty()) {
                        TextButton(onClick = vm::clearImages, enabled = !busy) { Text("Clear all photos") }
                    }
                }
            }
            itemsIndexed(vm.images) { i, img ->
                val isSel = i == vm.selected
                Card(
                    onClick = { vm.selected = i },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = File(img.path),
                            contentDescription = img.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text("${i + 1}. ${img.name}", maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                            val d = img.durationSec ?: vm.settings.durationAll
                            Text(
                                "${img.width} × ${img.height}px · %.1f s".format(d) +
                                    if (img.durationSec != null) " (custom)" else "",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        IconButton(onClick = { vm.moveImage(i, -1) }, enabled = !busy && i > 0) {
                            Icon(Icons.Filled.KeyboardArrowUp, "Move up")
                        }
                        IconButton(onClick = { vm.moveImage(i, 1) }, enabled = !busy && i < vm.images.lastIndex) {
                            Icon(Icons.Filled.KeyboardArrowDown, "Move down")
                        }
                        IconButton(onClick = { vm.removeImage(i) }, enabled = !busy) {
                            Icon(Icons.Filled.Delete, "Remove")
                        }
                    }
                }
            }

            // ---- Selected photo editor ----
            if (vm.images.isNotEmpty()) {
                item { PhotoEditor(vm, busy) }
            }

            // ---- Music ----
            item {
                Section("Music") {
                    val m = vm.music
                    if (m == null) {
                        OutlinedButton(onClick = { pickMusic.launch(arrayOf("audio/*")) }, enabled = !busy) {
                            Text("Choose audio file")
                        }
                        Text(
                            "MP3, AAC/M4A, WAV, FLAC, OGG/Opus and other formats your phone can decode. " +
                                "Each story keeps its own music.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        MusicEditor(vm, m, busy) { pickMusic.launch(arrayOf("audio/*")) }
                    }
                }
            }

            // ---- Video ----
            item { VideoCard(vm) }

            // ---- Output ----
            item { OutputCard(vm) }

            // ---- Result ----
            item { ResultCard(vm) }
        }
    }

    if (showInfo) QualityDialog { showInfo = false }
    if (showProjects) ProjectsDialog(vm) { showProjects = false }
}

// ---------------------------------------------------------------------------------------------
// Preview
// ---------------------------------------------------------------------------------------------

@Composable
private fun PreviewCard(vm: MainViewModel) {
    val outSize = vm.outputSize() ?: (1080 to 1920)
    val aspect = outSize.first.toFloat() / outSize.second.toFloat()
    val (idx, progress) = if (vm.previewActive) vm.photoAt(vm.previewTimeMs) else (vm.selected to 0f)
    val photo = vm.images.getOrNull(idx)
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(photo, aspect) {
        bitmap = if (photo == null) null else withContext(Dispatchers.Default) {
            val pw = 360
            val ph = (pw / aspect).roundToInt().coerceAtLeast(2)
            vm.renderPreview(photo, pw, ph)
        }
    }

    val playing = vm.previewActive
    val (zoom, shift) = if (playing) MotionMath.zoomAndShift(vm.settings.motion, vm.settings.intensity, progress)
    else (1f to 0f)
    val total = vm.storyTotalMs()

    Section("Preview") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxWidth(0.6f)
                    .aspectRatio(aspect)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black)
                    .pointerInput(photo?.id, playing) {
                        if (!playing) {
                            detectTransformGestures { _, pan, zoomChange, _ ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                vm.updatePhoto(vm.selected) {
                                    it.copy(
                                        offX = (it.offX + pan.x / w).coerceIn(-1f, 1f),
                                        offY = (it.offY + pan.y / h).coerceIn(-1f, 1f),
                                        zoom = (it.zoom * zoomChange).coerceIn(1f, 5f)
                                    )
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Story preview",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = shift * size.width / 2f
                            }
                    )
                } else {
                    Text("Add photos to see the preview", color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = vm::toggleStoryPreview,
                enabled = vm.images.isNotEmpty() && !vm.isBusy()
            ) { Text(if (vm.previewPlaying) "Pause" else "Play preview") }
            if (vm.previewActive) {
                OutlinedButton(onClick = vm::stopStoryPreview) { Text("Stop") }
            }
            Text("${formatDuration(vm.previewTimeMs)} / ${formatDuration(total)}", style = MaterialTheme.typography.bodyMedium)
        }
        if (vm.images.isNotEmpty() && total > 0) {
            Slider(
                value = vm.previewTimeMs.toFloat().coerceIn(0f, total.toFloat()),
                onValueChange = { v -> vm.seekStory(v.toLong()) },
                valueRange = 0f..total.toFloat()
            )
        }
        Text(
            "Output ${outSize.first} × ${outSize.second}. Play preview runs the whole story with your music, " +
                "zoom/pan and fades. When stopped, drag the picture to move it and pinch to zoom.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Photo editor
// ---------------------------------------------------------------------------------------------

@Composable
private fun PhotoEditor(vm: MainViewModel, busy: Boolean) {
    val i = vm.selected.coerceIn(0, vm.images.lastIndex)
    val p = vm.images[i]
    Section("Photo ${i + 1} settings") {
        Label("Fitting")
        ChipRow(FitMode.entries, p.fit, { it.label }) { f -> vm.updatePhoto(i) { it.copy(fit = f, offX = 0f, offY = 0f) } }
        Text(
            when (p.fit) {
                FitMode.FILL -> "Fills the whole 9:16 frame; edges are cropped."
                FitMode.BLUR -> "Whole photo shown; the empty space gets a blurred copy of the photo."
                FitMode.ORIGINAL -> "Whole photo shown at its original aspect ratio, with plain bars."
            },
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.applyFitToAll(p.fit) }, enabled = !busy) { Text("Use fitting for all") }
            TextButton(onClick = { vm.updatePhoto(i) { it.copy(zoom = 1f, offX = 0f, offY = 0f) } }) {
                Text("Reset position")
            }
        }

        LabeledSlider("Zoom: %.2fx".format(p.zoom), p.zoom, 1f..5f) { z -> vm.updatePhoto(i) { it.copy(zoom = z) } }
        LabeledSlider("Horizontal position", p.offX, -1f..1f) { x -> vm.updatePhoto(i) { it.copy(offX = x) } }
        LabeledSlider("Vertical position", p.offY, -1f..1f) { y -> vm.updatePhoto(i) { it.copy(offY = y) } }

        val custom = p.durationSec != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = custom,
                onCheckedChange = { on ->
                    vm.updatePhoto(i) { it.copy(durationSec = if (on) vm.settings.durationAll else null) }
                }
            )
            Text("  Custom duration for this photo", style = MaterialTheme.typography.bodyMedium)
        }
        if (custom) {
            val d = p.durationSec ?: vm.settings.durationAll
            LabeledSlider("This photo: %.1f s".format(d), d, 0.5f..60f) { v ->
                vm.updatePhoto(i) { it.copy(durationSec = (v * 2f).roundToInt() / 2f) }
            }
            OutlinedButton(onClick = { vm.applyDurationToAll(d) }, enabled = !busy) { Text("Use this duration for all") }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Music editor
// ---------------------------------------------------------------------------------------------

@Composable
private fun MusicEditor(vm: MainViewModel, m: MusicItem, busy: Boolean, onChange: () -> Unit) {
    Text(m.name, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
    Text(
        if (m.durationMs > 0) "File length ${formatDuration(m.durationMs)}" else "Length unknown",
        style = MaterialTheme.typography.bodySmall
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onChange, enabled = !busy) { Text("Change") }
        TextButton(onClick = vm::clearMusic, enabled = !busy) { Text("Remove") }
    }

    Label("Listen and choose where the song starts")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = vm::toggleAudition, enabled = !busy) { Text(if (vm.auditionPlaying) "Pause" else "Listen") }
        Text(
            "${formatDuration(vm.auditionPosMs)} / ${formatDuration(m.durationMs)}",
            style = MaterialTheme.typography.bodyMedium
        )
    }
    if (m.durationMs > 0) {
        Slider(
            value = vm.auditionPosMs.toFloat().coerceIn(0f, m.durationMs.toFloat()),
            onValueChange = { v -> vm.seekAudition(v.toLong()) },
            valueRange = 0f..m.durationMs.toFloat()
        )
    }
    FilledTonalButton(onClick = vm::setStartFromAudition, enabled = !busy && m.durationMs > 0) {
        Text("Start the song here (${formatDuration(vm.auditionPosMs)})")
    }
    if (m.durationMs > 2000) {
        LabeledSlider("Start at ${formatDuration(m.startMs)}", m.startMs.toFloat(), 0f..(m.durationMs - 1000L).toFloat()) { v ->
            vm.updateMusic { it.copy(startMs = v.toLong()) }
        }
        val avail = (m.durationMs - m.startMs).coerceAtLeast(1000L)
        val clip = m.clipLengthMs().coerceAtLeast(1000L)
        LabeledSlider("Use ${formatDuration(clip)} of the track", clip.toFloat().coerceIn(1000f, avail.toFloat()), 1000f..avail.toFloat().coerceAtLeast(1001f)) { v ->
            vm.updateMusic { it.copy(lengthMs = v.toLong()) }
        }
    }
    LabeledSlider("Volume ${(m.volume * 100).roundToInt()}%", m.volume, 0f..1f) { v -> vm.updateMusic { it.copy(volume = v) } }
    LabeledSlider("Fade in %.1f s".format(m.fadeInMs / 1000f), m.fadeInMs.toFloat(), 0f..5000f) { v ->
        vm.updateMusic { it.copy(fadeInMs = v.toLong()) }
    }
    LabeledSlider("Fade out %.1f s".format(m.fadeOutMs / 1000f), m.fadeOutMs.toFloat(), 0f..5000f) { v ->
        vm.updateMusic { it.copy(fadeOutMs = v.toLong()) }
    }
    Text(
        "The music starts with the video. If it is longer than the story it is cut at the end.",
        style = MaterialTheme.typography.bodySmall
    )
}

// ---------------------------------------------------------------------------------------------
// Video / output
// ---------------------------------------------------------------------------------------------

@Composable
private fun VideoCard(vm: MainViewModel) {
    val s = vm.settings
    Section("Story timing and motion") {
        val matching = s.matchMusic && (vm.music?.durationMs ?: 0L) > 0
        Label(
            if (matching) "Duration per photo: auto (match music)"
            else "Duration for all photos: %.1f s".format(s.durationAll)
        )
        Slider(
            value = s.durationAll,
            onValueChange = { v -> vm.setSettings { it.copy(durationAll = (v * 2f).roundToInt() / 2f) } },
            valueRange = 0.5f..60f,
            enabled = !matching
        )
        if (vm.music != null && (vm.music?.durationMs ?: 0L) > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = s.matchMusic, onCheckedChange = { on -> vm.setSettings { it.copy(matchMusic = on) } })
                Text("  Match total length to the music clip", style = MaterialTheme.typography.bodyMedium)
            }
        }

        Label("Motion")
        ChipRow(Motion.entries, s.motion, { it.label }) { mo -> vm.setSettings { it.copy(motion = mo) } }
        if (s.motion != Motion.STATIC) {
            Label("Strength: ${(s.intensity * 100).toInt()}%")
            Slider(
                value = s.intensity,
                onValueChange = { v -> vm.setSettings { it.copy(intensity = v) } },
                valueRange = 0.03f..0.30f
            )
            Text(
                "Motion resamples every frame. Use Static for the closest pixel match to your photos.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun OutputCard(vm: MainViewModel) {
    val s = vm.settings
    Section("Output") {
        Label("Resolution")
        ChipRow(listOf(false, true), s.customRes, { if (it) "Custom" else "Instagram Story 1080×1920" }) { c ->
            vm.setSettings { it.copy(customRes = c) }
        }
        if (s.customRes) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Width px", s.widthText, Modifier.weight(1f)) { v -> vm.setSettings { it.copy(widthText = v) } }
                NumberField("Height px", s.heightText, Modifier.weight(1f)) { v -> vm.setSettings { it.copy(heightText = v) } }
            }
            val sz = vm.outputSize()
            if (sz != null && sz.first >= sz.second) {
                Text("Stories are portrait. Make the height larger than the width.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }

        Label("Codec")
        ChipRow(Codec.entries, s.codec, { it.label }) { c -> vm.setSettings { it.copy(codec = c) } }
        if (s.codec == Codec.H265) {
            Text(
                if (EncoderInfo.isAvailable(s.codec.mime)) "H.265 gives smaller files; H.264 is the safest for Instagram."
                else "This device has no H.265 encoder.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("FPS", s.fpsText, Modifier.weight(1f)) { v -> vm.setSettings { it.copy(fpsText = v) } }
            NumberField("Mbps", s.bitrateText, Modifier.weight(1f)) { v -> vm.setSettings { it.copy(bitrateText = v) } }
        }
        val maxMbps = remember(s.codec) { EncoderInfo.maxBitrateMbps(s.codec.mime) }
        val sz = vm.outputSize()
        Text(
            (if (sz != null) "Output: ${sz.first} × ${sz.second}" else "Output: invalid size") +
                (if (maxMbps != null) "  ·  encoder max ≈ $maxMbps Mbps" else ""),
            style = MaterialTheme.typography.bodySmall
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = s.cbr, onCheckedChange = { on -> vm.setSettings { it.copy(cbr = on) } })
            Text("  Constant bitrate (default is variable)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = s.preferHardware, onCheckedChange = { on -> vm.setSettings { it.copy(preferHardware = on) } })
            Text("  Prefer hardware encoder (faster)", style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Off: true 1080×1920 portrait frames. If your phone's hardware encoder can't do portrait, the slower " +
                "software encoder is used. On: faster, but the video may be stored sideways with a rotation tag " +
                "(it still plays and uploads as portrait).",
            style = MaterialTheme.typography.bodySmall
        )
        val hint = remember(s.codec, s.customRes, s.widthText, s.heightText, s.fpsText, s.bitrateText, s.preferHardware) {
            vm.encoderHint()
        }
        if (hint != null) {
            Text(hint, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Instagram re-encodes every upload, so 1080×1920 at 30 fps is usually enough.",
            style = MaterialTheme.typography.bodySmall
        )

        Label("Absolutely lossless frames")
        Text(
            "H.264/H.265 video is always lossy. The frames below are exactly what the encoder is given, " +
                "saved as lossless PNG images, so you can compare them with your photos pixel for pixel.",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedButton(onClick = vm::saveLosslessFrames, enabled = vm.images.isNotEmpty() && !vm.isBusy()) {
            Text("Save lossless PNG frames")
        }
        val note = vm.notice
        if (note != null) {
            Text(note, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = vm::dismissNotice) { Text("OK") }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Export bar / results / dialogs
// ---------------------------------------------------------------------------------------------

@Composable
private fun ExportBar(vm: MainViewModel) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val s = vm.status) {
                is ExportStatus.Preparing -> {
                    LinearProgressIndicator(
                        progress = { if (s.total == 0) 0f else s.done / s.total.toFloat() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Preparing photos ${s.done}/${s.total}…", Modifier.weight(1f))
                        TextButton(onClick = vm::cancel) { Text("Cancel") }
                    }
                }
                is ExportStatus.Running -> {
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Exporting… ${s.percent}% · ${etaText(s.etaSec)}  (keep the app open)",
                            Modifier.weight(1f)
                        )
                        TextButton(onClick = vm::cancel) { Text("Cancel") }
                    }
                }
                is ExportStatus.Verifying -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Verifying export…")
                }
                else -> Button(
                    onClick = vm::export,
                    enabled = vm.images.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Export story MP4") }
            }
        }
    }
}

private fun etaText(sec: Long?): String = when {
    sec == null -> "estimating time left"
    sec < 60 -> "about ${sec}s left"
    else -> "about ${sec / 60} min ${sec % 60}s left"
}

@Composable
private fun ResultCard(vm: MainViewModel) {
    val context = LocalContext.current
    when (val s = vm.status) {
        is ExportStatus.Done -> Section("Story exported") {
            Text("Saved to Movies/StoryMaker", style = MaterialTheme.typography.bodyMedium)
            Text(s.summary, style = MaterialTheme.typography.bodySmall)
            Text("Verification of the finished MP4", fontWeight = FontWeight.SemiBold)
            s.report.checks.forEach {
                Text(
                    (if (it.ok) "✓ " else "! ") + it.label + ": " + it.detail,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Text(
                "Checks read the finished file: codec, stored pixel size, rotation tag, frame count, duration and audio. " +
                    "H.264/H.265 are lossy, so this is not a pixel-exact guarantee.",
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val i = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(s.uri, "video/mp4")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(i)
                }) { Text("Play") }
                OutlinedButton(onClick = {
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, s.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(i, "Share story"))
                }) { Text("Share") }
                TextButton(onClick = vm::resetStatus) { Text("Dismiss") }
            }
            OutlinedButton(onClick = { vm.resetStatus(); vm.newProject() }) {
                Text("New story (fresh photos and music)")
            }
        }
        is ExportStatus.Failed -> Section("Something went wrong") {
            Text(s.message, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = vm::resetStatus) { Text("Dismiss") }
        }
        else -> Unit
    }
}

@Composable
private fun ProjectsDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = { vm.newProject(); onDismiss() }) { Text("New project") }
        },
        title = { Text("Recent projects") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Unfinished stories are saved automatically.", style = MaterialTheme.typography.bodySmall)
                if (vm.recent.isEmpty()) Text("No saved projects yet.")
                vm.recent.forEach { pr ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (pr.coverPath != null) {
                            AsyncImage(
                                model = File(pr.coverPath),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text("${pr.photoCount} photo" + if (pr.photoCount == 1) "" else "s")
                            Text(fmt.format(Date(pr.updatedAt)), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { vm.openProject(pr.id); onDismiss() }) { Text("Open") }
                        IconButton(onClick = { vm.deleteProject(pr.id) }) { Icon(Icons.Filled.Delete, "Delete project") }
                    }
                }
            }
        }
    )
}

@Composable
private fun QualityDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
        title = { Text("Quality and “lossless”") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your original photos are never modified. A byte-for-byte copy is kept inside the project so it can be reopened.")
                Text(
                    "H.264 and H.265 are lossy codecs. Even at very high bitrates the video is NOT " +
                        "mathematically lossless, and this app does not claim it is. No Android app can make it so."
                )
                Text(
                    "After every export the app decodes the finished MP4 and compares it with the exact frame " +
                        "it gave the encoder (shown as dB: 45+ is visually identical). It also tells you how much " +
                        "of each photo was cropped out. \"Save lossless PNG frames\" gives you the exact frames with no loss at all."
                )
                Text("What the app does to keep quality as high as possible:")
                Text("• Each photo is rendered once, directly at the output size, and stored as a lossless PNG before encoding.")
                Text("• Default bitrate is 50 Mbps, limited only by your phone's encoder. The encoder is never silently downgraded.")
                Text("• Portrait video is encoded as real 1080×1920 frames. If your phone's hardware encoder can't do portrait, the software encoder is used.")
                Text("What cannot be avoided:")
                Text("• Converting photo colors (RGB) to video colors (YUV 4:2:0) discards some color detail.")
                Text("• Zoom, pan and blurred backgrounds involve resampling.")
                Text("• Android's built-in encoders have no lossless mode, and Instagram re-encodes every upload anyway.")
            }
        }
    )
}

// ---------------------------------------------------------------------------------------------
// Small building blocks
// ---------------------------------------------------------------------------------------------

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Label(label)
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun <T> ChipRow(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach {
            FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(label(it)) })
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(5)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

private fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
