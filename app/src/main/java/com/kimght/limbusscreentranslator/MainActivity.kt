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

    private val statusPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            settings.settings.collect { currentLanguage = it.uiLanguage }
        }
        // The status notification (is the translation working?) needs this on Android 13+: ask once.
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (needsNotificationPermission() && !prefs.getBoolean("asked_notifications", false)) {
            prefs.edit().putBoolean("asked_notifications", true).apply()
            statusPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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
    private var pendingUpdate: com.kimght.limbusscreentranslator.update.AppUpdater.Release? = null

    override fun onResume() {
        super.onResume()
        // Every return to the app looks for a new release (at most once in a few minutes).
        checkForUpdate()
        // Back from "Install unknown apps": carry on with the update the user asked for.
        val release = pendingUpdate
        if (release != null && packageManager.canRequestPackageInstalls()) {
            pendingUpdate = null
            downloadUpdate(release)
        }
    }

    private var updateCheckRunning = false

    /** [manual]: from Settings — always asks GitHub and says so when the app is up to date. */
    private var offeredUpdate: String? = null

    fun checkForUpdate(manual: Boolean = false, force: Boolean = manual) {
        if (updateCheckRunning) return
        updateCheckRunning = true
        lifecycleScope.launch {
            val res = localizedTo(currentLanguage)
            val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
            val release = try {
                com.kimght.limbusscreentranslator.update.AppUpdater.check(this@MainActivity, current, force = force, showSkipped = manual)
            } finally {
                updateCheckRunning = false
            }
            if (release == null) {
                if (manual) {
                    val error = com.kimght.limbusscreentranslator.update.AppUpdater.lastError
                    val text = if (error != null) res.getString(R.string.update_check_failed, error) else res.getString(R.string.update_none, current)
                    Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            if (isFinishing) return@launch
            // Offered once per launch of the app; "Check for updates" always shows it.
            if (!manual && offeredUpdate == release.version) return@launch
            offeredUpdate = release.version
            android.app.AlertDialog.Builder(this@MainActivity)
                .setTitle(res.getString(R.string.update_title, release.version))
                .setMessage(release.notes.take(600).ifBlank { res.getString(R.string.update_message) })
                .setPositiveButton(res.getString(R.string.update_install)) { _, _ ->
                    if (com.kimght.limbusscreentranslator.update.AppUpdater.ensureInstallAllowed(this@MainActivity)) {
                        downloadUpdate(release)
                    } else {
                        pendingUpdate = release
                        Toast.makeText(this@MainActivity, res.getString(R.string.update_allow_install), Toast.LENGTH_LONG).show()
                    }
                }
                .setNeutralButton(res.getString(R.string.update_skip)) { _, _ ->
                    com.kimght.limbusscreentranslator.update.AppUpdater.skip(this@MainActivity, release.version)
                }
                .setNegativeButton(res.getString(R.string.update_later), null)
                .show()
        }
    }

    private fun downloadUpdate(release: com.kimght.limbusscreentranslator.update.AppUpdater.Release) {
        val res = localizedTo(currentLanguage)
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(res.getString(R.string.update_title, release.version))
            .setMessage(res.getString(R.string.update_downloading, 0))
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val apk = runCatching {
                com.kimght.limbusscreentranslator.update.AppUpdater.download(this@MainActivity, release) { p ->
                    runOnUiThread { dialog.setMessage(res.getString(R.string.update_downloading, p)) }
                }
            }.getOrNull()
            dialog.dismiss()
            if (apk == null) {
                Toast.makeText(this@MainActivity, res.getString(R.string.update_failed), Toast.LENGTH_LONG).show()
            } else {
                com.kimght.limbusscreentranslator.update.AppUpdater.install(this@MainActivity, apk)
            }
        }
    }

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
            com.kimght.limbusscreentranslator.seamless.SeamlessTranslationService.startSession(this@MainActivity)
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
