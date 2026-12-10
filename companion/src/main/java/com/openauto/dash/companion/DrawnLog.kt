package com.openauto.dash.companion

import android.content.Context
import com.openauto.dash.roadwatch.RoadPicture
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What Road watch drew, one line a vehicle a frame (no picture, no place on Earth), to measure how steady the drawing
 * is on a real drive: the columns of the replay's things.csv, so clips/steady.py scores it as it scores a replay. One
 * file a Road watch run, named for when it started and how the far look ran ([farEvery]); the latest [KEEP] are kept,
 * and the clip server hands them out (/drawn).
 */
object DrawnLog {
    /** The far look on every frame beside the main one, rather than in its turn: to try on the road, set at /farlook. */
    @Volatile var farEvery = false
        private set

    private const val PREFS = "road_watch_dev"
    private const val KEY_FAR_EVERY = "far_every"
    private const val HEADER = "frame,time_s,speed_kmh,id,kind,x,z,lead,oncoming,turn"
    private const val KEEP = 10
    /** About an hour and a half of busy town: a run longer than that stops writing. */
    private const val MAX_BYTES = 60L * 1024 * 1024

    private val thread = Executors.newSingleThreadExecutor()
    private var out: java.io.Writer? = null
    private var written = 0L
    private var startedAt = 0L
    private var frame = 0L

    fun dir(context: Context): File = File(context.filesDir, "drawn")

    fun load(context: Context) {
        farEvery = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FAR_EVERY, false)
    }

    fun setFarEvery(context: Context, every: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_FAR_EVERY, every).apply()
        farEvery = every
    }

    /** The latest files, oldest first. */
    fun files(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && f.name.startsWith("drawn-") && f.name.endsWith(".csv") }?.sortedBy { it.name } ?: emptyList()

    /** A new run: its own file, the oldest beyond [KEEP] let go. */
    fun start(context: Context, now: Long) = thread.execute {
        runCatching {
            out?.close()
            val dir = dir(context).apply { mkdirs() }
            val name = "drawn-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + "-far" + (if (farEvery) "every" else "turns") + ".csv"
            out = File(dir, name).bufferedWriter().apply { write(HEADER); write("\n") }
            written = 0L
            startedAt = now
            frame = 0L
            files(context).dropLast(KEEP).forEach { it.delete() }
        }
    }

    /** One frame's drawn vehicles, [now] the frame's time (elapsed ms), [speedKmh] the car's. */
    fun frame(picture: RoadPicture, now: Long, speedKmh: Float?) {
        val rows = picture.things.filter { it.kind.vehicle }
        thread.execute {
            val w = out ?: return@execute
            val f = frame++
            if (written > MAX_BYTES) return@execute
            runCatching {
                val t = (now - startedAt) / 1000.0
                for (v in rows) {
                    val line = String.format(
                        Locale.ROOT, "%d,%.2f,%s,%d,%s,%.1f,%.1f,%d,%d,%.2f\n",
                        f, t, speedKmh?.let { "%.0f".format(Locale.ROOT, it) } ?: "", v.id, v.kind, v.x, v.z,
                        if (v.lead) 1 else 0, if (v.oncoming) 1 else 0, v.turn
                    )
                    w.write(line)
                    written += line.length
                }
            }
        }
    }

    fun stop() = thread.execute {
        runCatching { out?.close() }
        out = null
    }
}
