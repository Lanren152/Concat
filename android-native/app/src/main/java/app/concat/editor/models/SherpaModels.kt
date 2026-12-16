// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah
//
// sherpa-onnx is Apache-2.0. The models keep their own terms: FireRedASR2's
// weights are under Apache-2.0, SenseVoice's under the FunAudioLLM Model
// License, Qwen3-ASR's under Apache-2.0, Parakeet's under CC-BY-4.0, and
// Silero VAD's under MIT.

package app.concat.editor.models

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import app.concat.editor.api.ModelInfo
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Backing neural architecture in sherpa-onnx. */
enum class AsrArch { SenseVoice, FireRedCtc, Qwen3, Transducer }

/**
 * The speech models that run beside the engine instead of inside it:
 * fetched file by file from HuggingFace's mirror and then from HuggingFace
 * itself. GitHub's release archives are not used: on a phone in China that
 * connection often hangs before a byte arrives.
 *
 * Each model lives under `files/asr/<id>`; `.ready` marks a complete
 * install, and a download lands in a temporary folder first, so a torn
 * one never looks installed.
 */
data class SherpaModel(
    val id: String,
    val arch: AsrArch,
    val label: String,
    val blurb: String,
    val repo: String,
    val files: List<ModelFile>,
    /** Explicit language codes this model accepts; empty means automatic detection. */
    val languages: List<String> = emptyList(),
    /** Whether sherpa-onnx returns reliable token/word timestamps for word-level talk-cut. */
    val hasWordTimestamps: Boolean = true,
    /** Recommended device RAM floor in GB (4 for entry phones, 7+ for flagships like 8 Gen 2). */
    val minRamGb: Int = 4,
    val englishOnly: Boolean = false,
) {
    val totalBytes: Long get() = files.sumOf { it.bytes }
    val languageHint: Boolean get() = languages.isNotEmpty()
}

data class ModelFile(val path: String, val bytes: Long, val sha256: String = "")

object SherpaModels {
    const val FIRERED2 = "firered2-ctc"
    const val SENSEVOICE = "sensevoice"
    const val QWEN3 = "qwen3-asr"
    const val PARAKEET = "parakeet-en"
    private const val PARALLEL_FROM = 64L * 1000 * 1000

    val ALL: List<SherpaModel> = listOf(
        SherpaModel(
            id = FIRERED2,
            arch = AsrArch.FireRedCtc,
            label = "FireRed v2 中英全能",
            blurb = "中英双语高精度，自带逐字时间戳，适合字幕与剪口播（推荐 8GB+ 机型）。约 776 MB 下载。",
            repo = "csukuangfj2/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25",
            files = listOf(
                ModelFile("model.int8.onnx", 775_861_420),
                ModelFile("tokens.txt", 79_172),
            ),
            languages = emptyList(),
            hasWordTimestamps = true,
            minRamGb = 7,
        ),
        SherpaModel(
            id = SENSEVOICE,
            arch = AsrArch.SenseVoice,
            label = "SenseVoice 轻量快读",
            blurb = "中英日韩粤，轻量极速且自带逐字时间戳，低配机首选。约 238 MB 下载。",
            repo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09",
            files = listOf(
                ModelFile("model.int8.onnx", 237_115_547),
                ModelFile("tokens.txt", 315_894),
            ),
            languages = listOf("zh", "yue", "en", "ja", "ko"),
            hasWordTimestamps = true,
            minRamGb = 4,
        ),
        SherpaModel(
            id = QWEN3,
            arch = AsrArch.Qwen3,
            label = "Qwen3-ASR 方言高精",
            blurb = "三十多种语言与汉语方言，纯字幕极准；无逐字时间，剪口播仅支持整句。约 986 MB 下载。",
            repo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            files = listOf(
                ModelFile("conv_frontend.onnx", 44_148_281),
                ModelFile("encoder.int8.onnx", 182_491_662),
                ModelFile("decoder.int8.onnx", 755_914_231),
                ModelFile("tokenizer/vocab.json", 2_776_833),
                ModelFile("tokenizer/merges.txt", 1_671_853),
                ModelFile("tokenizer/tokenizer_config.json", 12_487),
            ),
            languages = emptyList(),
            hasWordTimestamps = false,
            minRamGb = 7,
        ),
        SherpaModel(
            id = PARAKEET,
            arch = AsrArch.Transducer,
            label = "Parakeet 英文高精",
            blurb = "纯英文与欧语高精度，自带标点大小写与逐字时间戳，极速。约 670 MB 下载。",
            repo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            files = listOf(
                ModelFile(
                    "tokens.txt",
                    93_939,
                    "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
                ),
                ModelFile(
                    "joiner.int8.onnx",
                    6_355_277,
                    "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
                ),
                ModelFile(
                    "decoder.int8.onnx",
                    11_845_274,
                    "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
                ),
                ModelFile(
                    "encoder.int8.onnx",
                    652_282_294,
                    "1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479",
                ),
            ),
            languages = emptyList(),
            hasWordTimestamps = true,
            minRamGb = 7,
            englishOnly = true,
        ),
    )

