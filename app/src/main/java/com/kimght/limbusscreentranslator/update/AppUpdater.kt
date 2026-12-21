package com.kimght.limbusscreentranslator.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates the app itself from the project's GitHub releases: finds a newer release with an APK,
 * downloads it and hands it to the system installer (the user confirms with one tap).
 */
object AppUpdater {
    private const val LATEST =
        "https://api.github.com/repos/lordascold/Urban-Nightmare-Screen-Translation/releases/latest"
    private const val PREFS = "app_updater"
    private const val KEY_CHECKED = "checked"
    private const val KEY_SKIPPED = "skipped"
    private const val CHECK_INTERVAL_MS = 60L * 60 * 1000

    data class Release(val version: String, val apkUrl: String, val notes: String)

    /** A newer release than [current], or null. Rate-limited unless [force]. */
    suspend fun check(context: Context, current: String, force: Boolean = false, showSkipped: Boolean = force): Release? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_CHECKED, 0) < CHECK_INTERVAL_MS) return@withContext null
        runCatching {
            val json = Json.parseToJsonElement(get(LATEST)).jsonObject
            prefs.edit().putLong(KEY_CHECKED, now).apply()
            val version = json["tag_name"]!!.jsonPrimitive.content.removePrefix("v").trim()
            if (!isNewer(version, current)) return@runCatching null
            if (!showSkipped && prefs.getString(KEY_SKIPPED, null) == version) return@runCatching null
            val apk = json["assets"]!!.jsonArray.map { it.jsonObject }
                .firstOrNull { it.str("name").endsWith(".apk", ignoreCase = true) } ?: return@runCatching null
            Release(version, apk.str("browser_download_url"), json.str("body"))
        }.getOrNull()
    }

    fun skip(context: Context, version: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SKIPPED, version).apply()
    }

    /** Downloads the APK; [progress] gets 0..100. Returns the file. */
    suspend fun download(context: Context, release: Release, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "UrbanNightmare-${release.version}.apk")
        val c = open(release.apkUrl, 60_000)
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            val total = c.contentLengthLong
            c.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) progress((done * 100 / total).toInt())
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        out
    }

    /** True when Android lets this app open the installer; otherwise opens the permission screen. */
    fun ensureInstallAllowed(context: Context): Boolean {
        if (context.packageManager.canRequestPackageInstalls()) return true
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return false
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** "2.14.0" > "2.13.1"; non-numeric parts count as 0. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.split('.', '-').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.content ?: ""

    private fun open(url: String, readTimeout: Int) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        this.readTimeout = readTimeout
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "UrbanNightmare")
        setRequestProperty("Accept", "application/vnd.github+json, */*")
    }

    private fun get(url: String): String {
        val c = open(url, 15_000)
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }
}
