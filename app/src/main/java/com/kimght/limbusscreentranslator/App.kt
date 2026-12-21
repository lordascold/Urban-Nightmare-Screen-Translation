package com.kimght.limbusscreentranslator

import android.app.Application
import com.kimght.limbusscreentranslator.core.di.ApplicationScope
import com.kimght.limbusscreentranslator.data.repository.SourceRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class App : Application() {

    @Inject
    lateinit var sourceRepository: SourceRepository

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    @Inject
    lateinit var strings: com.kimght.limbusscreentranslator.seamless.StringRepository

    override fun onCreate() {
        super.onCreate()
        com.kimght.limbusscreentranslator.ui.theme.AppTheme.load(this)
        applicationScope.launch { sourceRepository.seedDefaultsIfEmpty() }
        applicationScope.launch { strings.refreshEnglish() }
    }
}
