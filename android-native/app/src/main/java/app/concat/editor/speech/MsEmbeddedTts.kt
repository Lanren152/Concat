// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.speech

import android.content.Context
import com.microsoft.cognitiveservices.speech.EmbeddedSpeechConfig
import com.microsoft.cognitiveservices.speech.ResultReason
import com.microsoft.cognitiveservices.speech.SpeechSynthesisCancellationDetails
import com.microsoft.cognitiveservices.speech.SpeechSynthesizer
import com.microsoft.cognitiveservices.speech.SpeechSynthesisOutputFormat
import java.io.File

/**
 * Microsoft's embedded neural voices, the same ones Windows reads with: the
 * model runs on the phone's CPU through the Speech SDK, no network and no Key.
 * The voice folders ride in the APK and are unpacked on first use; one engine
 * stays open so the next sentence does not load the model again.
 */
object MsEmbeddedTts {
    data class Voice(val folder: String, val engineName: String, val key: String, val label: String)

    // The decryption keys the voices ship with: the mainland voices take the
    // 2774316 license text or the shared key, the Taiwan voices 2881039.
    private const val ZH_LICENSE =
        "This model and the software may not be used or distributed in any manner except as authorized under a valid written agreement, using the reference number 2774316. The model and software are licensed and not sold, and the agreement provides limited rights to use the model and the software and Microsoft reserves all other rights. You may not work around any technical limitations in the model or the software, reverse engineer, decompile, or disassemble the model or the software; remove, minimize, block or modify any notices of Microsoft or its suppliers in the model or the software; or, share, publish, rent, or lease the model or software, or provide the model or software as a standalone solution for others to use."
    private const val ZH_KEY =
        "Key:ZCjZ7nHDSLvf4gpELteM4AnzaWUjTpn7UkV7D@vvksl0w1SNgon6d1905WANbktDc9S39oaA4r29HJNayXvTq8fJsq"
    private const val TW_LICENSE =
        "This model and the software may not be used or distributed in any manner except as authorized under a valid written agreement, using the reference number 2881039. The model and software are licensed and not sold, and the agreement provides limited rights to use the model and the software and Microsoft reserves all other rights. You may not work around any technical limitations in the model or the software, reverse engineer, decompile, or disassemble the model or the software; remove, minimize, block or modify any notices of Microsoft or its suppliers in the model or the software; or, share, publish, rent, or lease the model or software, or provide the model or software as a standalone solution for others to use."

    val VOICES = listOf(
        Voice("xiaoxiao", "Microsoft Xiaoxiao (Natural) - Chinese (Simplified, China)", ZH_LICENSE, "晓晓（女）"),
        Voice("yunxi", "Microsoft Yunxi (Natural) - Chinese (Simplified, China)", ZH_KEY, "云希（男）"),
        Voice("hsiaochen", "Microsoft Server Speech Text to Speech Voice (zh-TW, HsiaoChenNeural)", TW_LICENSE, "小甄（女）"),
        Voice("yunjhe", "Microsoft Server Speech Text to Speech Voice (zh-TW, YunJheNeural)", TW_LICENSE, "云哲（男）"),
    )

    const val SAMPLE_TEXT = "你好，我是这个声音。"

    val DEFAULT = VOICES.first()

    private var openFolder: String? = null
    private var config: EmbeddedSpeechConfig? = null
    private var engine: SpeechSynthesizer? = null

    fun root(context: Context): File = File(context.filesDir, "app.concat.editor/ms-voices")

    fun folder(context: Context, voice: Voice): File = File(root(context), voice.folder)

    fun ready(context: Context, voice: Voice): Boolean = File(folder(context, voice), ".ready").isFile

    /** Unpacks the voice from the APK the first time it is used; later calls are free. */
    @Synchronized
    fun install(context: Context, voice: Voice): File {
        val dir = folder(context, voice)
        if (File(dir, ".ready").isFile) return dir
        val partial = File(dir.parentFile, "${voice.folder}.part")
        partial.deleteRecursively()
        copyAssets(context, "ms-voices/${voice.folder}", partial)
        File(partial, ".ready").writeText("")
        if (!partial.renameTo(dir)) {
            partial.copyRecursively(dir, overwrite = true)
            partial.deleteRecursively()
        }
        return dir
    }

    /**
     * Reads [text] in [voice] at [speed] (1 is the voice's own) into [out] as
     * a 24 kHz RIFF, and answers the file's size.
     */
    @Synchronized
    fun synthesize(context: Context, voice: Voice, speed: Float, text: String, out: File): Long {
        install(context, voice)
        val speaker = engineFor(context, voice)
        val result = if (speed == 1f) speaker.SpeakText(text) else speaker.SpeakSsml(ssml(text, speed))
        try {
            if (result.reason != ResultReason.SynthesizingAudioCompleted) {
                val details = runCatching {
                    val cancellation = SpeechSynthesisCancellationDetails.fromResult(result)
                    try { cancellation.errorDetails } finally { cancellation.close() }
                }.getOrNull()
                error("微软离线合成失败：${details?.takeIf { it.isNotBlank() } ?: result.reason}")
            }
            val data = result.audioData
            if (data == null || data.isEmpty()) error("微软离线没有返回声音。")
            out.writeBytes(data)
            return data.size.toLong()
        } finally {
            result.close()
        }
    }

    @Synchronized
    fun release() {
        runCatching { engine?.close() }
        runCatching { config?.close() }
        engine = null
        config = null
        openFolder = null
    }

    private fun engineFor(context: Context, voice: Voice): SpeechSynthesizer {
        if (openFolder == voice.folder && engine != null) return engine!!
        release()
        val cfg = EmbeddedSpeechConfig.fromPaths(listOf(root(context).absolutePath))
        cfg.setSpeechSynthesisVoice(voice.engineName, voice.key)
        cfg.setSpeechSynthesisOutputFormat(SpeechSynthesisOutputFormat.Riff24Khz16BitMonoPcm)
        val created = SpeechSynthesizer(cfg)
        config = cfg
        engine = created
        openFolder = voice.folder
        return created
    }

    private fun ssml(text: String, speed: Float): String {
        val percent = ((speed.coerceIn(0.5f, 2f) - 1f) * 100).toInt()
        val sign = if (percent >= 0) "+" else ""
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>" +
            "<prosody rate='$sign$percent%'>${escape(text)}</prosody></speak>"
    }

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("'", "&apos;")
        .replace("\"", "&quot;")

    private fun copyAssets(context: Context, assetPath: String, target: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                target.outputStream().use { output -> input.copyTo(output, 1 shl 20) }
            }
            return
        }
        target.mkdirs()
        for (child in children) copyAssets(context, "$assetPath/$child", File(target, child))
    }
}