    /**
     * Unified flagship-RAM threshold across Kotlin and Rust (`cutout.rs`):
     * nominal 8 GB Android phones report ~7.2–7.6 GiB in `MemoryInfo.totalMem`,
     * while 6 GB phones (e.g. Redmi 10X) report ~5.4–5.6 GiB.
     */
    const val HIGH_RAM_BYTES = 7_000_000L * 1024L

    fun find(id: String): SherpaModel? = ALL.firstOrNull { it.id == id }

    /** Total physical RAM in GiB (rounded down); falls back to 4 when unavailable. */
    fun deviceRamGb(context: Context): Int = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching 4
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        (info.totalMem / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(1)
    }.getOrDefault(4)

    /** True on nominal 8 GB+ devices (e.g. Snapdragon 8 Gen 2) where heavy AI models are enabled. */
    fun isHighRamDevice(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem >= HIGH_RAM_BYTES
    }.getOrDefault(false)

    /** Best default model id for this phone's RAM tier (8G2+ -> FireRed v2, entry -> SenseVoice). */
    fun recommendedId(context: Context): String = recommendedIdForRam(if (isHighRamDevice(context)) 8 else deviceRamGb(context))

    internal fun recommendedIdForRam(ramGb: Int): String =
        if (ramGb >= 7) FIRERED2 else SENSEVOICE

    /**
     * Models shown to the user for a device's RAM tier: devices under 8 GB RAM
     * hide un-downloaded heavy models to prevent OOM crashes, while keeping any
     * previously installed model visible so the user can still delete it.
     */
    internal fun availableForRam(ramGb: Int, installedIds: Set<String> = emptySet()): List<SherpaModel> =
        ALL.filter { ramGb >= it.minRamGb || it.id in installedIds }

    /**
     * Picks the best already-downloaded model for the current device and task.
     * When [requireWordTimestamps] is true (TalkCut), models with exact word
     * timestamps are always preferred over sentence-only models like Qwen3-ASR.
     */
    fun preferredInstalled(
        context: Context,
        models: List<ModelInfo>,
        requireWordTimestamps: Boolean = false,
    ): ModelInfo? = preferredInstalledForRam(deviceRamGb(context), models, requireWordTimestamps)

    internal fun preferredInstalledForRam(
        ramGb: Int,
        models: List<ModelInfo>,
        requireWordTimestamps: Boolean = false,
    ): ModelInfo? {
        val installed = models.filter { it.downloaded }
        if (installed.isEmpty()) return null
        val recommended = recommendedIdForRam(ramGb)
        val pool = if (requireWordTimestamps) {
            installed.filter { it.hasWordTimestamps }.ifEmpty { installed }
        } else {
            installed
        }
        return pool.firstOrNull { it.id == recommended }
            ?: pool.firstOrNull { it.id == FIRERED2 }
            ?: pool.firstOrNull { it.id == SENSEVOICE }
            ?: pool.first()
    }

