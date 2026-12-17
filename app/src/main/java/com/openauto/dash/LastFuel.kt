package com.openauto.dash

import android.content.Context
import com.openauto.dash.vehicle.K
import com.openauto.dash.vehicle.Quality
import com.openauto.dash.vehicle.Sample
import com.openauto.dash.vehicle.Source
import com.openauto.dash.vehicle.SourceKind
import com.openauto.dash.vehicle.Vehicle
import com.openauto.dash.vehicle.usableLevelPct
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The car's last fuel level, kept on the bus for good (and across restarts) as an estimate below every car
 * source. The car says the level only on a change, and the car sources hold it [com.openauto.dash.vehicle.FUEL_HOLD_MS]: after a night
 * parked, or a cold boot, the gauge stayed empty until the level dropped a step, minutes into the drive.
 */
internal object LastFuel {
    const val SOURCE_ID = "remembered.fuel"
    private const val PREFS = "last_fuel"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    /** The level to keep from [sample], the resolved FUEL_LEVEL: a car's or an adapter's, never an estimate or the demo. */
    fun toKeep(sample: Sample<Double>?): Int? =
        sample?.takeIf { it.source.kind.rank in SourceKind.LEARNED.rank..SourceKind.OBD.rank && it.quality != Quality.ESTIMATED }
            ?.let(::usableLevelPct)?.takeIf { it > 0 }

    /** Starts once for the process. */
    fun start(context: Context) {
        if (started) return
        started = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val out = Vehicle.bus.register(Source(SOURCE_ID, SourceKind.COMPUTED, "Last fuel level"))
        fun put(pct: Int) = out.put(K.FUEL_LEVEL, pct.toDouble(), Quality.ESTIMATED, ttlMs = Long.MAX_VALUE)
        var saved = prefs.getInt("pct", -1)
        if (saved > 0) put(saved)
        scope.launch {
            Vehicle.bus.sample(K.FUEL_LEVEL).collect { s ->
                val pct = toKeep(s) ?: return@collect
                if (pct == saved) return@collect
                saved = pct
                put(pct)
                prefs.edit().putInt("pct", pct).apply()
            }
        }
    }
}
