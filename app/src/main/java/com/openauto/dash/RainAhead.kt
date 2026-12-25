package com.openauto.dash

import android.content.Context
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okhttp3.Request
import org.json.JSONArray
import java.util.Locale

/*
 * Rain on the route being guided: the forecast (Open-Meteo, quarter hour by
 * quarter hour) is read at a point every [RainAheadRule.STEP_KM] along the
 * road ahead, for when the car gets there, and the first wet one is said
 * once per trip ("Rain in about 30 km"), with the weather warnings' switch.
 */

/** Pure, so it's unit-tested. */
internal object RainAheadRule {
    const val STEP_KM = 10
    /** Looked at this far ahead: the forecast asked for covers two hours. */
    const val POINTS = 8
    /** A quarter hour with less than this is drizzle nobody needs told about. */
    const val WET_MM = 0.2

    /**
     * How far the first rain is, in km; null when the road ahead stays dry, or it rains on the car already ([hereMm]).
     * [ahead] holds one row per point, [stepKm] apart: its rain per quarter hour from now.
     */
    fun firstRainKm(hereMm: Double, ahead: List<List<Double>>, stepKm: Int, speedKmh: Double): Int? {
        if (hereMm >= WET_MM) return null
        ahead.forEachIndexed { i, quarters ->
            val km = (i + 1) * stepKm
            val quarter = (km / speedKmh * 4).toInt()
            if ((quarters.getOrNull(quarter) ?: 0.0) >= WET_MM) return km
        }
        return null
    }
}

internal object RainAhead {
    private const val TAG = "RainAhead"
    private const val CHECK_MS = 15 * 60_000L

    /** Watches each guided trip until its rain is said. Runs until cancelled, on an IO thread ([WeatherAlerts]). */
    suspend fun follow(context: Context) {
        InAppNav.guidance.map { it?.destination }.distinctUntilChanged().collectLatest { destination ->
            if (destination == null) return@collectLatest
            while (!runCatching { check(context) }.onFailure { Log.w(TAG, "forecast unread: ${it.message}") }.getOrDefault(false)) delay(CHECK_MS)
        }
    }

    /** True once the rain ahead was said. */
    private fun check(context: Context): Boolean {
        val trip = InAppNav.guidance.value ?: return false
        val here = LocationFeed.location.value ?: return false
        if (!SpokenEvents.isOn(context, SpokenEvent.WEATHER)) return false
        val line = RouteProgress(trip.route.geometry?.let { Polyline.decode(it, 6) }?.takeIf { it.size >= 2 } ?: return false)
        val fromM = line.locate(here.latitude, here.longitude).alongM
        val count = minOf(RainAheadRule.POINTS, ((line.lengthM - fromM) / 1000 / RainAheadRule.STEP_KM).toInt())
        if (count == 0) return false
        val places = listOf(here.latitude to here.longitude) + (1..count).map { line.pointAt(fromM + it * RainAheadRule.STEP_KM * 1000.0) }
        val url = "https://api.open-meteo.com/v1/forecast?minutely_15=precipitation&forecast_minutely_15=8" +
            "&latitude=" + places.joinToString(",") { String.format(Locale.US, "%.3f", it.first) } +
            "&longitude=" + places.joinToString(",") { String.format(Locale.US, "%.3f", it.second) }
        val answer = Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            // Several places asked: one forecast each, in their order.
            JSONArray(r.body?.string().orEmpty())
        }
        val rain = (0 until answer.length()).map { i ->
            val quarters = answer.getJSONObject(i).getJSONObject("minutely_15").getJSONArray("precipitation")
            List(quarters.length()) { quarters.optDouble(it, 0.0) }
        }
        val speedKmh = (trip.route.distance / trip.route.duration * 3.6).takeIf { it.isFinite() }?.coerceIn(30.0, 130.0) ?: 80.0
        val km = RainAheadRule.firstRainKm(rain.first().firstOrNull() ?: 0.0, rain.drop(1), RainAheadRule.STEP_KM, speedKmh) ?: return false
        CarVoice.announce(AppLanguage.wrap(context).getString(R.string.widgets_wx_rain_say, Units.current.value.distanceText(km)), InAppNav.locale(context))
        return true
    }
}
