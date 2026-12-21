package com.kimght.limbusscreentranslator

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.kimght.limbusscreentranslator.seamless.SeamlessSetup
import com.kimght.limbusscreentranslator.seamless.SeamlessTranslationService

/** Home-screen shortcut: turn the in-place translation on and start the game. */
@SuppressLint("CustomSplashScreen")
class QuickLaunchActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val game = packageManager.getLaunchIntentForPackage(GAME_PACKAGE)
        if (game != null && SeamlessSetup.isServiceEnabled(this)) {
            SeamlessTranslationService.setEnabled(this, true)
            startActivity(game.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }

    companion object {
        const val GAME_PACKAGE = "com.ProjectMoon.LimbusCompany"
    }
}
