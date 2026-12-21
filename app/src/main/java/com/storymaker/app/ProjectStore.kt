package com.storymaker.app

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ProjectData(
    val id: String,
    val updatedAt: Long,
    val photos: List<PhotoItem>,
    val music: MusicItem?,
    val settings: StorySettings,
    val selected: Int
)

/**
 * Projects live in app storage: one folder per project holding project.json plus byte-for-byte
 * copies of the chosen photos and music, so a project always reopens even after the system
 * revokes the temporary picker permissions. Your originals are never touched.
 */
class ProjectStore(ctx: Context) {
    private val root = File(ctx.filesDir, "projects").also { it.mkdirs() }

    fun dir(id: String): File = File(root, id).also { it.mkdirs() }

    fun copyIn(id: String, resolver: ContentResolver, uri: Uri, name: String): File {
        val ext = name.substringAfterLast('.', "").lowercase()
            .takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) } ?: "bin"
        val f = File(dir(id), "${UUID.randomUUID()}.$ext")
        val input = resolver.openInputStream(uri) ?: error("Cannot open $name")
        input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return f
    }

    fun save(id: String, json: String) {
        val d = dir(id)
        val tmp = File(d, "project.json.tmp")
        val dst = File(d, "project.json")
        tmp.writeText(json)
        if (!tmp.renameTo(dst)) {
            dst.writeText(json)
            tmp.delete()
        }
    }

    fun load(id: String): ProjectData? {
        val d = File(root, id)
        val f = File(d, "project.json")
        if (!f.exists()) return null
        return runCatching { ProjectJson.parse(f.readText(), d) }.getOrNull()
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    fun list(): List<ProjectSummary> =
        root.listFiles().orEmpty().mapNotNull { d ->
            val f = File(d, "project.json")
            if (!f.exists()) null
            else runCatching { ProjectJson.summary(d.name, f.readText(), d) }.getOrNull()
        }.sortedByDescending { it.updatedAt }
}

object ProjectJson {

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    fun toJson(
        id: String,
        updatedAt: Long,
        photos: List<PhotoItem>,
        music: MusicItem?,
        s: StorySettings,
        selected: Int
    ): String {
        val o = JSONObject()
        o.put("id", id)
        o.put("updatedAt", updatedAt)
        o.put("selected", selected)

        val arr = JSONArray()
        photos.forEach { p ->
            val j = JSONObject()
            j.put("id", p.id)
            j.put("file", File(p.path).name)
            j.put("name", p.name)
            j.put("w", p.width)
            j.put("h", p.height)
            j.put("fit", p.fit.name)
            j.put("zoom", p.zoom.toDouble())
            j.put("offX", p.offX.toDouble())
            j.put("offY", p.offY.toDouble())
            val d = p.durationSec
            if (d != null) j.put("dur", d.toDouble())
            arr.put(j)
        }
        o.put("photos", arr)

        if (music != null) {
            val m = JSONObject()
            m.put("file", File(music.path).name)
            m.put("name", music.name)
            m.put("durationMs", music.durationMs)
            m.put("startMs", music.startMs)
            m.put("lengthMs", music.lengthMs)
            m.put("volume", music.volume.toDouble())
            m.put("fadeInMs", music.fadeInMs)
            m.put("fadeOutMs", music.fadeOutMs)
            o.put("music", m)
        }

        val st = JSONObject()
        st.put("durationAll", s.durationAll.toDouble())
        st.put("matchMusic", s.matchMusic)
        st.put("motion", s.motion.name)
        st.put("intensity", s.intensity.toDouble())
        st.put("codec", s.codec.name)
        st.put("customRes", s.customRes)
        st.put("width", s.widthText)
        st.put("height", s.heightText)
        st.put("fps", s.fpsText)
        st.put("bitrate", s.bitrateText)
        st.put("cbr", s.cbr)
        st.put("defaultFit", s.defaultFit.name)
        st.put("preferHw", s.preferHardware)
        o.put("settings", st)
        return o.toString()
    }

    fun parse(text: String, dir: File): ProjectData {
        val o = JSONObject(text)
        val photos = mutableListOf<PhotoItem>()
        val arr = o.optJSONArray("photos") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val j = arr.getJSONObject(i)
            val file = File(dir, j.getString("file"))
            if (!file.exists()) continue // skip photos whose copy has gone missing
            photos += PhotoItem(
                id = j.optString("id", file.name),
                path = file.absolutePath,
                name = j.optString("name", file.name),
                width = j.optInt("w"),
                height = j.optInt("h"),
                durationSec = if (j.has("dur")) j.getDouble("dur").toFloat() else null,
                fit = enumOr(j.optString("fit"), FitMode.FILL),
                zoom = j.optDouble("zoom", 1.0).toFloat(),
                offX = j.optDouble("offX", 0.0).toFloat(),
                offY = j.optDouble("offY", 0.0).toFloat()
            )
        }
        var music: MusicItem? = null
        val m = o.optJSONObject("music")
        if (m != null) {
            val mf = File(dir, m.getString("file"))
            if (mf.exists()) {
                music = MusicItem(
                    path = mf.absolutePath,
                    name = m.optString("name", mf.name),
                    durationMs = m.optLong("durationMs"),
                    startMs = m.optLong("startMs"),
                    lengthMs = m.optLong("lengthMs"),
                    volume = m.optDouble("volume", 1.0).toFloat(),
                    fadeInMs = m.optLong("fadeInMs"),
                    fadeOutMs = m.optLong("fadeOutMs")
                )
            }
        }
        val d = StorySettings()
        val st = o.optJSONObject("settings")
        val settings = if (st == null) d else StorySettings(
            durationAll = st.optDouble("durationAll", d.durationAll.toDouble()).toFloat(),
            matchMusic = st.optBoolean("matchMusic", d.matchMusic),
            motion = enumOr(st.optString("motion"), d.motion),
            intensity = st.optDouble("intensity", d.intensity.toDouble()).toFloat(),
            codec = enumOr(st.optString("codec"), d.codec),
            customRes = st.optBoolean("customRes", d.customRes),
            widthText = st.optString("width", d.widthText),
            heightText = st.optString("height", d.heightText),
            fpsText = st.optString("fps", d.fpsText),
            bitrateText = st.optString("bitrate", d.bitrateText),
            cbr = st.optBoolean("cbr", d.cbr),
            defaultFit = enumOr(st.optString("defaultFit"), d.defaultFit),
            preferHardware = st.optBoolean("preferHw", d.preferHardware)
        )
        return ProjectData(
            id = o.optString("id"),
            updatedAt = o.optLong("updatedAt"),
            photos = photos,
            music = music,
            settings = settings,
            selected = o.optInt("selected")
        )
    }

    fun summary(id: String, text: String, dir: File): ProjectSummary {
        val o = JSONObject(text)
        val arr = o.optJSONArray("photos") ?: JSONArray()
        val cover = if (arr.length() > 0) File(dir, arr.getJSONObject(0).getString("file")).takeIf { it.exists() } else null
        return ProjectSummary(id, o.optLong("updatedAt"), arr.length(), cover?.absolutePath)
    }
}
