// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Xiaomi MiMo's speech synthesis: the same chat/completions endpoint as the
 * text models, an assistant message holding the words, and audio back as
 * base64. The key is kept in the phone's Keystore, never in a project file.
 */
object MiMoTts {
    const val ENDPOINT = "https://api.xiaomimimo.com/v1/chat/completions"
    const val MODEL = "mimo-v2.5-tts"
    private const val PREFS = "mimo-tts"
    private const val KEY_CIPHER = "api-key"
    private const val KEY_VOICE = "voice"
    private const val ALIAS = "mimo-tts-key"

    /** The preset voices, as folders name them and as a person says them. */
    val VOICES = listOf(
        "mimo_default" to "默认",
        "冰糖" to "冰糖",
        "茉莉" to "茉莉",
        "苏打" to "苏打",
        "白桦" to "白桦",
        "Mia" to "Mia",
        "Chloe" to "Chloe",
        "Milo" to "Milo",
        "Dean" to "Dean",
    )

    fun hasKey(context: Context): Boolean = key(context).isNotBlank()

    fun key(context: Context): String {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CIPHER, null) ?: return ""
        return runCatching {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val iv = raw.copyOfRange(0, 12)
            val body = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(body), Charsets.UTF_8).trim()
        }.getOrElse { "" }
    }

    fun saveKey(context: Context, value: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_CIPHER).apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val sealed = cipher.iv + cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(KEY_CIPHER, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun voice(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_VOICE, "mimo_default") ?: "mimo_default"

    fun setVoice(context: Context, voice: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_VOICE, voice).apply()
    }

    /** The words read aloud as mp3 bytes; throws with a message worth showing. */
    suspend fun synthesize(key: String, text: String, voice: String): ByteArray = withContext(Dispatchers.IO) {
        val request = JSONObject()
            .put("model", MODEL)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "assistant").put("content", text)),
            )
            .put("audio", JSONObject().put("format", "mp3").put("voice", voice))
            .put("stream", false)
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("api-key", key)
        }
        try {
            connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val reply = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException(failure(code, reply))
            val audio = JSONObject(reply).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optJSONObject("audio")?.optString("data").orEmpty()
            if (audio.isBlank()) throw IllegalStateException("云端没有返回音频。")
            Base64.decode(audio, Base64.DEFAULT)
        } finally {
            connection.disconnect()
        }
    }

    private fun failure(code: Int, body: String): String {
        val said = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
        return said?.takeIf { it.isNotBlank() } ?: "云端语音请求失败（HTTP $code）"
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }
}
