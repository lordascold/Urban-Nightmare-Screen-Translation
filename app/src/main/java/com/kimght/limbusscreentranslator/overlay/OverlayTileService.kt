package com.kimght.limbusscreentranslator.overlay

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.kimght.limbusscreentranslator.MainActivity
import com.kimght.limbusscreentranslator.seamless.SeamlessSetup
import com.kimght.limbusscreentranslator.seamless.SeamlessTranslationService

/**
 * Quick Settings tile: turns the in-place translation on or off (pause) while playing.
 * Opens the app when the accessibility service is not enabled yet.
 */
class OverlayTileService : TileService() {

    override fun onStartListening() = refresh()

    override fun onClick() {
        if (!SeamlessSetup.isServiceEnabled(this)) {
            openApp()
            return
        }
        // On: translate the game that is running now, however it was started. Off: pause.
        if (SeamlessTranslationService.isActive(this)) SeamlessTranslationService.setEnabled(this, false)
        else SeamlessTranslationService.startSession(this)
        refresh()
    }

    private fun refresh() {
        qsTile?.apply {
            state = if (SeamlessSetup.isServiceEnabled(this@OverlayTileService) &&
                SeamlessTranslationService.isActive(this@OverlayTileService)
            ) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
