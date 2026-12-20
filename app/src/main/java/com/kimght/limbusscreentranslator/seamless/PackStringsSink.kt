package com.kimght.limbusscreentranslator.seamless

import java.util.zip.ZipFile

/** Receives every string of a pack while it is being installed (for the built-in translation). */
fun interface PackStringsSink {
    suspend fun storePack(localizationId: String, archive: ZipFile, languageDirPrefix: String)
}