    fun root(context: Context): File = File(context.filesDir, "asr")

    fun dir(context: Context, model: SherpaModel): File = File(root(context), model.id)

    fun installed(context: Context, model: SherpaModel): Boolean =
        File(dir(context, model), ".ready").isFile && model.files.all { File(dir(context, model), it.path).isFile }

    /** The catalog as the model pickers see it (gated by device RAM tier). */
    fun entries(context: Context): List<ModelInfo> {
        val ramTier = if (isHighRamDevice(context)) 8 else deviceRamGb(context)
        val installedIds = ALL.filter { installed(context, it) }.mapTo(HashSet()) { it.id }
        return availableForRam(ramTier, installedIds).map { model ->
            ModelInfo(
                id = model.id,
                label = model.label,
                blurb = model.blurb,
                family = "sherpa",
                englishOnly = model.englishOnly,
                sizeBytes = model.totalBytes,
                downloaded = model.id in installedIds,
            )
        }
    }

    /** The VAD model the engine ships, copied beside the recognisers the first time it is wanted. */
    fun vad(context: Context): File {
        val target = File(root(context), "silero_vad.onnx")
        if (!target.isFile || target.length() == 0L) {
            target.parentFile?.mkdirs()
            context.assets.open("asr/silero_vad.onnx").use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
        }
        return target
    }

    /**
     * Downloads [model] into its final folder. [progress] receives bytes
     * received, bytes expected, and whether the work has moved on to
     * checking the files.
     */
    fun install(context: Context, model: SherpaModel, progress: (Long, Long, Boolean) -> Unit) {
        val root = root(context).apply { mkdirs() }
        val target = dir(context, model)
        val needed = model.totalBytes + 64_000_000
        val free = StatFs(root.absolutePath).availableBytes
        if (free < needed) {
            throw IOException("存储空间不足：这个模型需要约 ${needed / 1_000_000} MB，当前可用 ${free / 1_000_000} MB。")
        }

        val staging = File(root, "${model.id}.tmp")
        staging.deleteRecursively()
        staging.mkdirs()
        val total = model.totalBytes
        var done = 0L
        try {
            for (file in model.files) {
                checkCancelled()
                val destination = File(staging, file.path)
                download(model, file, destination) { received ->
                    progress(done + received, total, false)
                }
                done += file.bytes
                progress(done, total, false)
            }
            progress(total, total, true)
            val missing = model.files.filterNot { File(staging, it.path).isFile }
            if (missing.isNotEmpty()) throw IOException("模型文件不完整：${missing.joinToString { it.path }}。请重新下载。")
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("无法把模型放到 ${target.absolutePath}。")
            File(target, ".ready").writeText("1")
        } finally {
            staging.deleteRecursively()
        }
    }

    fun remove(context: Context, model: SherpaModel) {
        dir(context, model).deleteRecursively()
    }

    private fun checkCancelled() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("下载已取消。")
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun download(model: SherpaModel, file: ModelFile, destination: File, progress: (Long) -> Unit) {
        var last: IOException? = null
        for (url in mirrors(model, file.path)) {
            checkCancelled()
            destination.delete()
            if (file.bytes >= PARALLEL_FROM) {
                try {
                    downloadInParts(url, file, destination, progress)
                    return
                } catch (error: IOException) {
                    last = error
                    destination.delete()
                } catch (error: ExecutionException) {
                    if (error.cause is InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw InterruptedException("下载已取消。")
                    }
                    last = IOException(error.cause?.message ?: "分块下载失败。", error.cause)
                    destination.delete()
                } catch (error: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw error
                }
                // The mirror throttles or drops one of several connections:
                // one stream from the same mirror is slower but gets there.
            }
            try {
                downloadWhole(url, file, destination, progress)
                return
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            } catch (error: IOException) {
                last = error
                destination.delete()
            }
        }
        throw IOException("下载 ${file.path} 失败：${last?.message ?: "网络不可用"}")
    }

