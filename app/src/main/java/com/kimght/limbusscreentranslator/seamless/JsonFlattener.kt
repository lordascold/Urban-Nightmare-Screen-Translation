package com.kimght.limbusscreentranslator.seamless

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Flattens a game localization file into (path, text) pairs. List items are keyed by their `id`
 * (or `level`), so the same string has the same path in the English and the translated file.
 */
object JsonFlattener {
    private val SKIP = setOf("id", "level", "model", "voicefile", "usage", "img", "icon", "sprite")

    fun flatten(file: String, root: JsonElement): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        walk(root, "$file|", out)
        return out
    }

    private fun walk(e: JsonElement, path: String, out: MutableList<Pair<String, String>>) {
        when (e) {
            is JsonObject -> for ((k, v) in e) {
                if (k in SKIP) continue
                walk(v, join(path, k), out)
            }
            is JsonArray -> e.forEachIndexed { i, item ->
                val key = (item as? JsonObject)?.let { o ->
                    (o["id"] as? JsonPrimitive)?.content ?: (o["level"] as? JsonPrimitive)?.content
                } ?: i.toString()
                walk(item, join(path, key), out)
            }
            is JsonPrimitive -> if (e.isString && e.content.isNotBlank()) out += path to e.content
        }
    }

    private fun join(path: String, key: String) = if (path.endsWith("|")) path + key else "$path/$key"

    /** "EN/Skills.json" (relative to the language dir) -> "Skills". */
    fun fileKey(relativePath: String): String = relativePath.removeSuffix(".json").removeSuffix(".JSON")
}
