// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.models

import android.content.Context
import android.util.Log
import app.concat.editor.api.CaptionSegment
import app.concat.editor.api.CaptionWord
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CancellationException

/**
 * SenseVoice and Qwen3-ASR through sherpa-onnx, on the phone's own CPU.
 *
 * The engine hands over the clip's window as 16 kHz mono WAV; Silero VAD
 * cuts it into utterances (at most [MAX_UTTERANCE] seconds), and each
 * utterance is recognised on its own, so its start and end are the VAD's
 * and stay true on the timeline. One recogniser is kept between runs;
 * switching models releases the old one, which for Qwen3 frees close to
 * a gigabyte.
 */
class SherpaAsr(private val context: Context) {
    private var loadedKey: String? = null
    private var recognizer: OfflineRecognizer? = null

    /**
     * Hears [wav] with [modelId]. [onProgress] gets the stage and how far
     * through the sound the work is; returning false cancels between
     * utterances. Returns empty when nothing was heard.
     */
    @Synchronized
    fun transcribe(
        wav: File,
        modelId: String,
        language: String?,
        onProgress: (String, Float) -> Boolean,
    ): List<CaptionSegment> {
        val model = SherpaModels.find(modelId) ?: throw IllegalArgumentException("未知的语音模型：$modelId")
        if (!SherpaModels.installed(context, model)) throw IllegalStateException("模型还没有下载完整。")
        val dir = SherpaModels.dir(context, model)
        val vadFile = SherpaModels.vad(context)

        val needsLoad = loadedKey != key(model, language) || recognizer == null
        if (needsLoad && !onProgress("加载模型", 0f)) throw CancellationException()
        val hearer = recognizer(model, dir, language)

        val speech = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadFile.absolutePath,
                    threshold = 0.5f,
                    minSilenceDuration = 0.3f,
                    minSpeechDuration = 0.25f,
                    maxSpeechDuration = MAX_UTTERANCE,
                ),
                sampleRate = 16000,
                numThreads = 1,
            ),
        )

        val segments = mutableListOf<CaptionSegment>()
        Pcm16Wav(wav).use { pcm ->
            var lastFraction = -1f
            try {
                while (true) {
                    val window = pcm.read(512) ?: break
                    speech.acceptWaveform(window)
                    if (!drain(speech, hearer, segments, pcm, onProgress)) throw CancellationException()
                    val fraction = pcm.fraction()
                    if (fraction - lastFraction >= 0.01f) {
                        lastFraction = fraction
                        if (!onProgress("识别中", fraction)) throw CancellationException()
                    }
                }
                speech.flush()
                if (!drain(speech, hearer, segments, pcm, onProgress)) throw CancellationException()
                if (!onProgress("识别中", 1f)) throw CancellationException()
            } finally {
                speech.release()
            }
        }
        return segments.sortedBy { it.start }
    }

    fun release() {
        recognizer?.release()
        recognizer = null
        loadedKey = null
    }

    private fun key(model: SherpaModel, language: String?): String =
        if (model.languageHint) "${model.id}:${language ?: "auto"}" else model.id

    private fun threadsFor(arch: AsrArch): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        val highMem = SherpaModels.deviceRamGb(context) >= 7
        return when (arch) {
            AsrArch.Qwen3 -> if (cores >= 8 && highMem) 4 else 3
            AsrArch.FireRedCtc, AsrArch.Transducer -> if (cores >= 8 && highMem) 4 else cores.coerceIn(2, 3)
            AsrArch.SenseVoice -> if (cores >= 8 && highMem) 4 else cores.coerceIn(2, 4)
        }
    }

    private fun recognizer(model: SherpaModel, dir: File, language: String?): OfflineRecognizer {
        val wanted = key(model, language)
        recognizer?.let { if (loadedKey == wanted) return it }
        recognizer?.release()
        recognizer = null
        loadedKey = null

        val threads = threadsFor(model.arch)
        val config = when (model.arch) {
            AsrArch.SenseVoice -> OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = File(dir, "model.int8.onnx").absolutePath,
                        language = languageOrAuto(language),
                        useInverseTextNormalization = true,
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = threads,
                    provider = "cpu",
                ),
            )
            AsrArch.FireRedCtc -> OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    fireRedAsrCtc = OfflineFireRedAsrCtcModelConfig(
                        model = File(dir, "model.int8.onnx").absolutePath,
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = threads,
                    provider = "cpu",
                ),
            )
            AsrArch.Qwen3 -> OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    qwen3Asr = OfflineQwen3AsrModelConfig(
                        convFrontend = File(dir, "conv_frontend.onnx").absolutePath,
                        encoder = File(dir, "encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder.int8.onnx").absolutePath,
                        tokenizer = File(dir, "tokenizer").absolutePath,
                        maxTotalLen = 512,
                        maxNewTokens = 128,
                    ),
                    numThreads = threads,
                    provider = "cpu",
                ),
            )
            AsrArch.Transducer -> OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 128),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = File(dir, "encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder.int8.onnx").absolutePath,
                        joiner = File(dir, "joiner.int8.onnx").absolutePath,
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    modelType = "nemo_transducer",
                    numThreads = threads,
                    provider = "cpu",
                ),
            )
        }
        val created = try {
            OfflineRecognizer(config = config)
        } catch (error: Throwable) {
            Log.w(TAG, "could not load ${model.id}", error)
            throw IllegalStateException("模型加载失败，可能是内存不足：${error.message ?: "未知错误"}", error)
        }
        recognizer = created
        loadedKey = wanted
        return created
    }

    private fun languageOrAuto(code: String?): String = when (code) {
        null, "", "auto" -> "auto"
        else -> code
    }

    private fun drain(
        speech: Vad,
        hearer: OfflineRecognizer,
        out: MutableList<CaptionSegment>,
        pcm: Pcm16Wav,
        onProgress: (String, Float) -> Boolean,
    ): Boolean {
        while (!speech.empty()) {
            val segment = speech.front()
            speech.pop()
            if (!onProgress("识别中", pcm.fraction())) return false
            val heard = hearer.decode(segment.samples)
            if (heard.text.isBlank()) continue
            val start = segment.start / 16000.0
            val end = start + segment.samples.size / 16000.0
            out += split(heard, start, end)
        }
        return true
    }

    private fun OfflineRecognizer.decode(samples: FloatArray): OfflineRecognizerResult {
        val stream = createStream()
        return try {
            stream.acceptWaveform(samples, 16000)
            decode(stream)
            getResult(stream)
        } finally {
            stream.release()
        }
    }

    /**
     * One caption a spoken phrase, as heard: a pause between words ends a
     * line, punctuation ends one too, and a phrase still too long for a
     * line is wrapped. Without usable word times the text is split by
     * punctuation alone.
     */
    private fun split(heard: OfflineRecognizerResult, start: Double, end: Double): List<CaptionSegment> {
        val words = words(heard, start, end)
        if (words.size < 2) return byText(heard.text, start, end)
        // A pause is a gap well wider than this speaker's usual one: a slow
        // reader's every word must not become a line of its own.
        val steps = words.zipWithNext { a, b -> b.start - a.start }.filter { it >= 0 }.sorted()
        val base = steps.getOrNull(steps.size / 2) ?: 0.0
        val threshold = maxOf(PAUSE, base * 2.0)

        val phrases = mutableListOf<MutableList<Spoken>>()
        var phrase = mutableListOf<Spoken>()
        for (word in words) {
            if (phrase.isNotEmpty()) {
                val pause = word.start - phrase.last().start
                val last = phrase.last().text.trimEnd().lastOrNull()
                val closed = last != null && last in SENTENCE_ENDS
                if (pause >= threshold || closed) {
                    phrases += phrase
                    phrase = mutableListOf()
                }
            }
            phrase += word
        }
        if (phrase.isNotEmpty()) phrases += phrase
        val lines = phrases.flatMap { wrap(it) }

        val out = mutableListOf<CaptionSegment>()
        for ((index, line) in lines.withIndex()) {
            val text = line.joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            val at = line.first().start
            val until = if (index == lines.lastIndex) end else lines[index + 1].first().start
            val stop = until.coerceAtLeast(at + 0.2).coerceAtMost(end)
            out += CaptionSegment(
                at,
                stop,
                text,
                line.drop(1).map { it.start },
                line.map { spoken ->
                    val from = spoken.start.coerceAtLeast(at)
                    CaptionWord(from, spoken.end.coerceAtLeast(from), spoken.text)
                },
            )
        }
        return out.ifEmpty { byText(heard.text, start, end) }
    }

    /**
     * A phrase wider than a line is broken at its widest internal pause near
     * the width, so a word is split only where the speaker gave no pause.
     */
    private fun wrap(words: List<Spoken>): List<List<Spoken>> {
        var left = words
        val out = mutableListOf<List<Spoken>>()
        while (left.size > 1 && left.sumOf { it.text.length } > WIDTH) {
            var chars = 0
            var best = -1
            var bestGap = -1.0
            var bestDistance = Int.MAX_VALUE
            for (i in 1 until left.size) {
                chars += left[i - 1].text.length
                if (chars > WIDTH + 6) break
                if (chars < WIDTH / 2) continue
                val gap = left[i].start - left[i - 1].start
                val distance = kotlin.math.abs(chars - WIDTH)
                if (gap > bestGap + 0.02 || (kotlin.math.abs(gap - bestGap) <= 0.02 && distance < bestDistance)) {
                    best = i
                    bestGap = gap
                    bestDistance = distance
                }
            }
            if (best <= 0) {
                // Every boundary sits at the same beat: the one nearest the width.
                chars = 0
                bestDistance = Int.MAX_VALUE
                for (i in 1 until left.size) {
                    chars += left[i - 1].text.length
                    val distance = kotlin.math.abs(chars - WIDTH)
                    if (distance < bestDistance) {
                        best = i
                        bestDistance = distance
                    }
                }
            }
            if (best <= 0) break
            out += left.subList(0, best)
            left = left.subList(best, left.size)
        }
        if (left.isNotEmpty()) out += left
        return out
    }

    /** One recognised word or token with the moments it begins and ends. */
    private data class Spoken(val text: String, val start: Double, val end: Double)

    /**
     * The words with the moments each begins and ends, special tokens
     * dropped; empty when the tokens and the text agree on nothing, so the
     * text is split by punctuation instead. A word ends where the next one
     * begins; the last word of an utterance ends when the utterance ends.
     */
    private fun words(heard: OfflineRecognizerResult, start: Double, end: Double): List<Spoken> {
        val tokens = heard.tokens
        val times = heard.timestamps
        if (tokens.size != times.size || tokens.isEmpty()) return emptyList()
        if ((times.lastOrNull() ?: 0f) <= 0f) return emptyList()
        val raw = tokens.indices.mapNotNull { i ->
            val token = tokens[i]
            if (token.startsWith("<|")) null else token.replace('▁', ' ') to (start + times[i])
        }
        if (raw.isEmpty()) return emptyList()
        // Trust the word times only if the tokens spell what was heard (case-insensitive for English BPE/SentencePiece).
        val spelled = raw.joinToString("") { it.first }
        if (!spelled.filter { it.isLetterOrDigit() || it.code > 127 }
                .equals(heard.text.filter { it.isLetterOrDigit() || it.code > 127 }, ignoreCase = true)
        ) {
            return emptyList()
        }
        return raw.mapIndexed { i, (text, at) ->
            val until = if (i + 1 < raw.size) raw[i + 1].second else end
            Spoken(text, at, until.coerceAtLeast(at))
        }
    }

    /** Text without word times: one caption a clause, times shared by the words' length. */
    private fun byText(text: String, start: Double, end: Double): List<CaptionSegment> {
        val sentences = SENTENCE.split(text)
            .flatMap { if (it.length <= 26) listOf(it) else CLAUSE.split(it) }
            .flatMap { hardWrap(it, 22) }
            .map { it.trim() }
            .filter { piece -> piece.any { it.isLetterOrDigit() || it.code > 127 } }
        if (sentences.size <= 1) return listOf(CaptionSegment(start, end, text.trim()))
        val weights = sentences.map { piece -> piece.count { it.isLetterOrDigit() || it.code > 127 }.coerceAtLeast(1) }
        val total = weights.sum().toDouble()
        val span = (end - start).coerceAtLeast(0.4)
        var at = start
        return sentences.mapIndexed { index, piece ->
            val last = index == sentences.lastIndex
            val until = if (last) end else (at + span * weights[index] / total).coerceAtMost(end)
            CaptionSegment(at, until.coerceAtLeast(at + 0.2), piece).also { at = until }
        }
    }

    private fun hardWrap(piece: String, width: Int): List<String> =
        if (piece.length <= width) listOf(piece)
        else piece.chunked(width)

    private companion object {
        const val TAG = "concat-asr"
        const val MAX_UTTERANCE = 8f
        /** A silence this long between two words is a sentence's end. */
        const val PAUSE = 0.45
        /** A line wider than this many characters is wrapped. */
        const val WIDTH = 22
        const val SENTENCE_ENDS = "。！？!?…"
        val SENTENCE = Regex("(?<=[。！？!?；;])")
        val CLAUSE = Regex("(?<=[，,、])")
    }
}

