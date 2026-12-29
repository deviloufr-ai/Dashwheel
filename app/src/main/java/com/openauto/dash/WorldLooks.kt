package com.openauto.dash

import android.content.Context
import android.util.Log
import com.openauto.dash.link.LookSpot
import com.openauto.dash.link.StreetLooksPart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

/**
 * What the streets driven look like, as the phone's Road watch had them described ([StreetLooksPart]): kept on the
 * unit for the World in 3D ([World3DTile]) to draw the houses about each spot in its walls' and roofs' colours, its
 * material and its windows' spacing. The phone's list in the phone's order, so the car only ever asks for the rest.
 */
internal object WorldLooks {
    private const val TAG = "WorldLooks"
    private const val MAX_SPOTS = 20_000
    private val COLOUR = Regex("#[0-9a-fA-F]{6}")

    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    /** Each a line of [file]: lat, lon, walls, roof, material, windows' spacing. */
    private val spots = ArrayList<String>()

    private val _version = MutableStateFlow(0)
    /** Goes up as looks come, for the page to look again. */
    val version: StateFlow<Int> = _version

    @Synchronized
    private fun load(context: Context) {
        if (file != null) return
        val f = File(context.applicationContext.filesDir, "world_looks.txt")
        runCatching { f.takeIf { it.exists() }?.readLines()?.filterTo(spots) { it.isNotBlank() } }.onFailure { Log.w(TAG, "looks not read: ${it.message}") }
        file = f
    }

    /** How many the car holds, told to [then] off the caller's thread: what it asks the phone to send after. */
    fun have(context: Context, then: (Int) -> Unit) {
        val app = context.applicationContext
        io.execute { load(app); then(synchronized(this) { spots.size }) }
    }

    /** A spot as a line, or null when it is not sound: it becomes a file's line and a page's colour. */
    internal fun line(s: LookSpot): String? {
        val l = s.look
        if (s.lat !in -85.0..85.0 || s.lon !in -180.0..180.0 || !COLOUR.matches(l.facade) || !COLOUR.matches(l.roof) || !l.bayM.isFinite()) return null
        val material = l.material.takeIf { m -> m.length in 1..12 && m.all { it in 'a'..'z' } } ?: return null
        return "${s.lat},${s.lon},${l.facade},${l.roof},$material,${l.bayM.coerceIn(0f, 12f)}"
    }

    /** What to do with a part starting at the phone's spot [from] when [held] are kept: 0 take it after them, 1 start again with it, -1 leave it. */
    internal fun fits(from: Int, held: Int): Int = if (from == held) 0 else if (from == 0) 1 else -1

    fun receive(context: Context, m: StreetLooksPart) {
        val app = context.applicationContext
        io.execute {
            runCatching {
                load(app)
                synchronized(this) {
                    val how = fits(m.from, spots.size)
                    if (how < 0 || m.spots.isEmpty()) return@execute
                    // From its first: the phone's list is not the one held (another phone, or its own started again).
                    if (how > 0) spots.clear()
                    // A spot that is not sound keeps its place as an empty line's worth: the count must stay the phone's.
                    spots += m.spots.take(MAX_SPOTS - spots.size).map { line(it) ?: "0,0,#000000,#000000,none,0" }
                    file?.writeText(spots.joinToString("\n"))
                }
                _version.value++
            }.onFailure { Log.w(TAG, "looks not kept: ${it.message}") }
        }
    }

    /** The page's looks.json: each spot as [lat, lon, walls, roof, material, spacing]. */
    fun open(context: Context): java.io.InputStream {
        load(context)
        return JSONArray(synchronized(this) { spots.toList() }.mapNotNull { s ->
            val p = s.split(',')
            if (p.size != 6 || p[4] == "none") null else JSONArray().put(p[0].toDouble()).put(p[1].toDouble()).put(p[2]).put(p[3]).put(p[4]).put(p[5].toDouble())
        }).toString().byteInputStream()
    }
}
