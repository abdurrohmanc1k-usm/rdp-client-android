package io.github.mateusseiboth.ponte.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App wide preferences; connection options live with each connection. */
data class Preferences(
    val keepScreenOn: Boolean = true,
    val fullScreen: Boolean = true,
    val haptics: Boolean = true,
)

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    val preferences: StateFlow<Preferences> = state.asStateFlow()

    fun update(transform: (Preferences) -> Preferences) {
        val next = transform(state.value)
        state.value = next
        prefs.edit()
            .putBoolean(KEEP_SCREEN_ON, next.keepScreenOn)
            .putBoolean(FULL_SCREEN, next.fullScreen)
            .putBoolean(HAPTICS, next.haptics)
            .apply()
    }

    private fun read() = Preferences(
        keepScreenOn = prefs.getBoolean(KEEP_SCREEN_ON, true),
        fullScreen = prefs.getBoolean(FULL_SCREEN, true),
        haptics = prefs.getBoolean(HAPTICS, true),
    )

    private companion object {
        const val KEEP_SCREEN_ON = "keep_screen_on"
        const val FULL_SCREEN = "full_screen"
        const val HAPTICS = "haptics"
    }
}
