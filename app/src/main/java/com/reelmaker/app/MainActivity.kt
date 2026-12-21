package com.reelmaker.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import androidx.compose.foundation.isSystemInDarkTheme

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
    val pickImages = // Android system Photo Picker: browse the whole gallery and albums
    rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        vm.addImages(it)
    }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(vm::setMusic)
    }

    val busy = vm.status is ExportStatus.Running || vm.status is ExportStatus.Verifying
    val view = LocalView.current
    SideEffect { view.keepScreenOn = busy }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Story Maker", fontWeight = FontWeight.SemiBold) },
                actions = {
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
            // ---- Photos ----
            item {
                Section("Photos") {
                    Text(
                        "Originals are read in place and never modified.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy) {
                            Icon(Icons.Filled.Add, null)
                            Text(" Add photos")
                        }
                        if (vm.images.isNotEmpty()) {
                            TextButton(onClick = vm::clearImages, enabled = !busy) { Text("Clear all") }
                        }
                    }
                }
            }
            itemsIndexed(vm.images) { i, img ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(
                        Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = img.uri,
                            contentDescription = img.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text("${i + 1}. ${img.name}", maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${img.width} × ${img.height}px",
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

            // ---- Music ----
            item {
                Section("Music") {
                    val m = vm.music
                    if (m == null) {
                        OutlinedButton(onClick = { pickMusic.launch(arrayOf("audio/*")) }, enabled = !busy) {
                            Text("Choose audio file")
                        }
                        Text(
                            "MP3, AAC/M4A, WAV, FLAC, OGG/Opus and other formats your phone can decode.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(m.name, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (m.durationMs > 0) "Length ${formatDuration(m.durationMs)}" else "Length unknown",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pickMusic.launch(arrayOf("audio/*")) }, enabled = !busy) { Text("Change") }
                            TextButton(onClick = vm::clearMusic, enabled = !busy) { Text("Remove") }
                        }
                        Text(
                            "Shorter music loops; longer music is cut when the video ends.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // ---- Video ----
            item {
                Section("Video") {
                    Label("Instagram format")
                    ChipRow(Format.entries, vm.format, { it.label }) { vm.format = it }

                    Label("Photo placement")
                    ChipRow(listOf(true, false), vm.fill, { if (it) "Fill (crop)" else "Fit (bars)" }) { vm.fill = it }

                    val matching = vm.matchMusic && (vm.music?.durationMs ?: 0L) > 0
                    Label(
                        if (matching) "Duration per photo: auto (match music)"
                        else "Duration per photo: %.1f s".format(vm.secondsPerImage)
                    )
                    Slider(
                        value = vm.secondsPerImage,
                        onValueChange = { vm.secondsPerImage = Math.round(it * 2f) / 2f },
                        valueRange = 0.5f..15f,
                        enabled = !matching
                    )
                    if (vm.music != null && (vm.music?.durationMs ?: 0L) > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = vm.matchMusic, onCheckedChange = { vm.matchMusic = it })
                            Text("  Match total length to music", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    Label("Motion")
                    ChipRow(Motion.entries, vm.motion, { it.label }) { vm.motion = it }
                    if (vm.motion != Motion.STATIC) {
                        Label("Strength: ${(vm.intensity * 100).toInt()}%")
                        Slider(
                            value = vm.intensity,
                            onValueChange = { vm.intensity = it },
                            valueRange = 0.03f..0.30f
                        )
                        Text(
                            "Motion resamples every frame. Use Static for the closest pixel match to your photos.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // ---- Output ----
            item {
                Section("Output") {
                    Label("Codec")
                    ChipRow(Codec.entries, vm.codec, { it.label }) { vm.codec = it }
                    if (vm.codec == Codec.H265) {
                        Text(
                            if (EncoderInfo.isAvailable(vm.codec.mime)) "H.265 gives smaller files; H.264 is the safest for Instagram."
                            else "This device has no H.265 encoder.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Label("Width (px)")
                    ChipRow(listOf("720", "1080", "1440", "2160"), vm.widthText, { it }) { vm.widthText = it }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("Width px", vm.widthText, Modifier.weight(1f)) { vm.widthText = it }
                        NumberField("FPS", vm.fpsText, Modifier.weight(1f)) { vm.fpsText = it }
                        NumberField("Mbps", vm.bitrateText, Modifier.weight(1f)) { vm.bitrateText = it }
                    }
                    val size = vm.outputSize()
                    val maxMbps = remember(vm.codec) { EncoderInfo.maxBitrateMbps(vm.codec.mime) }
                    Text(
                        (if (size != null) "Output: ${size.first} × ${size.second}" else "Output: invalid width") +
                            (if (maxMbps != null) "  ·  encoder max ≈ $maxMbps Mbps" else ""),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = vm.cbr, onCheckedChange = { vm.cbr = it })
                        Text("  Constant bitrate (default is variable)", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        "Instagram re-encodes every upload, so 1080 px wide at 30 fps is usually enough.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            // ---- Result ----
            item { ResultCard(vm) }
        }
    }

    if (showInfo) QualityDialog { showInfo = false }
}

@Composable
private fun ExportBar(vm: MainViewModel) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val s = vm.status) {
                is ExportStatus.Running -> {
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Exporting… ${s.percent}%  (keep the app open)", Modifier.weight(1f))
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
                ) { Text("Export MP4") }
            }
        }
    }
}

@Composable
private fun ResultCard(vm: MainViewModel) {
    val context = LocalContext.current
    when (val s = vm.status) {
        is ExportStatus.Done -> Section("Export complete") {
            Text("Saved to Movies/StoryMaker", style = MaterialTheme.typography.bodyMedium)
            Text(s.summary, style = MaterialTheme.typography.bodySmall)
            Text("Verification", fontWeight = FontWeight.SemiBold)
            s.report.checks.forEach {
                Text(
                    (if (it.ok) "✓ " else "! ") + it.label + ": " + it.detail,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Text(
                "Verification checks the file's codec, size, frame count, duration and audio. " +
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
                    context.startActivity(Intent.createChooser(i, "Share video"))
                }) { Text("Share") }
                TextButton(onClick = vm::resetStatus) { Text("Dismiss") }
            }
            // Each story gets its own photos and its own music
            OutlinedButton(onClick = { vm.resetStatus(); vm.clearImages(); vm.clearMusic() }) {
                Text("New story (clear photos and music)")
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
private fun QualityDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
        title = { Text("Quality and “lossless”") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Your photos are never modified. They are read in place and never copied or re-saved.")
                Text(
                    "H.264 and H.265 are lossy codecs. Even at very high bitrates the video is NOT " +
                        "mathematically lossless, and this app does not claim it is."
                )
                Text("What the app does to keep quality as high as possible:")
                Text("• Each photo is resized once, directly to your chosen output size. If the size matches, no resampling happens in Static mode.")
                Text("• Default bitrate is 50 Mbps, limited only by your phone's encoder. The encoder is never silently downgraded.")
                Text("What cannot be avoided:")
                Text("• Converting photo colors (RGB) to video colors (YUV 4:2:0) discards some color detail.")
                Text("• Zoom and pan resample every frame.")
                Text("• Android's built-in encoders have no lossless mode. Truly lossless video needs a codec such as FFV1 or x264 at QP 0, and Instagram would not accept it.")
                Text("• Instagram re-encodes every upload, so final quality is also decided by Instagram.")
            }
        }
    )
}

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
