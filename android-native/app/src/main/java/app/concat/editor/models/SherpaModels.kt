// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah
//
// sherpa-onnx is Apache-2.0. The models keep their own terms: SenseVoice's
// weights are under the FunAudioLLM Model License, Qwen3-ASR's under
// Apache-2.0, and Silero VAD's under MIT.

package app.concat.editor.models

import android.content.Context
import android.os.StatFs
import app.concat.editor.api.ModelInfo
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The speech models that run beside the engine instead of inside it:
 * sherpa-onnx's SenseVoice and Qwen3-ASR, fetched file by file from
 * HuggingFace's mirror and then from HuggingFace itself. GitHub's release
 * archives are not used: on a phone in China that connection often hangs
 * before a byte arrives.
 *
 * Each model lives under `files/asr/<id>`; `.ready` marks a complete
 * install, and a download lands in a temporary folder first, so a torn
 * one never looks installed.
 */
data class SherpaModel(
    val id: String,
    val repo: String,
    val files: List<ModelFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.bytes }
}

data class ModelFile(val path: String, val bytes: Long)

object SherpaModels {
    const val SENSEVOICE = "sensevoice"
    const val QWEN3 = "qwen3-asr"
    private const val PARALLEL_FROM = 64L * 1000 * 1000

    val ALL: List<SherpaModel> = listOf(
        SherpaModel(
            id = SENSEVOICE,
            repo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09",
            files = listOf(
                ModelFile("model.int8.onnx", 237_115_547),
                ModelFile("tokens.txt", 315_894),
            ),
        ),
        SherpaModel(
            id = QWEN3,
            repo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            files = listOf(
                ModelFile("conv_frontend.onnx", 44_148_281),
                ModelFile("encoder.int8.onnx", 182_491_662),
                ModelFile("decoder.int8.onnx", 755_914_231),
                ModelFile("tokenizer/vocab.json", 2_776_833),
                ModelFile("tokenizer/merges.txt", 1_671_853),
                ModelFile("tokenizer/tokenizer_config.json", 12_487),
            ),
        ),
    )

    fun find(id: String): SherpaModel? = ALL.firstOrNull { it.id == id }

    fun root(context: Context): File = File(context.filesDir, "asr")

    fun dir(context: Context, model: SherpaModel): File = File(root(context), model.id)

    fun installed(context: Context, model: SherpaModel): Boolean =
        File(dir(context, model), ".ready").isFile && model.files.all { File(dir(context, model), it.path).isFile }

    /** The catalog as the model pickers see it. */
    fun entries(context: Context): List<ModelInfo> = ALL.map { model ->
        ModelInfo(
            id = model.id,
            label = model.id,
            blurb = "",
            family = "sherpa",
            englishOnly = false,
            sizeBytes = model.totalBytes,
            downloaded = installed(context, model),
        )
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

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun download(model: SherpaModel, file: ModelFile, destination: File, progress: (Long) -> Unit) {
        var last: IOException? = null
        for (url in mirrors(model, file.path)) {
            destination.delete()
            if (file.bytes >= PARALLEL_FROM) {
                try {
                    downloadInParts(url, file, destination, progress)
                    return
                } catch (error: IOException) {
                    last = error
                    destination.delete()
                } catch (error: ExecutionException) {
                    last = IOException(error.cause?.message ?: "分块下载失败。", error.cause)
                    destination.delete()
                } catch (error: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("下载被中断。", error)
                }
                // The mirror throttles or drops one of several connections:
                // one stream from the same mirror is slower but gets there.
            }
            try {
                downloadWhole(url, file, destination, progress)
                return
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
        checkSize(file, destination)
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
            checkSize(file, destination)
        } finally {
            pool.shutdownNow()
            pieces.forEach { it.delete() }
        }
    }

    private fun checkSize(file: ModelFile, destination: File) {
        if (file.bytes > 0 && destination.length() != file.bytes) {
            throw IOException("文件不完整：${file.path} 应为 ${file.bytes} 字节，实际 ${destination.length()}。")
        }
    }

    /** The mirrors tried, in order: the China-facing one first, then HuggingFace itself. */
    private fun mirrors(model: SherpaModel, path: String): List<String> = listOf(
        "https://hf-mirror.com/${model.repo}/resolve/main/$path",
        "https://huggingface.co/${model.repo}/resolve/main/$path",
    )
}
