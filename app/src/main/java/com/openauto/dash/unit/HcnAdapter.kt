package com.openauto.dash.unit

import com.openauto.dash.readable
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.openauto.dash.CameraControl
import com.openauto.dash.Cap
import com.openauto.dash.CapClaim
import com.openauto.dash.DockShell
import com.openauto.dash.IgnitionEvent
import com.openauto.dash.IgnitionSource
import com.openauto.dash.KeySource
import com.openauto.dash.LauncherTakeover
import com.openauto.dash.McuReader
import com.openauto.dash.MediaBridge
import com.openauto.dash.PhoneBridge
import com.openauto.dash.PopupTakeover
import com.openauto.dash.PrivilegedShell
import com.openauto.dash.SignalCatalogue
import com.openauto.dash.SleepSurvival
import com.openauto.dash.SysProps
import com.openauto.dash.UnitAdapter
import com.openauto.dash.UnitCaps
import com.openauto.dash.UnitPlatform
import com.openauto.dash.UnitSignals
import com.openauto.dash.VehicleBusSource
import com.openauto.dash.VolumeControl
import com.openauto.dash.unitBusOutsideTemp
import com.openauto.dash.vehicle.K
import com.openauto.dash.vehicle.Publisher
import com.openauto.unitproto.AccBroadcasts
import com.openauto.unitproto.KeyBroadcasts
import com.openauto.unitproto.UnitFamily
import com.openauto.unitproto.hcn.HcnProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * The HCN firmware (Junsun and other units with the CarInfo app), as read
 * from that app for issue #96 ([HcnProtocol]): the doors it mirrors in
 * system properties, the ignition and the reverse wire its MCU service
 * broadcasts, the outside temperature the app broadcasts. Unconfirmed on a
 * unit. The rest is plain Android and the vendor broadcasts.
 */
internal class HcnAdapter(context: Context) : UnitAdapter {
    private val hasCarInfo = UnitPlatform.hasPackage(context.applicationContext, HcnProtocol.PACKAGE_CAN)

    override val family = UnitFamily.HCN
    override val ignition: IgnitionSource = HcnIgnition
    override val bus: VehicleBusSource = HcnBus
    override val keys: KeySource = KeyBroadcastSource
    override val phone: PhoneBridge? = null
    override val media: MediaBridge? = null
    override val volume: VolumeControl? = null
    override val launcher: LauncherTakeover? = null
    override val popups: PopupTakeover? = null
    override val survival: SleepSurvival? = null
    override val camera: CameraControl? = null

    override val caps: UnitCaps = UnitCaps(
        buildList {
            add(CapClaim(Cap.IGNITION))
            add(CapClaim(Cap.VEHICLE_BUS))
            add(CapClaim(Cap.REVERSE))
            add(CapClaim(Cap.UNIT_KEYS))
            if (hasCarInfo) { add(CapClaim(Cap.DOORS)); add(CapClaim(Cap.OUTSIDE_TEMP)) }
        }
    )

    override val catalogue = SignalCatalogue(
        broadcasts = HcnProtocol.BROADCASTS + AccBroadcasts.ALL + KeyBroadcasts.ACTIONS,
        propPrefixes = setOf(HcnProtocol.PROP_CERTIFICATE),
        // The CarInfo app writes the speed and gear there on units whose firmware is "certified".
        settingsSystem = true
    )

    override val vendorPackages: Set<String> = HcnProtocol.PACKAGES
}

/** The MCU service's ACC broadcast, and the vendor ones every family gets; nothing to read in between. */
internal object HcnIgnition : IgnitionSource {
    override fun read(): Boolean? = null
    override val actions: Set<String> = AccBroadcasts.ALL + HcnProtocol.ACTION_ACC
    override fun decode(intent: Intent): IgnitionEvent? = when {
        intent.action == HcnProtocol.ACTION_ACC -> {
            if (!intent.hasExtra(HcnProtocol.EXTRA_ACC)) null
            else if (intent.getBooleanExtra(HcnProtocol.EXTRA_ACC, false)) IgnitionEvent.ON else IgnitionEvent.OFF
        }
        else -> AccBroadcastIgnition.decode(intent)
    }
}

