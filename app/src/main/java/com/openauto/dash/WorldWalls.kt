package com.openauto.dash

import android.content.Context
import android.util.Log
import com.openauto.dash.link.WallTexture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * The walls the phone's Road watch photographed ([WallTexture]), kept on the unit for the World in 3D ([World3DTile])
 * to lay on its buildings: one photo a wall, replaced only by a wider sight of it.
 */
internal object WorldWalls {
    private const val TAG = "WorldWalls"
    private const val INDEX = "index.json"
    private const val MAX_WALLS = 4_000
    private const val MAX_JPEG = 200_000
    private const val M_PER_DEG = 111_320.0
    /** Two photos of one wall: their middles this near, facing the same way within this, about as wide. */
    private const val SAME_M = 4.5
    private const val SAME_DEG = 28f
    private const val SAME_WIDTH = 1.3f

    internal data class Wall(val id: String, val lat: Double, val lon: Double, val facing: Float, val widthM: Float, val heightM: Float, val seen: Int, val tex: String = "") {
        /** The photo it wears: its own, or that of the wall the phone found it nine tenths like. */
        val photo get() = tex.ifEmpty { id }
    }

    private val io = Executors.newSingleThreadExecutor()
    private var dir: File? = null
    private val walls = LinkedHashMap<String, Wall>()

    private val _version = MutableStateFlow(0)
    /** Goes up as walls come, for the page to look again. */
    val version: StateFlow<Int> = _version

    @Synchronized
    private fun load(context: Context): File {
        dir?.let { return it }
        val d = File(context.applicationContext.filesDir, "world_walls").apply { mkdirs() }
        runCatching {
            val a = JSONArray(File(d, INDEX).takeIf { it.exists() }?.readText() ?: "[]")
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                val w = Wall(o.getString("id"), o.getDouble("lat"), o.getDouble("lon"), o.getDouble("hd").toFloat(), o.getDouble("w").toFloat(), o.getDouble("h").toFloat(), o.getInt("q"), o.optString("tex"))
                if (File(d, "${w.photo}.jpg").exists()) walls[w.id] = w
            }
        }.onFailure { Log.w(TAG, "walls not read: ${it.message}") }
        dir = d
        return d
    }

    /** The wall of [held] that [w] shows, if any. */
    internal fun same(held: Collection<Wall>, w: Wall): Wall? = held.firstOrNull { o ->
        val turn = abs(((o.facing - w.facing + 540f) % 360f + 360f) % 360f - 180f)
        turn < SAME_DEG && o.widthM / w.widthM < SAME_WIDTH && w.widthM / o.widthM < SAME_WIDTH &&
            hypot((o.lat - w.lat) * M_PER_DEG, (o.lon - w.lon) * M_PER_DEG * cos(Math.toRadians(w.lat))) < SAME_M
    }

    /** A name that is only a name: it becomes a file's. */
    internal fun safe(id: String): Boolean = id.length in 1..40 && id.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' }

    /** A wall from the phone: kept when it is new or better, [done] once it is dealt with either way. */
    fun receive(context: Context, m: WallTexture, done: () -> Unit) {
        val app = context.applicationContext
        io.execute {
            runCatching {
                val d = load(app)
                val w = Wall(m.id, m.lat, m.lon, m.facing, m.widthM, m.heightM, m.seen, m.like)
                val sound = safe(m.id) && m.jpeg.length < MAX_JPEG * 4 / 3 && (m.like.isEmpty() || safe(m.like) && File(d, "${m.like}.jpg").exists()) && m.lat in -85.0..85.0 && m.lon in -180.0..180.0 && m.widthM in 1f..80f && m.heightM in 1f..60f
                val before = synchronized(this) { if (sound) same(walls.values, w) else null }
                if (sound && (before == null || w.seen > before.seen)) {
                    if (m.like.isEmpty()) {
                        val part = File(d, "${w.id}.part")
                        part.writeBytes(Base64.getDecoder().decode(m.jpeg))
                        check(part.renameTo(File(d, "${w.id}.jpg"))) { "could not rename" }
                    }
                    synchronized(this) {
                        if (before != null && before.id != w.id) drop(d, before.id)
                        walls.remove(w.id)
                        walls[w.id] = w
                        while (walls.size > MAX_WALLS) drop(d, walls.keys.first())
                        File(d, INDEX).writeText(json())
                    }
                    _version.value++
                }
            }.onFailure { Log.w(TAG, "wall not kept: ${it.message}") }
            done()
        }
    }

    // shortcut: a wall dropped takes its photo with it, and the walls wearing it go bare until seen again; count the wearers if that shows.
    private fun drop(d: File, id: String) {
        walls.remove(id)
        File(d, "$id.jpg").delete()
    }

    private fun json(): String = JSONArray(walls.values.map { w ->
        JSONObject().put("id", w.id).put("lat", w.lat).put("lon", w.lon).put("hd", w.facing.toDouble()).put("w", w.widthM.toDouble()).put("h", w.heightM.toDouble()).put("q", w.seen).apply { if (w.tex.isNotEmpty()) put("tex", w.tex) }
    }).toString()

    /** What the page asks for under walls/: the list, or one wall's photo; null for anything else. */
    fun open(context: Context, name: String): Pair<String, java.io.InputStream>? {
        val d = load(context)
        if (name == INDEX) return "application/json" to synchronized(this) { json() }.byteInputStream()
        val id = name.removeSuffix(".jpg")
        if (!name.endsWith(".jpg") || !safe(id)) return null
        return File(d, name).takeIf { it.exists() }?.let { "image/jpeg" to it.inputStream() }
    }
}
