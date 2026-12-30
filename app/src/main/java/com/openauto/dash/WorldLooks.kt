package com.openauto.dash

import android.content.Context
import android.util.Log
import com.openauto.dash.link.LookSpot
import com.openauto.dash.link.PropSpot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/**
 * A list the phone holds and sends the car a part at a time, kept in the phone's order as lines of a file, so the car
 * only ever asks for those after the ones it has. [blank] stands for a part's line that was not sound: the count must
 * stay the phone's.
 */
internal class PhoneList(private val name: String, private val blank: String) {
    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    private val lines = ArrayList<String>()

    private val _version = MutableStateFlow(0)
    /** Goes up as parts come, for the page to look again. */
    val version: StateFlow<Int> = _version

    @Synchronized
    private fun load(context: Context) {
        if (file != null) return
        val f = File(context.applicationContext.filesDir, name)
        runCatching { f.takeIf { it.exists() }?.readLines()?.filterTo(lines) { it.isNotBlank() } }.onFailure { Log.w(name, "not read: ${it.message}") }
        file = f
    }

    /** How many the car holds, told to [then] off the caller's thread: what it asks the phone to send after. */
    fun have(context: Context, then: (Int) -> Unit) {
        val app = context.applicationContext
        io.execute { load(app); then(synchronized(this) { lines.size }) }
    }

    /** A part starting at the phone's place [from]; each of [part] a line, or null when it was not sound. */
    fun receive(context: Context, from: Int, part: List<String?>) {
        val app = context.applicationContext
        io.execute {
            runCatching {
                load(app)
                synchronized(this) {
                    val how = fits(from, lines.size)
                    if (how < 0 || part.isEmpty()) return@execute
                    // From its first: the phone's list is not the one held (another phone, or its own started again).
                    if (how > 0) lines.clear()
                    val new = part.take(MAX - lines.size).map { it ?: blank }
                    if (new.isEmpty()) return@execute
                    file?.let { keep(it, new, after = lines.isNotEmpty()) }
                    lines += new
                }
                _version.value++
            }.onFailure { Log.w(name, "not kept: ${it.message}") }
        }
    }

    /** The sound lines, each split at its commas. */
    fun all(context: Context): List<List<String>> {
        load(context)
        return synchronized(this) { lines.toList() }.filter { it != blank }.map { it.split(',') }
    }

    companion object {
        /** As many as the phone keeps (StreetProps.MAX_SEEN there). */
        private const val MAX = 60_000

        /** Writes [new] after what [file] holds, or in its place: a part comes every few seconds, and the whole is over a megabyte. */
        internal fun keep(file: File, new: List<String>, after: Boolean) =
            if (after) file.appendText(new.joinToString("") { "\n$it" }) else file.writeText(new.joinToString("\n"))

        /** What to do with a part starting at the phone's place [from] when [held] are kept: 0 take it after them, 1 start again with it, -1 leave it. */
        internal fun fits(from: Int, held: Int): Int = if (from == held) 0 else if (from == 0) 1 else -1
    }
}

private val COLOUR = Regex("#[0-9a-fA-F]{6}")
private fun placed(lat: Double, lon: Double) = lat in -85.0..85.0 && lon in -180.0..180.0
private fun word(s: String) = s.takeIf { w -> w.length in 1..12 && w.all { it in 'a'..'z' || it == '_' } }

/**
 * What the streets driven look like, as the phone's Road watch had them described ([com.openauto.dash.link.StreetLooksPart]):
 * kept on the unit for the World in 3D ([World3DTile]) to draw the houses about each spot in its walls' and roofs'
 * colours, its material and its windows' spacing.
 */
internal object WorldLooks {
    val list = PhoneList("world_looks.txt", "0,0,#000000,#000000,none,0")

    /** A spot as a line (lat, lon, walls, roof, material, windows' spacing, floors), or null when it is not sound: it becomes a file's line and a page's colour. */
    internal fun line(s: LookSpot): String? {
        val l = s.look
        if (!placed(s.lat, s.lon) || !COLOUR.matches(l.facade) || !COLOUR.matches(l.roof) || !l.bayM.isFinite()) return null
        val material = word(l.material) ?: return null
        return "${s.lat},${s.lon},${l.facade},${l.roof},$material,${l.bayM.coerceIn(0f, 12f)},${l.floors.coerceIn(0, 40)}"
    }

    /** The page's looks.json: each spot as [lat, lon, walls, roof, material, spacing, floors]; lines kept before floors were sent have none. */
    fun open(context: Context): java.io.InputStream = JSONArray(list.all(context).mapNotNull { p ->
        if (p.size !in 6..7) null else JSONArray().put(p[0].toDouble()).put(p[1].toDouble()).put(p[2]).put(p[3]).put(p[4]).put(p[5].toDouble()).put(p.getOrNull(6)?.toIntOrNull() ?: 0)
    }).toString().byteInputStream()
}

/**
 * The walls, fences, hedges and lamps Gemini saw along the streets driven, as the phone's Road watch placed them
 * ([com.openauto.dash.link.StreetPropsPart]): kept for the World in 3D to stand them by the road, and to tell a wall
 * from a hedge where the laser survey only measured a height.
 */
internal object WorldProps {
    val list = PhoneList("world_props.txt", "none,0,0,0,0,0")

    /** A prop as a line (kind, lat, lon, heading, length, colour), or null when it is not sound. */
    internal fun line(p: PropSpot): String? {
        if (!placed(p.lat, p.lon) || !p.turnDeg.isFinite() || !p.lenM.isFinite()) return null
        val kind = word(p.kind) ?: return null
        return "$kind,${p.lat},${p.lon},${p.turnDeg},${p.lenM.coerceIn(0.0, 60.0)},${p.colour and 0xFFFFFF}"
    }

    /** Whether a line's place is within some [NEAR_DEG] of the car's, [at]; all are when it is not known. */
    internal fun near(p: List<String>, at: Pair<Double, Double>?): Boolean {
        if (at == null) return true
        val lat = p.getOrNull(1)?.toDoubleOrNull() ?: return false
        val lon = p.getOrNull(2)?.toDoubleOrNull() ?: return false
        return abs(lat - at.first) < NEAR_DEG && abs(lon - at.second) * cos(Math.toRadians(at.first)) < NEAR_DEG
    }

    /** Some 5 km: well past what the page draws, and past [CELL_DEG], after which it asks again. */
    private const val NEAR_DEG = 0.045
    private const val CELL_DEG = 0.02

    /** The square of the map the car is in: the page asks for its props again in each. */
    fun cell(lat: Double, lon: Double): Pair<Int, Int> = floor(lat / CELL_DEG).toInt() to floor(lon / CELL_DEG).toInt()

    /** The page's props.json, those about the car ([at]): each as [kind, lat, lon, heading, length, colour]. */
    fun open(context: Context, at: Pair<Double, Double>?): java.io.InputStream = JSONArray(list.all(context).filter { near(it, at) }.mapNotNull { p ->
        if (p.size != 6) null else JSONArray().put(p[0]).put(p[1].toDouble()).put(p[2].toDouble()).put(p[3].toDouble()).put(p[4].toDouble()).put(p[5].toInt())
    }).toString().byteInputStream()
}
