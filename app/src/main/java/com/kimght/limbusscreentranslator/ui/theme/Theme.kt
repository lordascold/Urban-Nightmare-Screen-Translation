package com.kimght.limbusscreentranslator.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

@Composable
fun LimbusScreenTranslatorTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = limbusColorScheme(),
        typography = LimbusTypography,
        content = content,
    )
}
