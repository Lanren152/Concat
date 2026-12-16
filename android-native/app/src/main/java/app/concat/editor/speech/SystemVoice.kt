// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.speech

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import uniffi.concat_mobile.PhoneVoice

/**
 * The phone's own text-to-speech engine, as the engine's "phone voice":
 * whatever TTS engine the phone is set to (Xiaomi's, CloneTTS, MultiTTS,
 * anything that registers as an Android engine) reads the words into WAV
 * files the engine joins. No model to download and no account.
 */
class SystemVoice(context: Context, private val onReady: (SystemVoice) -> Unit) : PhoneVoice {
    private val context = context.applicationContext
    private var speech: TextToSpeech? = null
    private var failure: String? = null

    /** Starts the phone's engine; [onReady] runs on the main thread once it can speak. */
    fun start() {
        speech = TextToSpeech(context) { status ->
            if (status != TextToSpeech.SUCCESS) {
                failure = "这台手机没有可用的朗读引擎。"
                return@TextToSpeech
            }
            speech?.language = Locale.getDefault()
            onReady(this)
        }
    }

    override fun say(text: String, path: String, rate: Float): String? {
        val tts = speech ?: return failure ?: "手机朗读还没有准备好。"
        val file = File(path)
        file.parentFile?.mkdirs()
        val id = "concat-${UUID.randomUUID()}"
        val done = CountDownLatch(1)
        val problem = arrayOfNulls<String>(1)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                done.countDown()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                problem[0] = "手机朗读失败。"
                done.countDown()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                problem[0] = "手机朗读失败（$errorCode）。"
                done.countDown()
            }
        })
        tts.setSpeechRate(rate.coerceIn(0.25f, 3f))
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id) }
        if (tts.synthesizeToFile(text, params, file, id) != TextToSpeech.SUCCESS) {
            return "手机朗读拒绝了这段文字。"
        }
        if (!done.await(90, TimeUnit.SECONDS)) return "手机朗读超时。"
        problem[0]?.let { return it }
        if (!file.exists() || file.length() == 0L) return "手机朗读没有写出音频。"
        return null
    }

    fun release() {
        speech?.stop()
        speech?.shutdown()
        speech = null
    }
}
