package com.kimght.limbusscreentranslator.data.network

import com.kimght.limbusscreentranslator.domain.model.Localization
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * The catalog's pack description is a copy made when the catalog was last edited, so it lags behind
 * the pack's repository. When a pack lives on GitHub, its README is read live instead.
 */
object GithubReadme {
    private val REPO = Regex("""github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)""")
    private val IGNORED_OWNERS = setOf("apps", "settings", "orgs", "user-attachments")

    /** owner/repo from the download link, icon or description of the pack, in that order. */
    fun repoOf(loc: Localization): Pair<String, String>? =
        sequenceOf(loc.downloadUrl, loc.iconUrl, loc.description)
            .flatMap { REPO.findAll(it) }
            .map { it.groupValues[1] to it.groupValues[2].removeSuffix(".git") }
            .firstOrNull { it.first !in IGNORED_OWNERS }

    suspend fun fetch(loc: Localization): String? = withContext(Dispatchers.IO) {
        val (owner, repo) = repoOf(loc) ?: return@withContext null
        runCatching {
            val c = URL("https://raw.githubusercontent.com/$owner/$repo/HEAD/README.md")
                .openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            try {
                if (c.responseCode != 200) return@runCatching null
                clean(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
            } finally {
                c.disconnect()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * README markdown -> the part the catalog shows (up to the first rule, before install steps), in the
     * subset the app renders: no HTML, images or badges; checkboxes as plain bullets.
     */
    fun clean(readme: String): String {
        val out = ArrayList<String>()
        var inHtml = false
        var inTag = false
        for (raw in readme.lines()) {
            val line = raw.trimEnd()
            val t = line.trim()
            if (t == "---") break
            if (inTag) {
                if ('>' in t) inTag = false
                continue
            }
            if (t.startsWith("<") && '>' !in t) {
                inTag = true
                continue
            }
            if (t.startsWith("<div") || t.startsWith("<p")) inHtml = true
            if (inHtml) {
                if (t.startsWith("</div") || t.startsWith("</p")) inHtml = false
                // Header block: keep the title and plain tagline, drop link rows and their labels.
                if (t.startsWith("# ")) out += t
                else if ('<' !in t && '[' !in t && t.isNotEmpty()) out += t
                continue
            }
            if (t.startsWith("<") || t.startsWith("[![") || t.startsWith("![")) continue
            out += line
                .replace(Regex("""^(\s*)[-*] \[[ xX]\] """), "$1- ")
                .replace(Regex("<[^>]+>"), "")
        }
        return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