    private fun downloadWhole(url: String, file: ModelFile, destination: File, progress: (Long) -> Unit) {
        destination.parentFile?.mkdirs()
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("服务器没有返回内容。")
            var received = 0L
            var reported = 0L
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        received += read
                        if (received - reported >= 1_000_000) {
                            reported = received
                            progress(received)
                        }
                    }
                }
            }
        }
        verifyFile(file, destination)
    }

    /** Four connections asking for byte ranges: mirrors throttle one stream, not four. */
    private fun downloadInParts(url: String, file: ModelFile, destination: File, progress: (Long) -> Unit) {
        val parts = 4
        val size = file.bytes
        val share = (size + parts - 1) / parts
        val pool = Executors.newFixedThreadPool(parts)
        val pieces = (0 until parts).map { File(destination.path + ".part$it") }
        val received = AtomicLong(0)
        destination.parentFile?.mkdirs()
        try {
            val jobs = (0 until parts).map { index ->
                pool.submit(Callable {
                    val from = index * share
                    val to = minOf(from + share, size) - 1
                    val expected = to - from + 1
                    val piece = pieces[index]
                    var lastError: IOException? = null
                    for (attempt in 0 until 3) {
                        checkCancelled()
                        var wrote = 0L
                        try {
                            piece.delete()
                            val request = Request.Builder().url(url)
                                .header("Range", "bytes=$from-$to")
                                .build()
                            client.newCall(request).execute().use { response ->
                                if (response.code != 206) throw IOException("服务器不支持分块下载（HTTP ${response.code}）。")
                                val body = response.body ?: throw IOException("服务器没有返回内容。")
                                var reported = 0L
                                body.byteStream().use { input ->
                                    FileOutputStream(piece).use { output ->
                                        val buffer = ByteArray(1 shl 16)
                                        while (true) {
                                            checkCancelled()
                                            val read = input.read(buffer)
                                            if (read < 0) break
                                            output.write(buffer, 0, read)
                                            wrote += read
                                            val now = received.addAndGet(read.toLong())
                                            if (now - reported >= 1_000_000) {
                                                reported = now
                                                progress(now)
                                            }
                                        }
                                    }
                                }
                            }
                            if (wrote != expected) throw IOException("分块 ${index + 1} 不完整。")
                            return@Callable piece
                        } catch (error: IOException) {
                            lastError = error
                            // This attempt's bytes no longer count; the retry
                            // starts the piece again from its first byte.
                            received.addAndGet(-wrote)
                            if (attempt < 2) Thread.sleep(1_000L * (attempt + 1)) else throw error
                        }
                    }
                    throw lastError ?: IOException("分块 ${index + 1} 失败。")
                })
            }
            val ordered = jobs.map { it.get() }
            FileOutputStream(destination).use { output ->
                for (piece in ordered) piece.inputStream().use { it.copyTo(output) }
            }
            verifyFile(file, destination)
        } finally {
            pool.shutdownNow()
            pieces.forEach { it.delete() }
        }
    }

    private fun verifyFile(file: ModelFile, destination: File) {
        if (file.bytes > 0 && destination.length() != file.bytes) {
            throw IOException("文件不完整：${file.path} 应为 ${file.bytes} 字节，实际 ${destination.length()}。")
        }
        if (file.sha256.isNotEmpty()) {
            val actual = sha256Of(destination)
            if (!actual.equals(file.sha256, ignoreCase = true)) {
                throw IOException("文件校验失败：${file.path} 哈希不匹配，请重新下载。")
            }
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                checkCancelled()
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The mirrors tried, in order: the China-facing one first, then HuggingFace itself. */
    private fun mirrors(model: SherpaModel, path: String): List<String> = listOf(
        "https://hf-mirror.com/${model.repo}/resolve/main/$path",
        "https://huggingface.co/${model.repo}/resolve/main/$path",
    )
}
