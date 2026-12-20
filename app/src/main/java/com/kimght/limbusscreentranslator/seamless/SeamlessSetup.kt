package com.kimght.limbusscreentranslator.seamless

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object SeamlessSetup {
    fun isServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, SeamlessTranslationService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }
}
