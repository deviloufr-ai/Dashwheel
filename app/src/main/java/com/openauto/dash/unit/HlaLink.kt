package com.openauto.dash.unit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.openauto.dash.BuildConfig
import com.openauto.dash.Cap
import com.openauto.dash.DockShell
import com.openauto.dash.KeySource
import com.openauto.dash.McuReader
import com.openauto.dash.SysProps
import com.openauto.dash.UnitKeyPress
import com.openauto.dash.UnitPlatform
import com.openauto.dash.VehicleBusSource
import com.openauto.dash.vehicle.K
import com.openauto.dash.vehicle.Publisher
import com.openauto.unitproto.hla.HlaProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader

/*
 * The Audi HLA units ([HlaProtocol]): the CAN decoder's packets, read where they are. While the stock launcher
 * (AudiLauncher) runs it holds the MCU's port and logs every packet, so they are read from its log; while it
 * doesn't, from the port itself, which the MCU writes to unasked. Never both: two readers on one tty would each
 * get part of its bytes. [HlaBus] and [HlaKeys] share the one reader.
 */
internal object HlaLink {
    private const val TAG = "HlaLink"
    /** How often to look whether the stock launcher started or stopped. */
    private const val WATCH_MS = 2_000L
    private const val RETRY_MS = 5_000L

    enum class Mode { OFF, PORT, LOG, NONE }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _mode = MutableStateFlow(Mode.OFF)
    /** Where the packets come from now; NONE when neither the port nor the log can be read. */
    val mode: StateFlow<Mode> = _mode

    /** Live packets; [history] true for those read back from the log's past (state, not presses). */
    private val users = java.util.concurrent.CopyOnWriteArrayList<(HlaProtocol.Packet, Boolean) -> Unit>()
    private val accOn = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private var job: Job? = null
    private var app: Context? = null
    @Volatile private var port: FileInputStream? = null
    @Volatile private var log: Process? = null

    /** Debug builds may read a recording instead of the port (setprop debug.dashwheel.hla.port <file>). */
    private val portPath: String
        get() = SysProps.getOrNull("debug.dashwheel.hla.port")?.takeIf { BuildConfig.DEBUG && it.isNotBlank() } ?: HlaProtocol.PORT

    @Synchronized
    fun add(context: Context, onPacket: (HlaProtocol.Packet, Boolean) -> Unit, onAccOn: (() -> Unit)? = null) {
        users += onPacket
        onAccOn?.let { accOn += it }
        app = context.applicationContext
        if (job == null) job = scope.launch { run() }
    }

    @Synchronized
    fun remove(onPacket: (HlaProtocol.Packet, Boolean) -> Unit, onAccOn: (() -> Unit)? = null) {
        users -= onPacket
        onAccOn?.let { accOn -= it }
        if (users.isEmpty()) {
            job?.cancel()
            job = null
            closeAll()
            _mode.value = Mode.OFF
        }
    }

    private fun closeAll() {
        runCatching { port?.close() }
        port = null
        log?.destroy()
        log = null
    }

    private suspend fun run() {
        while (currentCoroutineContextActive()) {
            val launcher = launcherRunning()
            val read = if (launcher) readLog() else readPort()
            if (!read) {
                _mode.value = Mode.NONE
                delay(RETRY_MS)
            }
        }
    }

    private suspend fun currentCoroutineContextActive() = kotlin.coroutines.coroutineContext.isActive

    private fun deliver(p: HlaProtocol.Packet, history: Boolean) {
        for (u in users) runCatching { u(p, history) }.onFailure { Log.w(TAG, "packet handler", it) }
    }

    /**
     * Whether the stock launcher's process is alive: then it holds the port. Read from /proc, which this
     * unit's Android 9 doesn't hide from apps.
     */
    private fun launcherRunning(): Boolean {
        val procs = File("/proc").listFiles { f -> f.name.all(Char::isDigit) } ?: return false
        return procs.any { p ->
            runCatching { File(p, "cmdline").readBytes() }.getOrNull()
                ?.let { b -> String(b, 0, b.indexOf(0).takeIf { it >= 0 } ?: b.size) == HlaProtocol.LAUNCHER_PACKAGE } == true
        }
    }

