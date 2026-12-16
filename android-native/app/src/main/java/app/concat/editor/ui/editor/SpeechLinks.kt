// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.ui.editor

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * S-13: Which sound was read aloud for which title: stored inside the project
 * directory (`.concat-speech-links.json`) so duplicating a project carries its
 * links along and deleting a project leaves no orphan preferences behind.
 * Transparently migrates legacy entries from SharedPreferences on first read.
 */
object SpeechLinks {
    private const val FILE_NAME = ".concat-speech-links.json"

    data class Link(val audioId: String, val source: String, val voice: String, val text: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences("speech-links", Context.MODE_PRIVATE)

    private fun linkFile(project: String): File = File(project, FILE_NAME)

    private fun readMap(context: Context, project: String): MutableMap<String, Link> {
        val out = LinkedHashMap<String, Link>()
        val file = linkFile(project)
        if (file.isFile) {
            runCatching {
                val root = JSONObject(file.readText())
                root.keys().forEach { textId ->
                    decode(root.optJSONObject(textId))?.let { out[textId] = it }
                }
            }
        }
        // One-time transparent migration from legacy SharedPreferences.
        val legacyPrefix = "$project|"
        val legacyPrefs = prefs(context)
        val legacyMatches = legacyPrefs.all.filterKeys { it.startsWith(legacyPrefix) }
        if (legacyMatches.isNotEmpty()) {
            var changed = false
            for ((stored, value) in legacyMatches) {
                val textId = stored.removePrefix(legacyPrefix)
                if (textId !in out) {
                    val parsed = (value as? String)?.let(::decodeString)
                    if (parsed != null) {
                        out[textId] = parsed
                        changed = true
                    }
                }
            }
            if (changed || !file.isFile) {
                if (writeMap(project, out)) {
                    val editor = legacyPrefs.edit()
                    legacyMatches.keys.forEach(editor::remove)
                    editor.apply()
                }
            }
        }
        return out
    }

    private fun writeMap(project: String, map: Map<String, Link>): Boolean = runCatching {
        val dir = File(project)
        if (!dir.isDirectory) return@runCatching false
        val root = JSONObject()
        for ((textId, link) in map) {
            root.put(
                textId,
                JSONObject()
                    .put("audio", link.audioId)
                    .put("source", link.source)
                    .put("voice", link.voice)
                    .put("text", link.text),
            )
        }
        val target = linkFile(project)
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString())
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    fun get(context: Context, project: String, textId: String): Link? =
        readMap(context, project)[textId]

    /**
     * The key and link a sound was made under, found from the sound: what
     * lets the sound panel say "read aloud" and offer another voice.
     */
    fun byAudio(context: Context, project: String, audioId: String): Pair<String, Link>? =
        readMap(context, project).entries.firstOrNull { it.value.audioId == audioId }
            ?.let { it.key to it.value }

    fun put(context: Context, project: String, textId: String, link: Link) {
        val map = readMap(context, project)
        map[textId] = link
        if (!writeMap(project, map)) {
            // Fallback to SharedPreferences if project folder is unavailable (e.g. unit/fake path).
            prefs(context).edit().putString(
                "$project|$textId",
                JSONObject()
                    .put("audio", link.audioId)
                    .put("source", link.source)
                    .put("voice", link.voice)
                    .put("text", link.text)
                    .toString(),
            ).apply()
        }
    }

    private fun decodeString(raw: String): Link? = runCatching {
        decode(JSONObject(raw))
    }.getOrNull()

    private fun decode(json: JSONObject?): Link? {
        if (json == null) return null
        val audio = json.optString("audio")
        if (audio.isEmpty()) return null
        return Link(audio, json.optString("source"), json.optString("voice"), json.optString("text"))
    }
}
