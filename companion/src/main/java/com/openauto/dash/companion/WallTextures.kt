package com.openauto.dash.companion

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.util.Log
import com.openauto.dash.link.LinkCodec
import com.openauto.dash.link.WallTexture
import com.openauto.dash.link.WallTextureAck
import com.openauto.dash.roadwatch.WallPhoto
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.Executors

/**
 * The walls Road watch's camera sees, for the car's World in 3D ([WallTexture]): each is photographed once, and again
 * only when seen a fifth wider, on this drive or a later one. Kept on the phone until the car has it, then only how
 * wide it was seen is remembered, so it is never made or sent twice.
 */
internal object WallTextures {
    private const val TAG = "WallTextures"
    private const val PREFS = "wall_textures"
    /** At most one wall in this long: the frame has other work. */
    private const val EVERY_MS = 300L
    /** The car's answer is waited for this long before the wall is sent again. */
    private const val ANSWER_MS = 8_000L
    /** Walls kept for a car that is not there; the oldest go first. */
    private const val MAX_WAITING = 400
    /** A photo with more of it green than this is a hedge or a tree, not a wall. */
    private const val MAX_GREEN = 0.42f

    private var dir: File? = null
    private var widths: SharedPreferences? = null
    private val io = Executors.newSingleThreadExecutor()
    private var tookAt = 0L
    @Volatile private var sentAt = 0L
    @Volatile private var sending: String? = null

    @Synchronized
    fun load(context: Context) {
        if (dir != null) return
        val app = context.applicationContext
        widths = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        dir = File(app.filesDir, "wall_textures").apply { mkdirs() }
    }

    private fun key(id: Long, wall: Int) = "${java.lang.Long.toHexString(id)}_$wall"

    /** Whether wall [wall] of building [id], [wide] pixels in the picture, is worth a photo now. */
    @Synchronized
    fun wanted(id: Long, wall: Int, wide: Int, now: Long): Boolean =
        now - tookAt >= EVERY_MS && wide > (widths?.getInt(key(id, wall), 0) ?: Int.MAX_VALUE) * 1.2f

    /** Keeps the photo [pixels] of the wall at [place] for the car. */
    @Synchronized
    fun keep(id: Long, wall: Int, wide: Int, place: WallPhoto.Place, pixels: IntArray, now: Long) {
        val d = dir ?: return
        val name = key(id, wall)
        tookAt = now
        widths?.edit()?.putInt(name, wide)?.apply()
        io.execute {
            runCatching {
                if (green(pixels) > MAX_GREEN) return@execute
                val photo = Bitmap.createBitmap(pixels, WallPhoto.TEXTURE, WallPhoto.TEXTURE, Bitmap.Config.ARGB_8888)
                val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 86, it) }.toByteArray()
                photo.recycle()
                val message = WallTexture(name, place.lat, place.lon, place.facingDeg, place.widthM, place.heightM, wide, Base64.getEncoder().encodeToString(jpeg))
                File(d, name).writeBytes(LinkCodec.encode(message))
                val waiting = d.listFiles().orEmpty()
                if (waiting.size > MAX_WAITING) waiting.sortedBy { it.lastModified() }.take(waiting.size - MAX_WAITING).forEach { it.delete() }
            }.onFailure { Log.w(TAG, "wall not kept: ${it.message}") }
        }
    }

    /** The share of [pixels] that is leaves. */
    internal fun green(pixels: IntArray): Float {
        var n = 0
        for (p in pixels) {
            val r = p shr 16 and 255
            val g = p shr 8 and 255
            val b = p and 255
            if (g > r * 1.09f && g > b * 1.12f) n++
        }
        return n.toFloat() / pixels.size.coerceAtLeast(1)
    }

    /** Sends the next wall waiting, one at a time; called while the car is linked. */
    fun send(now: Long) {
        val d = dir ?: return
        if (sending != null && now - sentAt < ANSWER_MS) return
        sentAt = now
        sending = ""
        io.execute {
            val next = d.listFiles().orEmpty().minByOrNull { it.lastModified() }
            val message = next?.let { f -> runCatching { LinkCodec.decode(f.readBytes()) }.getOrNull() as? WallTexture }
            // One that can't be read again is no use.
            if (next != null && message == null) next.delete()
            sending = message?.id
            if (message != null) LinkServer.send(message)
        }
    }

    fun acked(ack: WallTextureAck) {
        val d = dir ?: return
        io.execute {
            // The name is this phone's own, not a path.
            if (ack.id == sending) {
                File(d, ack.id).delete()
                sending = null
            }
        }
    }
}