/**
 * The doors from the properties the CarInfo app sets on every door frame,
 * read a few times a second and put each time (the bus takes an unchanged
 * value for no change); the reverse wire from the MCU's broadcast; the
 * outside temperature from the app's. The properties stay put while nothing
 * happens, so the source is never counted as gone for being quiet.
 */
internal object HcnBus : VehicleBusSource {
    private const val TAG = "HcnBus"
    private const val POLL_MS = 300L
    /** A shell round trip a poll is enough: a door is not opened three times a second. */
    private const val SHELL_POLL_MS = 1_000L
    /** The shell answering nothing: every 5 s after a minute of it, every 30 s after five. */
    private const val SHELL_BACK_OFF_AFTER_MS = 60_000L
    private const val SHELL_BACK_OFF_MS = 5_000L
    private const val SHELL_SLOW_AFTER_MS = 5 * 60_000L
    private const val SHELL_SLOW_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _listening = MutableStateFlow(false)
    override val listening: StateFlow<Boolean> = _listening
    override val silenceMs: Long = 24 * 3_600_000L

    private var out: Publisher? = null
    private var job: Job? = null
    private var app: Context? = null
    private var logJob: Job? = null
    @Volatile private var logcat: Process? = null
    /** The properties give the doors: the log's are then left alone. */
    @Volatile private var propsSpeak = false
    private const val LOG_RETRY_MS = 60_000L

    override fun start(context: Context, publisher: Publisher, raw: (String, String) -> Unit) {
        if (out != null) return
        out = publisher
        val filter = IntentFilter().apply {
            addAction(HcnProtocol.ACTION_REVERSE)
            addAction(HcnProtocol.ACTION_OUTSIDE_TEMP)
        }
        val app = context.applicationContext
        this.app = app
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        _listening.value = true
        if (UnitPlatform.hasPackage(app, HcnProtocol.PACKAGE_CAN)) logJob = scope.launch(Dispatchers.IO) { readLog(app, publisher, raw) }
        job = scope.launch {
            var seen = false
            var path: String? = null
            // When the shell started answering nothing: with no CarInfo app it never will, and a fork a second for the life of
            // the process is not worth it, so the shell is asked less and less often until a value shows.
            var shellQuietSince = 0L
            while (isActive) {
                var doors = HcnProtocol.doors(SysProps::getOrNull)
                var viaShell = false
                var shellAsked = false
                if (doors == null && PrivilegedShell.access.value.shell && DockShell.unattended(app)) {
                    val props = shellProps(app)
                    doors = HcnProtocol.doors { props[it]?.takeIf(String::isNotBlank) }
                    viaShell = doors != null
                    shellAsked = true
                }
                propsSpeak = doors != null
                val now = if (doors == null) "neither" else if (viaShell) "shell" else "direct"
                if (now != path) {
                    path = now
                    Log.i(TAG, "door properties: $now (direct read, else the privileged shell)")
                }
                if (doors != null) {
                    if (!seen) {
                        seen = true
                        Log.i(TAG, "the CarInfo app mirrors the doors: $doors")
                        UnitPlatform.markUsed(Cap.VEHICLE_BUS)
                        UnitPlatform.markUsed(Cap.DOORS)
                    }
                    publisher.put(K.DOORS, McuReader.DoorState(doors[0], doors[1], doors[2], doors[3], doors[4]))
                }
                val wait = when {
                    doors != null -> { shellQuietSince = 0L; if (viaShell) SHELL_POLL_MS else POLL_MS }
                    !shellAsked -> POLL_MS
                    else -> {
                        val now = SystemClock.elapsedRealtime()
                        if (shellQuietSince == 0L) shellQuietSince = now
                        val quiet = now - shellQuietSince
                        if (quiet < SHELL_BACK_OFF_AFTER_MS) SHELL_POLL_MS else if (quiet < SHELL_SLOW_AFTER_MS) SHELL_BACK_OFF_MS else SHELL_SLOW_MS
                    }
                }
                delay(wait)
            }
        }
    }

