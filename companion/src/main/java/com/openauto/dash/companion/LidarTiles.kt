package com.openauto.dash.companion

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.openauto.dash.roadwatch.Lidar
import com.openauto.dash.roadwatch.Props
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/**
 * The trees, needle trees, utility poles, hedges, garden walls and shrubs France's laser survey (IGN LiDAR HD, open
 * licence, no key) measured about the car, for Road watch's 3D views: asked a square of the web map's zoom 17 at a time
 * (some 200 m across, its two pictures some 145 kB), read on the phone ([Lidar.find]) and only what was found kept, the
 * survey's squares for a year and those it has not reached for a month. Where it has a square, its trees and hedges
 * stand in for OpenStreetMap's ([StreetProps.around]), and its buildings are as tall as it measured them ([roofAt]).
 */
internal object LidarTiles {
    private val squares = HashMap<Long, List<Props.Point>>()
    /** How tall the buildings of each square stand ([Lidar.roofs]); none for a square with no building. */
    private val roofs = HashMap<Long, ByteArray>()
    private val asking = HashSet<Long>()
    private var failedAt = -FAILED_WAIT_MS
    private var dir: File? = null
    private val worker = Executors.newSingleThreadExecutor()

    @Synchronized
    private fun load(context: Context) {
        if (dir == null) dir = File(context.applicationContext.filesDir, "lidar_props").apply { mkdirs() }
    }

    /** The squares about ([lat], [lon]): from the phone's own copy, or asked of IGN, one at a time. Bumps [StreetProps.version] when one comes. */
    fun need(context: Context, lat: Double, lon: Double) {
        load(context)
        StreetProps.load(context)
        val (x, y) = tile(lat, lon)
        for (dy in -1..1) for (dx in -1..1) {
            val key = key(x + dx, y + dy)
            synchronized(this) {
                if (key in squares || key in asking) return@synchronized
                if (SystemClock.elapsedRealtime() - failedAt < FAILED_WAIT_MS) return
                asking += key
                worker.execute { fetch(x + dx, y + dy, key) }
            }
        }
    }

    /** Whether the survey's square under ([lat], [lon]) is on the phone and measured: there its props stand in for the map's. */
    @Synchronized
    fun covers(lat: Double, lon: Double): Boolean = tile(lat, lon).let { (x, y) -> squares[key(x, y)]?.isNotEmpty() == true }

    /** What the survey found within [radiusM] of ([lat], [lon]), in the squares on the phone. */
    @Synchronized
    fun around(lat: Double, lon: Double, radiusM: Double): List<Props.Point> {
        val (x, y) = tile(lat, lon)
        return (-1..1).flatMap { dy -> (-1..1).flatMap { dx -> squares[key(x + dx, y + dy)].orEmpty() } }
            .filter { StreetGeo.metres(lat, lon, it.lat, it.lon) < radiusM }
    }

    /**
     * How tall the survey measured the building at ([lat], [lon]), in metres; null where its square is not on the
     * phone, the survey has not been there, or it saw no building at that very place.
     */
    @Synchronized
    fun roofAt(lat: Double, lon: Double): Float? {
        val n = (1 shl ZOOM).toDouble()
        val r = Math.toRadians(lat)
        val fx = (lon + 180) / 360 * n; val fy = (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n
        val grid = roofs[key(floor(fx).toInt(), floor(fy).toInt())] ?: return null
        val side = PX / Lidar.ROOF_BLOCK
        val half = grid[((fy - floor(fy)) * side).toInt().coerceIn(0, side - 1) * side + ((fx - floor(fx)) * side).toInt().coerceIn(0, side - 1)].toInt() and 0xFF
        return if (half == 0) null else half / 2f
    }

    private fun fetch(x: Int, y: Int, key: Long) {
        // The copies made before the buildings' heights were kept ("x-y.txt") are measured again.
        val file = File(dir, "$x-$y.v2.txt")
        var grid: ByteArray? = null
        val points = runCatching {
            val kept = file.takeIf { it.exists() }?.let { f ->
                val text = f.readText()
                val age = System.currentTimeMillis() - f.lastModified()
                if (text.startsWith(NONE) && age > NONE_KEEP_MS || age > KEEP_MS) null else text
            }
            (kept ?: measure(x, y).also { file.writeText(it); File(dir, "$x-$y.txt").delete() }).lineSequence().filter { it.isNotBlank() && it != NONE }.mapNotNull { line ->
                val p = line.split(',')
                if (p[0] == ROOFS) { grid = android.util.Base64.decode(p[1], android.util.Base64.NO_WRAP); return@mapNotNull null }
                Props.Point(p[0], p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), 0, p[5].toDouble())
            }.toList()
        }.getOrNull()
        synchronized(this) {
            asking -= key
            if (points == null) failedAt = SystemClock.elapsedRealtime() else { squares[key] = points; grid?.let { roofs[key] = it } }
        }
        // The poles go on to the car's World in 3D with what Gemini saw: its own copy of the survey is too coarse to hold one.
        points?.filter { it.kind == Props.UTILITY_POLE }?.takeIf { it.isNotEmpty() }?.let(StreetProps::seen)
        if (!points.isNullOrEmpty() || (points != null && grid != null)) StreetProps.changed()
    }

