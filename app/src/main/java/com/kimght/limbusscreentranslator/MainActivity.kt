package com.kimght.limbusscreentranslator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.kimght.limbusscreentranslator.core.i18n.ProvideUiLanguage
import com.kimght.limbusscreentranslator.core.i18n.localizedTo
import com.kimght.limbusscreentranslator.data.datastore.SettingsRepository
import com.kimght.limbusscreentranslator.data.datastore.Settings as AppSettings
import com.kimght.limbusscreentranslator.feature.navigation.ManagerApp
import com.kimght.limbusscreentranslator.overlay.OverlayLauncher
import com.kimght.limbusscreentranslator.ui.theme.LimbusScreenTranslatorTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settings: SettingsRepository

    @Inject
    lateinit var overlayLauncher: OverlayLauncher

    @Inject
    lateinit var seamlessStrings: com.kimght.limbusscreentranslator.seamless.StringRepository

    @Volatile
    private var currentLanguage: String = AppSettings.defaultUiLanguage()

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (Settings.canDrawOverlays(this)) {
            lifecycleScope.launch { overlayLauncher.start() }
        } else {
            Toast.makeText(
                this,
                localizedTo(currentLanguage).getString(R.string.overlay_permission_required),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { startOverlayService() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            settings.settings.collect { currentLanguage = it.uiLanguage }
        }
        setContent {
            val light = com.kimght.limbusscreentranslator.ui.theme.AppTheme.light
            androidx.compose.runtime.LaunchedEffect(light) {
                val bars = if (light) {
                    androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                } else {
                    androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                window.setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(com.kimght.limbusscreentranslator.ui.theme.BgBackground.toArgb()),
                )
            }
            val languageFlow = remember {
                settings.settings.map { it.uiLanguage }.distinctUntilChanged()
            }
            val language by languageFlow.collectAsStateWithLifecycle(
                initialValue = AppSettings.defaultUiLanguage(),
            )
            LimbusScreenTranslatorTheme {
                ProvideUiLanguage(language) {
                    ManagerApp(
                        onOpenOverlay = ::launchOverlay,
                        onCloseOverlay = { overlayLauncher.stop() },
                    )
                }
            }
        }
    }

    private fun launchOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            launchTranslatedGame()
            return
        }
        if (needsNotificationPermission()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startOverlayService()
        }
    }

    /** Built-in translation: make sure the service is on and the pack is imported, then start the game. */
    private fun launchTranslatedGame() {
        val res = localizedTo(currentLanguage)
        if (!com.kimght.limbusscreentranslator.seamless.SeamlessSetup.isServiceEnabled(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle(res.getString(R.string.seamless_setup_title))
                .setMessage(res.getString(R.string.seamless_setup_message))
                .setPositiveButton(res.getString(R.string.seamless_setup_open)) { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton(res.getString(R.string.common_cancel), null)
                .show()
            return
        }
        lifecycleScope.launch {
            val active = settings.settings.first().activeLocalizationId ?: return@launch
            if (!seamlessStrings.hasPack(active)) {
                Toast.makeText(this@MainActivity, res.getString(R.string.seamless_pack_reinstall), Toast.LENGTH_LONG).show()
                return@launch
            }
            com.kimght.limbusscreentranslator.seamless.SeamlessTranslationService.setEnabled(this@MainActivity, true)
            val game = packageManager.getLaunchIntentForPackage(
                com.kimght.limbusscreentranslator.seamless.SeamlessTranslationService.GAME_PACKAGE,
            )
            if (game == null) {
                Toast.makeText(this@MainActivity, res.getString(R.string.seamless_game_missing), Toast.LENGTH_LONG).show()
            } else {
                startActivity(game.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    private fun startOverlayService() {
        if (Settings.canDrawOverlays(this)) {
            lifecycleScope.launch { overlayLauncher.start() }
        } else {
            overlayPermissionLauncher.launch(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()),
            )
        }
    }
}