    /**
     * The door properties through the privileged shell, one `getprop` a poll: on Android 12 and later a vendor
     * property SELinux keeps from apps reads as unset in the app itself, while root, Shizuku and ADB see it.
     */
    private suspend fun shellProps(context: Context): Map<String, String> =
        runCatching { DockShell.shell(context, "getprop | grep -F persist.vendor.cem.cardoor") }
            .getOrDefault("").lines()
            .mapNotNull { line -> PROP_LINE.find(line)?.let { it.groupValues[1] to it.groupValues[2] } }
            .toMap()

    /**
     * The canbox's frames from the CarInfo app's own log (#231): its CAN service logs each one, and READ_LOGS
     * (granted once through the shell, or by adb) reads them without root. The doors of a HiWorld box whose
     * decoder leaves the properties empty, and every frame raw for the Signal Finder (hcn:can:<command>).
     * shortcut: the radar, the steering angle and the trip computer are only shown raw, to decode once a second car confirms them.
     */
    private suspend fun readLog(context: Context, publisher: Publisher, raw: (String, String) -> Unit) {
        var seen = false
        while (kotlin.coroutines.coroutineContext.isActive) {
            val allowed = HlaLink.granted(context) ||
                (PrivilegedShell.access.value.shell && DockShell.unattended(context) && HlaLink.logAccess(context))
            if (allowed) runCatching {
                // What is still in the log first (the doors as they stand), then live until the log closes.
                for (span in listOf(listOf("-d"), listOf("-T", "1"))) {
                    val p = ProcessBuilder(listOf("logcat", "-v", "brief") + span + listOf("-s", HcnProtocol.LOG_TAG + ":V"))
                        .redirectErrorStream(true).start()
                    logcat = p
                    p.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            val frame = HcnProtocol.frameFromLog(line) ?: continue
                            if (!seen) {
                                seen = true
                                Log.i(TAG, "the CarInfo app logs the canbox's frames: read from its log")
                                UnitPlatform.markUsed(Cap.VEHICLE_BUS)
                            }
                            raw("hcn:can:%02x".format(frame.command), frame.hex)
                            val doors = HcnProtocol.doors(frame)
                            if (doors != null && !propsSpeak) {
                                UnitPlatform.markUsed(Cap.DOORS)
                                publisher.put(K.DOORS, McuReader.DoorState(doors[0], doors[1], doors[2], doors[3], doors[4]))
                            }
                        }
                    }
                }
            }.onFailure { Log.i(TAG, "log closed: ${it.message}") }
            delay(LOG_RETRY_MS)
        }
    }

    private val PROP_LINE = Regex("""^\[([^\]]+)]: \[(.*)]$""")

    override fun stop() {
        job?.cancel()
        job = null
        logJob?.cancel()
        logJob = null
        // A read of the log only ends with its process.
        logcat?.destroy()
        logcat = null
        propsSpeak = false
        // Cleared so a later start registers and polls again rather than returning at once.
        app?.let { runCatching { it.unregisterReceiver(receiver) } }
        app = null
        out = null
        _listening.value = false
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!intent.readable()) return
            val o = out ?: return
            when (intent.action) {
                HcnProtocol.ACTION_REVERSE -> if (intent.hasExtra(HcnProtocol.EXTRA_REVERSE)) {
                    UnitPlatform.markUsed(Cap.REVERSE)
                    o.put(K.REVERSE, intent.getBooleanExtra(HcnProtocol.EXTRA_REVERSE, false))
                }
                HcnProtocol.ACTION_OUTSIDE_TEMP -> {
                    val c = UnitSignals.parseOutsideTemp(intent.getStringExtra(HcnProtocol.EXTRA_OUTSIDE_TEMP))
                    if (c != null) UnitPlatform.markUsed(Cap.OUTSIDE_TEMP)
                    unitBusOutsideTemp(o, c)
                }
            }
        }
    }
}