    /** The port, until the stock launcher starts or the port fails; false when it could not be opened. */
    private suspend fun readPort(): Boolean {
        val path = portPath
        val input = runCatching { FileInputStream(path) }.onFailure { Log.w(TAG, "can't open $path", it) }.getOrNull() ?: return false
        port = input
        _mode.value = Mode.PORT
        Log.i(TAG, "reading $path")
        UnitPlatform.markUsed(Cap.VEHICLE_BUS)
        val stream = HlaProtocol.Stream()
        // The read blocks: the stock launcher starting is noticed beside it, and closing the port ends the read.
        val watch = scope.launch {
            while (isActive) {
                delay(WATCH_MS)
                if (launcherRunning()) { Log.i(TAG, "the stock launcher started: leaving the port to it"); runCatching { input.close() }; break }
            }
        }
        val replay = path != HlaProtocol.PORT
        try {
            val buf = ByteArray(512)
            while (currentCoroutineContextActive()) {
                val n = input.read(buf)
                // A recording plays again from its start, as a port would keep talking.
                if (n < 0) { if (replay) { delay(RETRY_MS); input.channel.position(0) } else break; continue }
                for (p in stream.feed(buf, 0, n)) deliver(p, false)
            }
        } catch (e: java.io.IOException) {
            Log.i(TAG, "port closed: ${e.message}")
        } finally {
            watch.cancel()
            runCatching { input.close() }
            port = null
        }
        return true
    }

    /**
     * The stock launcher's log, until it stops: what is still in the log first (for the doors' state), then live.
     * Reading another app's log takes READ_LOGS, granted through the shell once; false without it.
     */
    private suspend fun readLog(): Boolean {
        val context = app ?: return false
        if (!logAccess(context)) return false
        _mode.value = Mode.LOG
        Log.i(TAG, "reading the stock launcher's log")
        UnitPlatform.markUsed(Cap.VEHICLE_BUS)
        val filter = "--regex=" + Regex.escape(HlaProtocol.LOG_MARK) + "|" + Regex.escape(HlaProtocol.LOG_ACC_ON)
        // The past, at once (logcat -d ends by itself).
        runCatching {
            val past = ProcessBuilder("logcat", "-d", "-v", "brief", filter).redirectErrorStream(true).start()
            past.inputStream.bufferedReader().useLines { lines -> lines.forEach { line(it, history = true) } }
        }
        val p = runCatching { ProcessBuilder("logcat", "-v", "brief", "-T", "1", filter).redirectErrorStream(true).start() }
            .onFailure { Log.w(TAG, "logcat", it) }.getOrNull() ?: return false
        log = p
        val watch = scope.launch {
            while (isActive) {
                delay(WATCH_MS)
                if (!launcherRunning()) { Log.i(TAG, "the stock launcher stopped: reading the port"); p.destroy(); break }
            }
        }
        try {
            BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                while (currentCoroutineContextActive()) line(r.readLine() ?: break, history = false)
            }
        } catch (e: java.io.IOException) {
            Log.i(TAG, "log closed: ${e.message}")
        } finally {
            watch.cancel()
            p.destroy()
            log = null
        }
        return true
    }

    private fun line(line: String, history: Boolean) {
        if (line.contains(HlaProtocol.LOG_ACC_ON)) {
            for (a in accOn) runCatching { a() }
            return
        }
        HlaProtocol.fromLog(line)?.let { deliver(it, history) }
    }

    private suspend fun logAccess(context: Context): Boolean {
        if (granted(context)) return true
        runCatching { DockShell.shell(context, "pm grant ${context.packageName} ${Manifest.permission.READ_LOGS}") }
            .onFailure { Log.w(TAG, "could not grant READ_LOGS", it) }
        return granted(context)
    }

    private fun granted(context: Context) =
        context.checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED
}

