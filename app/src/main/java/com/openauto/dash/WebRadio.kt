package com.openauto.dash

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.Locale

/*
 * Internet radio: the stations most listened to in the country the car is
 * in, or any station searched by name, from the free radio-browser.info
 * directory, played here. Only https streams: Android refuses the others.
 */

internal data class WebStation(val name: String, val url: String)

internal object WebRadioApi {
    // shortcut: two fixed mirrors; radio-browser asks clients to look up all.api.radio-browser.info, do that if both go away.
    private val SERVERS = listOf("https://de1.api.radio-browser.info", "https://fi1.api.radio-browser.info")
    private const val LIMIT = 100

    /** The directory's answer as stations, each name once. Pure, so it's unit-tested. */
    fun parse(json: String): List<WebStation> {
        val all = JSONArray(json)
        return (0 until all.length()).mapNotNull { i ->
            val o = all.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }
            if (name.isBlank() || !url.startsWith("https://")) null else WebStation(name, url)
        }.distinctBy { it.name.lowercase() }
    }

    /** The stations named like [name], or without one the most listened to in [country] (ISO code). Blocking. */
    fun stations(country: String?, name: String): List<WebStation> {
        val query = buildString {
            append("/json/stations/search?hidebroken=true&is_https=true&order=clickcount&reverse=true&limit=$LIMIT")
            if (name.isNotBlank()) append("&name=" + URLEncoder.encode(name.trim(), "UTF-8"))
            else if (!country.isNullOrBlank()) append("&countrycode=" + country.uppercase(Locale.US))
        }
        var last: Exception? = null
        for (server in SERVERS) {
            try {
                Http.client.newCall(Request.Builder().url(server + query).header("User-Agent", OVERPASS_AGENT).build()).execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    return parse(r.body?.string().orEmpty())
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException()
    }
}

internal object WebRadio {
    private const val TAG = "WebRadio"
    private val FILE = PrefFile("web_radio")
    private val LAST_NAME = FILE.text("last_name")
    private val LAST_URL = FILE.text("last_url")

    private val _stations = MutableStateFlow<List<WebStation>>(emptyList())
    val stations: StateFlow<List<WebStation>> = _stations
    private val _failed = MutableStateFlow(false)
    /** The directory could not be read. */
    val failed: StateFlow<Boolean> = _failed
    private val _playing = MutableStateFlow<WebStation?>(null)
    /** The station asked for, from the tap: its stream may still be opening. */
    val playing: StateFlow<WebStation?> = _playing
    private val _last = MutableStateFlow<WebStation?>(null)
    /** The station last played, kept for the next start. */
    val last: StateFlow<WebStation?> = _last

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loaded = false
    private var player: MediaPlayer? = null
    private var audio: AudioManager? = null
    // Another player starting takes the sound: the radio stops rather than talk over it.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS) stop() }
        .build()

    /** Main thread. */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = FILE.open(context)
        val name = p[LAST_NAME]
        val url = p[LAST_URL]
        if (name != null && url != null) _last.value = WebStation(name, url)
        search(context, "")
    }

    /** Reads the directory for [name]; blank, the country's favourites. */
    fun search(context: Context, name: String) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val country = LocationFeed.location.value?.let { CountryLookup.code(it.latitude, it.longitude) }
                        ?: AppLanguage.wrap(context.applicationContext).resources.configuration.locales[0].country
                    WebRadioApi.stations(country, name)
                }
            }.onSuccess {
                _stations.value = it
                _failed.value = false
            }.onFailure {
                Log.w(TAG, "stations unread: ${it.message}")
                _failed.value = true
            }
        }
    }

    /**
     * Main thread.
     * shortcut: played by the launcher's own process with no media session, so the wheel's keys and the media tile don't see it; give it a MediaSession service if drivers ask.
     */
    fun play(context: Context, station: WebStation) {
        stop()
        val app = context.applicationContext
        _playing.value = station
        _last.value = station
        FILE.edit(app) { put(LAST_NAME, station.name); put(LAST_URL, station.url) }
        audio = (app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { it.requestAudioFocus(focus) }
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setOnPreparedListener { it.start() }
            setOnErrorListener { _, what, _ -> Log.w(TAG, "${station.name}: error $what"); stop(); true }
            runCatching { setDataSource(station.url); prepareAsync() }.onFailure { stop() }
        }
    }

    fun stop() {
        player?.release()
        player = null
        audio?.abandonAudioFocusRequest(focus)
        _playing.value = null
    }
}

@Composable
internal fun WebRadioCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { WebRadio.load(context) }
    val stations by WebRadio.stations.collectAsState()
    val failed by WebRadio.failed.collectAsState()
    val playing by WebRadio.playing.collectAsState()
    val last by WebRadio.last.collectAsState()
    val tap = rememberTapFeedback()
    val lock = LocalDriveLock.current
    var searching by remember { mutableStateOf(false) }
    val shown = playing ?: last
    Card(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize().padding(DashSpace.Md), verticalArrangement = Arrangement.spacedBy(DashSpace.Sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(
                    onClick = { tap(); if (playing != null) WebRadio.stop() else shown?.let { WebRadio.play(context, it) } },
                    enabled = shown != null,
                    modifier = Modifier.size(DashSize.TouchPrimary)
                ) {
                    Icon(
                        if (playing != null) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(if (playing != null) R.string.webradio_stop else R.string.webradio_play),
                        tint = if (shown != null) DashColors.Accent else DashColors.Muted
                    )
                }
                Text(
                    shown?.name ?: stringResource(R.string.webradio_pick),
                    color = DashColors.TextPrimary, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                // Typing is for a stop: at the wheel the tap gets the parked-only notice instead.
                IconButton(onClick = { tap(); lock.whenParked { searching = true } }, modifier = Modifier.size(DashSize.Touch)) {
                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.webradio_search), tint = DashColors.TextSecondary)
                }
            }
            if (failed && stations.isEmpty()) {
                Text(stringResource(R.string.webradio_failed), color = DashColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(stations) { station ->
                    Text(
                        station.name,
                        color = if (station == playing) DashColors.Accent else DashColors.TextPrimary,
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().heightIn(min = DashSize.Touch)
                            .clickable(role = Role.Button) { tap(); WebRadio.play(context, station) }
                            .wrapContentHeight(Alignment.CenterVertically)
                    )
                }
            }
        }
    }
    if (searching) {
        var name by remember { mutableStateOf("") }
        SettingsSheet(
            title = stringResource(R.string.webradio_search),
            onDismiss = { searching = false },
            actions = {
                SheetButton(stringResource(R.string.webradio_search)) {
                    WebRadio.search(context, name)
                    searching = false
                }
            }
        ) {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
        }
    }
}

@Composable
internal fun webRadioFace(): WidgetFace {
    val context = LocalContext.current
    LaunchedEffect(Unit) { WebRadio.load(context) }
    val playing by WebRadio.playing.collectAsState()
    val last by WebRadio.last.collectAsState()
    val shown = playing ?: last
    return WidgetFace(
        icon = Icons.Filled.Radio,
        title = BuiltinKind.WEB_RADIO.label,
        value = shown?.name ?: stringResource(R.string.webradio_pick),
        textValue = true,
        actions = listOf(
            FaceAction(
                if (playing != null) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                stringResource(if (playing != null) R.string.webradio_stop else R.string.webradio_play),
                onClick = { if (playing != null) WebRadio.stop() else shown?.let { WebRadio.play(context, it) } },
                primary = true, enabled = shown != null
            )
        )
    )
}
