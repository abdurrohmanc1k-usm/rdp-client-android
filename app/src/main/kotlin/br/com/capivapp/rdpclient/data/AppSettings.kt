package br.com.capivapp.rdpclient.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App wide preferences; connection options live with each connection. */
data class Preferences(
    val keepScreenOn: Boolean = true,
    val fullScreen: Boolean = true,
    val haptics: Boolean = true,
    /** Material You: the wallpaper's colors instead of the brand's. */
    val wallpaperColors: Boolean = false,
    /** Offer H.264 to servers. Off: Android's software H.264 decoder holds pictures back. */
    val experimentalH264: Boolean = false,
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
            .putBoolean(WALLPAPER_COLORS, next.wallpaperColors)
            .putBoolean(EXPERIMENTAL_H264, next.experimentalH264)
            .apply()
    }

    private fun read() = Preferences(
        keepScreenOn = prefs.getBoolean(KEEP_SCREEN_ON, true),
        fullScreen = prefs.getBoolean(FULL_SCREEN, true),
        haptics = prefs.getBoolean(HAPTICS, true),
        wallpaperColors = prefs.getBoolean(WALLPAPER_COLORS, false),
        experimentalH264 = prefs.getBoolean(EXPERIMENTAL_H264, false),
    )

    private companion object {
        const val KEEP_SCREEN_ON = "keep_screen_on"
        const val FULL_SCREEN = "full_screen"
        const val HAPTICS = "haptics"
        const val WALLPAPER_COLORS = "wallpaper_colors"
        const val EXPERIMENTAL_H264 = "experimental_h264"
    }
}
