@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.storymaker.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

/**
 * Runs the real render -> encode -> verify pipeline on a device/emulator and checks the
 * dimensions of the finished MP4 file itself.
 */
class PortraitExportTest {

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun makeSource(name: String, color: Int, landscape: Boolean): File {
        val w = if (landscape) 4000 else 3000
        val h = if (landscape) 3000 else 4000
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), color, Color.WHITE, Shader.TileMode.CLAMP) }
        Canvas(bmp).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return f
    }

    private fun makeWav(): File {
        val rate = 44100
        val samples = rate * 4
        val data = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) data.putShort((sin(2 * PI * 440 * i / rate) * 12000).toInt().toShort())
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate)
            .putInt(rate * 2).putShort(2).putShort(16)
        header.put("data".toByteArray()).putInt(data.capacity())
        val f = File(ctx.cacheDir, "tone.wav")
        f.outputStream().use { it.write(header.array()); it.write(data.array()) }
        return f
    }

    private fun export(music: MusicItem?): Pair<File, Expected> {
        val w = 1080
        val h = 1920
        val sources = listOf(
            makeSource("a.jpg", Color.BLUE, landscape = true),
            makeSource("b.jpg", Color.RED, landscape = false),
            makeSource("c.jpg", Color.GREEN, landscape = true)
        )
        val fits = listOf(FitMode.FILL, FitMode.BLUR, FitMode.ORIGINAL)
        val frames = sources.mapIndexed { i, f ->
            val src = FrameRenderer.decode(f, 4096)
            val bmp = FrameRenderer.render(src, w, h, fits[i], 1f, 0f, 0f)
            val out = File(ctx.cacheDir, "frame$i.png")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            FrameSpec(out, 1_000_000L)
        }
        val plan = EncoderInfo.plan("video/avc", "H.264", w, h, 30, 8_000_000L, preferHardware = false)
        assertTrue("no usable encoder: ${plan.message}", plan.ok)
        val comp = ExportBuilder.build(frames, music, BuildParams(w, h, 30, Motion.STATIC, 0.1f))
        val outFile = File(ctx.cacheDir, "story_test_${System.nanoTime()}.mp4")
        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        Handler(Looper.getMainLooper()).post {
            try {
                val t = ExportBuilder.createTransformer(ctx, Codec.H264, plan, false, object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = latch.countDown()
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        failure = exportException
                        latch.countDown()
                    }
                })
                t.start(comp, outFile.absolutePath)
            } catch (e: Throwable) {
                failure = e
                latch.countDown()
            }
        }
        assertTrue("export timed out", latch.await(240, TimeUnit.SECONDS))
        failure?.let { throw AssertionError("export failed: $it", it) }
        return outFile to Expected("video/avc", w, h, 30, 3_000_000L, music != null, plan.nativePortrait)
    }

    @Test
    fun exportsRealPortraitFrames() {
        val (file, expected) = export(null)
        val report = Verifier.verify(file, expected)
        assertTrue(report.checks.joinToString("\n") { "${it.label}: ${it.ok} (${it.detail})" }, report.passed)
    }

    @Test
    fun exportsPortraitWithEditedMusic() {
        val wav = makeWav()
        val music = MusicItem(
            path = wav.absolutePath, name = "tone.wav", durationMs = 4000,
            startMs = 500, lengthMs = 2000, volume = 0.5f, fadeInMs = 300, fadeOutMs = 300
        )
        val (file, expected) = export(music)
        val report = Verifier.verify(file, expected)
        assertTrue(report.checks.joinToString("\n") { "${it.label}: ${it.ok} (${it.detail})" }, report.passed)
    }
}
