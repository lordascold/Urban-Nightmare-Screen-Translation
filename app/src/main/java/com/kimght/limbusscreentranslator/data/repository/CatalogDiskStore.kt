package com.kimght.limbusscreentranslator.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Last catalog manifest of each source, kept on disk so the Library opens at once. */
@Singleton
class CatalogDiskStore @Inject constructor(@ApplicationContext private val context: Context) {
    private fun file(url: String) = File(File(context.filesDir, "catalogs").apply { mkdirs() }, "${url.hashCode().toUInt()}.json")

    fun get(url: String): String? = runCatching { file(url).takeIf { it.isFile }?.readText() }.getOrNull()

    fun put(url: String, raw: String) {
        runCatching {
            val f = file(url)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(raw)
            tmp.renameTo(f)
        }
    }
}
