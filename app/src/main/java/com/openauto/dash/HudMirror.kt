package com.openauto.dash

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings, Lab, Windscreen mirror: the whole screen drawn upside down, so a
 * phone or tablet lying on the dashboard reads the right way up in the
 * windscreen's reflection at night. Touches follow the flip.
 */
internal object HudMirror {
    private val FILE = PrefFile("hud_mirror")
    private val ON = FILE.bool("on", default = false)
    private val _on = MutableStateFlow(false)
    @Volatile private var loaded = false

    val on: StateFlow<Boolean> = _on

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        _on.value = FILE.open(context)[ON]
    }

    fun setOn(context: Context, value: Boolean) {
        _on.value = value
        FILE[context, ON] = value
    }
}