    /** The square's two pictures asked of IGN and read: one line a prop (kind, lat, lon, turn, length, height), or [NONE]. */
    private fun measure(x: Int, y: Int): String {
        val heights = picture(x, y, HEIGHTS, "hypso_mnh")
        val classes = picture(x, y, CLASSES, "cartes-classes")
        if (heights.all { it ushr 24 == 0 }) return NONE + "\n"
        val h = FloatArray(PX * PX) { Lidar.height(heights[it]) }
        val c = ByteArray(PX * PX) { Lidar.cls(classes[it]) }
        val north = lat(y + 0.5)
        val res = (2 * PI * EARTH_M / (1 shl ZOOM) * cos(Math.toRadians(north)) / PX).toFloat()
        val built = Lidar.roofs(h, c, PX)
        return Lidar.find(h, c, PX, res).joinToString("") { f ->
            val px = x + f.east / res / PX; val py = y - f.north / res / PX
            "${f.kind},${lat(py.toDouble())},${lon(px.toDouble())},${f.turnDeg},${f.lenM},${f.heightM}\n"
        } + if (built.any { it != 0.toByte() }) "$ROOFS,${android.util.Base64.encodeToString(built, android.util.Base64.NO_WRAP)}\n" else ""
    }

    private fun picture(x: Int, y: Int, layer: String, style: String): IntArray {
        val size = 2 * PI * EARTH_M / (1 shl ZOOM)
        val west = -PI * EARTH_M + x * size; val top = PI * EARTH_M - y * size
        val url = "$WMS?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=$layer&STYLES=$style&CRS=EPSG:3857" +
            "&BBOX=$west,${top - size},${west + size},$top&WIDTH=$PX&HEIGHT=$PX&FORMAT=image/png"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Dashwheel")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw java.io.IOException("HTTP ${connection.responseCode}")
            val bytes = connection.inputStream.use { it.readBytes() }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inPremultiplied = false })
                ?: throw java.io.IOException("not a picture")
            if (bitmap.width != PX || bitmap.height != PX) throw java.io.IOException("${bitmap.width}x${bitmap.height}")
            return IntArray(PX * PX).also { bitmap.getPixels(it, 0, PX, 0, 0, PX, PX); bitmap.recycle() }
        } finally {
            connection.disconnect()
        }
    }

    private fun tile(lat: Double, lon: Double): Pair<Int, Int> {
        val n = (1 shl ZOOM).toDouble()
        val r = Math.toRadians(lat)
        return floor((lon + 180) / 360 * n).toInt() to floor((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n).toInt()
    }

    private fun lon(x: Double) = x / (1 shl ZOOM) * 360 - 180
    private fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y / (1 shl ZOOM)))))
    private fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFF_FFFFL)

    private const val WMS = "https://data.geopf.fr/wms-r/wms"
    private const val HEIGHTS = "IGNF_LIDAR-HD_MNH_ELEVATION.ELEVATIONGRIDCOVERAGE.WGS84G"
    private const val CLASSES = "IGNF_LIDAR-HD_CLASS"
    private const val ZOOM = 17
    /** Pixels a side: some 0.4 m each in France, fine enough for a pole. */
    private const val PX = 512
    private const val EARTH_M = 6378137.0
    /** A square the survey has not reached yet. */
    private const val NONE = "none"
    /** The line of a square's copy that holds its buildings' heights. */
    private const val ROOFS = "roofs"
    private const val KEEP_MS = 365L * 24 * 3600 * 1000
    private const val NONE_KEEP_MS = 30L * 24 * 3600 * 1000
    private const val FAILED_WAIT_MS = 2 * 60_000L
}
