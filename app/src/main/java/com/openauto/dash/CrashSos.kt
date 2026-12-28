package com.openauto.dash

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.sqrt

/*
 * Crash SOS (Settings, Lab): a hard knock while the car was moving starts a
 * countdown over the whole screen. Left alone, the linked phone texts the
 * chosen favourite where the car is ([PhoneLink.sendText], as On my way
 * does). An aid only: it calls nobody and replaces no emergency service.
 */

/** What reads as a crash, pure so it's unit-tested. */
internal object CrashRule {
    /** The knock, gravity included: hard braking is 1 g, a pothole on a fixed unit 2 to 3. */
    const val KNOCK_G = 4f
    /** Slower than this, a knock is a door slammed or the unit tapped. */
    const val MOVING_KMH = 20f
    const val COUNTDOWN_S = 15

    fun isCrash(g: Float, speedKmh: Float): Boolean = g >= KNOCK_G && speedKmh >= MOVING_KMH

    /** Where the car is, as a link any phone opens. */
    fun place(lat: Double, lng: Double): String = String.format(Locale.US, "https://maps.google.com/?q=%.5f,%.5f", lat, lng)
}

internal object CrashSos : SensorEventListener {
    private val FILE = PrefFile("crash_sos")
    private val ON = FILE.bool("on", default = false)
    private val NUMBER = FILE.text("number")
    private val NAME = FILE.text("name")

    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    private val _contact = MutableStateFlow<String?>(null)
    /** The name of who is texted; null until one is chosen. */
    val contact: StateFlow<String?> = _contact
    private val _countdown = MutableStateFlow<Int?>(null)
    /** Seconds left before the text goes; null while nothing happened. */
    val countdown: StateFlow<Int?> = _countdown

    @Volatile private var loaded = false
    private var manager: SensorManager? = null
    private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running: Job? = null

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = FILE.open(context)
        _on.value = p[ON]
        _contact.value = p[NAME]
    }

    fun setOn(context: Context, value: Boolean) {
        _on.value = value
        FILE[context, ON] = value
    }

    /** The phone's next favourite with a number becomes the one texted. */
    fun nextContact(context: Context) {
        val all = OnMyWay.contacts(context)
        if (all.isEmpty()) return
        val now = FILE.open(context)[NUMBER]
        val next = all[(all.indexOfFirst { it.number == now } + 1) % all.size]
        FILE.edit(context) { put(NUMBER, next.number); put(NAME, next.name) }
        _contact.value = next.name
    }

    /** Listens for the knock while the launcher shows and the switch is on. */
    fun watch(context: Context) {
        app = context.applicationContext
        val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        // shortcut: a sensor that tops out under 4 g never sees a crash, check Sensor.maximumRange if a unit reports none.
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        manager = sm
        sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun unwatch() {
        manager?.unregisterListener(this)
        manager = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (running != null || DemoMode.isOn) return
        val (x, y, z) = event.values
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        // The last fix is from just before the knock: the speed the car was doing.
        val speedKmh = (LocationFeed.location.value?.speed ?: 0f) * 3.6f
        if (CrashRule.isCrash(g, speedKmh)) start()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun start() {
        val context = app ?: return
        running = scope.launch {
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
            try {
                for (left in CrashRule.COUNTDOWN_S downTo 1) {
                    _countdown.value = left
                    tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 400)
                    delay(1_000)
                }
                _countdown.value = null
                send(context)
            } finally {
                tone?.release()
                _countdown.value = null
                running = null
            }
        }
    }

    /** The driver is fine. */
    fun cancel() {
        running?.cancel()
    }

    private suspend fun send(context: Context) {
        val p = FILE.open(context)
        val number = p[NUMBER]
        val name = p[NAME].orEmpty()
        if (number == null) return HandsFree.say(context, R.string.crash_no_contact)
        val res = AppLanguage.wrap(context).resources
        val fix = LocationFeed.location.value
        val text = if (fix == null) res.getString(R.string.crash_text) else res.getString(R.string.crash_text_here, CrashRule.place(fix.latitude, fix.longitude))
        if (PhoneLink.sendText(number, text) == true) HandsFree.say(context, R.string.crash_sent, name)
        else HandsFree.say(context, R.string.crash_failed, name)
    }
}

/** Over everything while the countdown runs: what is about to happen, and one big button to stop it. */
@Composable
internal fun CrashSosOverlay() {
    val context = LocalContext.current
    CrashSos.load(context)
    val on by CrashSos.on.collectAsState()
    DisposableEffect(on) {
        if (on) CrashSos.watch(context)
        onDispose { CrashSos.unwatch() }
    }
    val left = CrashSos.countdown.collectAsState().value ?: return
    val contact by CrashSos.contact.collectAsState()
    Column(
        // Touches the button left alone stop here, not on the dashboard underneath.
        Modifier.fillMaxSize().background(Color(0xFFB3261E)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(R.string.crash_title), color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(left.toString(), color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.SemiBold)
        Text(
            contact?.let { stringResource(R.string.crash_will_text, it) } ?: stringResource(R.string.crash_no_contact),
            color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = CrashSos::cancel,
            modifier = Modifier.heightIn(min = DashSize.TouchDriving),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFB3261E))
        ) { Text(stringResource(R.string.crash_cancel), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 32.dp)) }
    }
}
