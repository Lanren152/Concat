// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.ui.editor

import android.content.Context
import org.json.JSONObject

/**
 * Which sound was read aloud for which title: one link per title clip,
 * kept beside the project rather than in the document, so the engine's
 * own undo and copy never see it. The link remembers the words it was made
 * from, so a title edited afterwards can be flagged as stale.
 */
object SpeechLinks {
    data class Link(val audioId: String, val source: String, val voice: String, val text: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences("speech-links", Context.MODE_PRIVATE)

    private fun key(project: String, textId: String) = "$project|$textId"

    fun get(context: Context, project: String, textId: String): Link? {
        val raw = prefs(context).getString(key(project, textId), null) ?: return null
        return decode(raw)
    }

    /**
     * The key and link a sound was made under, found from the sound: what
     * lets the sound panel say "read aloud" and offer another voice.
     */
    fun byAudio(context: Context, project: String, audioId: String): Pair<String, Link>? {
        val prefix = "$project|"
        for ((stored, value) in prefs(context).all) {
            if (!stored.startsWith(prefix)) continue
            val link = decode(value as? String ?: continue) ?: continue
            if (link.audioId == audioId) return stored.removePrefix(prefix) to link
        }
        return null
    }

    private fun decode(raw: String): Link? = runCatching {
        val json = JSONObject(raw)
        Link(json.getString("audio"), json.optString("source"), json.optString("voice"), json.optString("text"))
    }.getOrNull()

    fun put(context: Context, project: String, textId: String, link: Link) {
        prefs(context).edit().putString(
            key(project, textId),
            JSONObject()
                .put("audio", link.audioId)
                .put("source", link.source)
                .put("voice", link.voice)
                .put("text", link.text)
                .toString(),
        ).apply()
    }
}
