package com.kimght.limbusscreentranslator.feature.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kimght.limbusscreentranslator.R
import com.kimght.limbusscreentranslator.core.designsystem.GoldSwitch
import com.kimght.limbusscreentranslator.core.designsystem.clickableEnabled
import com.kimght.limbusscreentranslator.seamless.SeamlessTranslationService
import com.kimght.limbusscreentranslator.ui.theme.Hairline
import com.kimght.limbusscreentranslator.ui.theme.InsetBg
import com.kimght.limbusscreentranslator.ui.theme.Limbus100
import com.kimght.limbusscreentranslator.ui.theme.Limbus300
import com.kimght.limbusscreentranslator.ui.theme.Limbus500
import com.kimght.limbusscreentranslator.ui.theme.MonoFontFamily

/** Settings card for the built-in (seamless) translation mode. */
@Composable
fun SeamlessCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var serviceOn by remember { mutableStateOf(isServiceEnabled(context)) }
    var enabled by remember { mutableStateOf(SeamlessTranslationService.isEnabled(context)) }
    var launcherOnly by remember { mutableStateOf(SeamlessTranslationService.isLauncherOnly(context)) }
    var lite by remember { mutableStateOf(SeamlessTranslationService.isLite(context)) }
    LifecycleResumeEffect(Unit) {
        serviceOn = isServiceEnabled(context)
        enabled = SeamlessTranslationService.isEnabled(context)
        onPauseOrDispose { }
    }
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    var diagnostics by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            diagnostics = SeamlessTranslationService.diag.summary()
            // "Play" and the quick-settings tile change it too: the switch must show the real state.
            enabled = SeamlessTranslationService.isEnabled(context)
            kotlinx.coroutines.delay(1000)
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(3.dp))
            .background(InsetBg)
            .border(1.dp, Hairline, RoundedCornerShape(3.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.seamless_title),
                color = Limbus100,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            if (supported) {
                GoldSwitch(checked = enabled, onCheckedChange = {
                    enabled = it
                    SeamlessTranslationService.setEnabled(context, it)
                })
            }
        }
        Text(text = stringResource(R.string.seamless_description), color = Limbus300, fontSize = 13.sp)
        if (supported) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.seamless_launcher_only),
                    color = Limbus100,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                GoldSwitch(checked = launcherOnly, onCheckedChange = {
                    launcherOnly = it
                    SeamlessTranslationService.setLauncherOnly(context, it)
                })
            }
            Text(text = stringResource(R.string.seamless_launcher_only_hint), color = Limbus500, fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.seamless_lite),
                    color = Limbus100,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                GoldSwitch(checked = lite, onCheckedChange = {
                    lite = it
                    SeamlessTranslationService.setLite(context, it)
                })
            }
            Text(text = stringResource(R.string.seamless_lite_hint), color = Limbus500, fontSize = 12.sp)
        }
        val status = when {
            !supported -> R.string.seamless_status_unsupported
            serviceOn && SeamlessTranslationService.status == SeamlessTranslationService.Status.PREPARING ->
                R.string.seamless_status_preparing
            serviceOn -> R.string.seamless_status_on
            else -> R.string.seamless_status_off
        }
        Text(
            text = stringResource(status),
            color = if (serviceOn && supported) Limbus100 else Limbus500,
            fontFamily = MonoFontFamily,
            fontSize = 12.sp,
        )
        if (supported) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(3.dp))
                    .border(1.dp, Limbus500, RoundedCornerShape(3.dp))
                    .clickableEnabled(true) {
                        context.startActivity(
                            Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.seamless_open_accessibility),
                    color = Limbus100,
                    fontFamily = MonoFontFamily,
                    fontSize = 12.sp,
                )
            }
            Text(text = stringResource(R.string.seamless_hint), color = Limbus500, fontSize = 12.sp)
            if (serviceOn) {
                Text(
                    text = stringResource(R.string.seamless_diagnostics) + "\n" + diagnostics,
                    color = Limbus500,
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                )
            }
        }
        Spacer(Modifier.size(0.dp))
    }
}

private fun isServiceEnabled(context: Context): Boolean =
    com.kimght.limbusscreentranslator.seamless.SeamlessSetup.isServiceEnabled(context)