/** The HLA unit's car data: the doors and the headlights, and every packet raw for the Signal Finder. */
internal object HlaBus : VehicleBusSource {
    private val _listening = MutableStateFlow(false)
    override val listening: StateFlow<Boolean> = _listening
    /** The decoder says a value when it changes, not again: its doors stay true however long they don't move. */
    override val silenceMs: Long = 24 * 3_600_000L

    private var out: Publisher? = null
    private var raw: ((String, String) -> Unit)? = null
    private var lastDoors: McuReader.DoorState? = null
    private var lastLights: Boolean? = null

    private val onPacket: (HlaProtocol.Packet, Boolean) -> Unit = { p, _ -> packet(p) }
    private val onAccOn: () -> Unit = {
        // The ignition went off with a door open (the driver got out): its "closed" never came. Closed until told.
        out?.put(K.DOORS, McuReader.DoorState())
    }

    override fun start(context: Context, publisher: Publisher, raw: (key: String, value: String) -> Unit) {
        if (out != null) return
        out = publisher
        this.raw = raw
        HlaLink.add(context, onPacket, onAccOn)
        _listening.value = true
    }

    override fun stop() {
        HlaLink.remove(onPacket, onAccOn)
        out = null
        raw = null
        _listening.value = false
    }

    private fun packet(p: HlaProtocol.Packet) {
        val o = out ?: return
        raw?.invoke("hla:%02x".format(p.type), p.hex)
        HlaProtocol.doors(p)?.let { d ->
            UnitPlatform.markUsed(Cap.DOORS)
            val state = McuReader.DoorState(d.frontLeft, d.frontRight, d.rearLeft, d.rearRight, d.tailgate, d.bonnet)
            if (state != lastDoors) Log.i("HlaLink", "doors $state")
            lastDoors = state
            o.put(K.DOORS, state)
        }
        HlaProtocol.headlights(p)?.let { on ->
            UnitPlatform.markUsed(Cap.HEADLIGHTS)
            if (on != lastLights) Log.i("HlaLink", "headlights $on")
            lastLights = on
            o.put(K.HEADLIGHTS, on)
        }
    }
}

/** The steering wheel keys the decoder reports (2E 02: code, 1 down / 0 up / 2 held); learned like any unit key. */
internal object HlaKeys : KeySource {
    override val vendor = "hla"
    private val _listening = MutableStateFlow(false)
    override val listening: StateFlow<Boolean> = _listening
    private var onKey: ((UnitKeyPress) -> Unit)? = null
    /** The key held down now, or -1: a repeated "down" is the same press, and a lost "up" is made up for. */
    private var held = -1

    private val onPacket: (HlaProtocol.Packet, Boolean) -> Unit = { p, history -> if (!history) packet(p) }

    override fun start(context: Context, onKey: (UnitKeyPress) -> Unit) {
        if (this.onKey != null) return
        this.onKey = onKey
        HlaLink.add(context, onPacket)
        _listening.value = true
    }

    override fun stop() {
        HlaLink.remove(onPacket)
        onKey = null
        held = -1
        _listening.value = false
    }

    @Synchronized
    private fun packet(p: HlaProtocol.Packet) {
        val k = HlaProtocol.key(p) ?: return
        val send = onKey ?: return
        when (k.state) {
            1 -> {
                if (held == k.code) return
                if (held != -1) send(UnitKeyPress(held, false))
                held = k.code
                UnitPlatform.markUsed(Cap.UNIT_KEYS)
                Log.i("HlaLink", "key %02x down".format(k.code))
                send(UnitKeyPress(k.code, true))
            }
            0 -> {
                val code = if (held != -1) held else k.code
                held = -1
                send(UnitKeyPress(code, false))
            }
        }
    }

    override fun nameRes(code: Int): Int? = null
}
