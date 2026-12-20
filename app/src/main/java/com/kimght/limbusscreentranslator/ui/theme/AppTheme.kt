package com.kimght.limbusscreentranslator.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Light/dark choice for the launcher, kept in plain preferences so it is known before the first frame. */
object AppTheme {
    private const val PREFS = "app_theme"
    private const val KEY_LIGHT = "light"

    var light by mutableStateOf(false)
        private set

    fun load(context: Context) {
        light = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LIGHT, false)
    }

    fun set(context: Context, value: Boolean) {
        light = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LIGHT, value).apply()
    }
}