/** A 16 kHz mono PCM16 WAV, read a window at a time. */
private class Pcm16Wav(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    private var dataStart = 0L
    private var dataLength = 0L
    private var dataRead = 0L

    init {
        val header = ByteArray(12)
        raf.readFully(header)
        require(String(header, 0, 4, Charsets.US_ASCII) == "RIFF") { "不是 WAV 文件：${file.name}" }
        require(String(header, 8, 4, Charsets.US_ASCII) == "WAVE") { "不是 WAV 文件：${file.name}" }
        var at = 12L
        var format = -1
        var channels = -1
        var rate = -1
        var bits = -1
        while (at + 8 <= raf.length()) {
            raf.seek(at)
            val id = ByteArray(4)
            raf.readFully(id)
            val size = readInt()
            val body = at + 8
            when (String(id, Charsets.US_ASCII)) {
                "fmt " -> {
                    raf.seek(body)
                    format = readShort()
                    channels = readShort()
                    rate = readInt()
                    readInt()
                    readShort()
                    bits = readShort()
                }
                "data" -> {
                    dataStart = body
                    dataLength = size.toLong().coerceAtMost(raf.length() - body)
                }
            }
            at = body + size + (size and 1)
        }
        require(format == 1 && channels == 1 && rate == 16000 && bits == 16) {
            "音频格式不对：需要 16 kHz 单声道 PCM，实际 $rate Hz、$channels 声道、$bits 位。"
        }
        require(dataLength > 0) { "音频是空的。" }
    }

    /** The share of the sound read so far, 0..1. */
    fun fraction(): Float = if (dataLength > 0) (dataRead.toFloat() / dataLength).coerceIn(0f, 1f) else 0f

    /** Up to [samples] next samples, or null at the end. */
    fun read(samples: Int): FloatArray? {
        val left = dataLength - dataRead
        if (left <= 0) return null
        val count = minOf(left, samples.toLong() * 2).toInt() / 2
        val bytes = ByteArray(count * 2)
        raf.seek(dataStart + dataRead)
        raf.readFully(bytes)
        dataRead += bytes.size
        return FloatArray(count) { index ->
            val low = bytes[index * 2].toInt() and 0xff
            val high = bytes[index * 2 + 1].toInt()
            (((high shl 8) or low).toShort() / 32768f)
        }
    }

    private fun readShort(): Int {
        val low = raf.read()
        val high = raf.read()
        return ((high shl 8) or low)
    }

    private fun readInt(): Int {
        val a = raf.read()
        val b = raf.read()
        val c = raf.read()
        val d = raf.read()
        return a or (b shl 8) or (c shl 16) or (d shl 24)
    }

    override fun close() = raf.close()
}
