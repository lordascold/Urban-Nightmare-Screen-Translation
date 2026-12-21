package com.kimght.limbusscreentranslator.data.repository

import com.kimght.limbusscreentranslator.data.network.LocalizationApi
import com.kimght.limbusscreentranslator.data.network.dto.LocalizationDto
import com.kimght.limbusscreentranslator.data.serialization.PackParser
import com.kimght.limbusscreentranslator.domain.model.Localization
import com.kimght.limbusscreentranslator.domain.model.PackFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Catalog of a source. A slow or unreachable mirror must not keep the Library on "Loading…":
 * the last copy on disk is shown at once and refreshed in the background, and a first load
 * gives up after [TIMEOUT_MS].
 */
@Singleton
class CatalogFetcher @Inject constructor(
    private val api: LocalizationApi,
    private val cache: CatalogCache,
    private val disk: CatalogDiskStore? = null,
) {
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun fetch(manifestUrl: String): Catalog {
        cache.get(manifestUrl)?.let { return it }
        disk?.get(manifestUrl)?.let { raw ->
            val stored = runCatching { parse(raw) }.getOrNull()
            if (stored != null) {
                cache.put(manifestUrl, stored)
                background.launch { runCatching { download(manifestUrl) } }
                return stored
            }
        }
        return download(manifestUrl)
    }

    private suspend fun download(manifestUrl: String): Catalog {
        // Real-time timeout on IO (a coroutine timeout on the caller's dispatcher would follow virtual time in tests).
        val raw = withContext(Dispatchers.IO) { withTimeout(TIMEOUT_MS) { api.getManifestText(manifestUrl) } }
        val catalog = parse(raw)
        disk?.put(manifestUrl, raw)
        cache.put(manifestUrl, catalog)
        return catalog
    }

    private fun parse(raw: String): Catalog {
        val manifest = PackParser.parseManifest(raw)
        return Catalog(
            localizations = manifest.localizations
                .filter { it.id.isNotBlank() }
                .map { it.toDomain() },
            chaptersUrl = manifest.chaptersUrl,
        )
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
    }
}

private fun LocalizationDto.toDomain(): Localization = Localization(
    id = id,
    version = version,
    name = name,
    flag = flag,
    iconUrl = icon,
    description = description,
    authors = authors,
    downloadUrl = url,
    sizeBytes = size,
    format = PackFormat.fromManifest(format),
)
