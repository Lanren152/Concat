// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.concat.editor.api.ApiEvent
import app.concat.editor.api.ConcatApi
import app.concat.editor.api.ErrorMessages
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A choice on the export sheet. */
data class ExportPreset(val label: String, val shortSide: Int, val crf: Int, val preset: String)

/** One-tap platform export preset shown above resolution choices (F-W10). */
data class PlatformExportScene(
    val label: String,
    val detail: String,
    val presetIndex: Int,
    val codec: String,
    val fps: Int?,
)

val PLATFORM_EXPORT_SCENES = listOf(
    PlatformExportScene("抖音 / 快手", "1080p · 60fps · H.264 流畅", presetIndex = 1, codec = "h264", fps = 60),
    PlatformExportScene("小红书 / B站", "1080p 高清 · 原帧率 · H.264", presetIndex = 2, codec = "h264", fps = null),
    PlatformExportScene("微信小体积", "720p · 30fps · 传输快体积小", presetIndex = 0, codec = "h264", fps = 30),
    PlatformExportScene("4K 原画", "4K · HEVC 高压缩比", presetIndex = 3, codec = "hevc", fps = null),
)

/** How the file is encoded: the chips beside the preset. */
data class ExportOptions(
    val codec: String = "h264",
    val fps: Int? = null,
    val tenBit: Boolean = false,
    val colorRange: String = "limited",
    /** For an HDR timeline: true keeps it HDR, false tone-maps to SDR, null leaves the engine's default. */
    val hdr: Boolean? = null,
    /** F-W10: Export mixed audio only as an M4A file published to Music/Concat. */
    val audioOnly: Boolean = false,
)

val EXPORT_PRESETS = listOf(
    ExportPreset("720p", 720, 23, "veryfast"),
    ExportPreset("1080p", 1080, 20, "medium"),
    ExportPreset("1080p 高清", 1080, 17, "slow"),
    ExportPreset("4K", 2160, 20, "medium"),
)

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(
        val job: String,
        val title: String,
        val stage: String,
        val fraction: Float,
        /** The project folder being rendered; deleting it would break it. */
        val projectPath: String = "",
        val audioOnly: Boolean = false,
        val finalizing: Boolean = false,
    ) : ExportState
    data class Done(
        val title: String,
        val file: File,
        val published: Uri?,
        val note: String?,
        val audioOnly: Boolean = false,
    ) : ExportState
    data class Failed(val title: String, val message: String, val cancelled: Boolean) : ExportState
}

/**
 * The one export a process runs, as the sheet and the foreground service
 * both see it: `export.run`, then the job's events, then the file
 * published to Movies/Concat. Lives in the application, so it outlives
 * the editor screen and the activity.
 */
class ExportManager(private val context: Context, private val api: ConcatApi, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state

    /** Events for a job whose `export.run` reply has not come back yet. */
    private val early = HashMap<String, ApiEvent>()

    init {
        // A crash or a kill mid-export leaves its file in the cache, and
        // the sheet that could have shared it is gone with the process.
        runCatching {
            File(context.cacheDir, "exports").listFiles()?.forEach { it.delete() }
        }
        scope.launch { api.events.collect { handle(it) } }
    }

    private fun handle(event: ApiEvent) = synchronized(this) {
        val running = _state.value as? ExportState.Running
        if (running == null || event.job != running.job) {
            // An engine may report before the reply naming the job lands;
            // the last word on each job is kept for that moment.
            if (early.size > 8) early.clear()
            early[event.job] = event
            return@synchronized
        }
        when (event) {
            is ApiEvent.Progress -> _state.value = running.copy(
                stage = if (running.audioOnly) "混音处理" else stageName(event.stage),
                fraction = if (event.total > 0) (event.frame.toFloat() / event.total).coerceIn(0f, 1f) else running.fraction,
            )
            is ApiEvent.Analysing -> _state.value = running.copy(stage = stageName(event.what), fraction = event.fraction.toFloat())
            is ApiEvent.Done -> finish(running.title, File(event.output), running.audioOnly)
            is ApiEvent.Failed -> _state.value = ExportState.Failed(
                running.title,
                ErrorMessages.zh(event.message, event.code, "导出未完成，请重试。"),
                cancelled = event.code == "cancelled",
            )
        }
    }

    /** Starts rendering [path] at [preset] and [options]; the frame keeps the timeline's shape. */
    suspend fun start(path: String, title: String, width: Int, height: Int, preset: ExportPreset, options: ExportOptions = ExportOptions()): Result<Unit> {
        if (_state.value is ExportState.Running) return Result.failure(IllegalStateException("已有导出在进行。"))
        val audioOnly = options.audioOnly
        val (w, h) = if (audioOnly) sized(width, height, 240) else sized(width, height, preset.shortSide)
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safe = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifBlank { "Concat" }
        val output = File(dir, "$safe-${System.currentTimeMillis()}.mp4")
        return try {
            val job = api.exportRun(
                path,
                output.absolutePath,
                w,
                h,
                if (audioOnly) 35 else preset.crf,
                if (audioOnly) "veryfast" else preset.preset,
                codec = if (audioOnly) "h264" else options.codec,
                tenBit = if (audioOnly) false else options.tenBit,
                colorRange = if (audioOnly) "limited" else options.colorRange,
                fps = if (audioOnly) 15 else options.fps,
                hdr = if (audioOnly) false else options.hdr,
            )
            val caught = synchronized(this) {
                _state.value = ExportState.Running(job, title, if (audioOnly) "准备混音" else "starting", 0f, path, audioOnly = audioOnly)
                early.remove(job)
            }
            caught?.let(::handle)
            ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java))
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    fun cancel() {
        val running = _state.value as? ExportState.Running ?: return
        if (running.finalizing) return
        scope.launch {
            try {
                api.exportCancel(running.job)
            } catch (error: Exception) {
                Log.w(TAG, "cancel refused", error)
            }
        }
    }

    /** Back to nothing, once the sheet has shown how it ended. */
    fun dismiss() {
        if (_state.value !is ExportState.Running) _state.value = ExportState.Idle
    }

    private fun finish(title: String, file: File, audioOnly: Boolean) {
        // P2-3: Immediately reflect post-processing stage so users know rendering finished and muxing/saving is underway.
        (_state.value as? ExportState.Running)?.let { running ->
            _state.value = running.copy(
                stage = if (audioOnly) "正在封装 M4A 音频" else "正在保存到相册",
                fraction = 1f,
                finalizing = true,
            )
        }
        scope.launch {
            if (audioOnly) {
                val m4a = File(file.parentFile, file.nameWithoutExtension + ".m4a")
                val extracted = withContext(Dispatchers.IO) {
                    runCatching { extractAudioTrackToM4a(file, m4a) }
                }
                runCatching { file.delete() }
                if (extracted.isFailure) {
                    runCatching { m4a.delete() }
                    val msg = ErrorMessages.zh(extracted.exceptionOrNull()?.message, fallback = "工程中没有可导出的音频轨道。")
                    _state.value = ExportState.Failed(title, msg, cancelled = false)
                    return@launch
                }
                val (uri, note) = withContext(Dispatchers.IO) {
                    try {
                        publishAudio(m4a, title) to "已保存到 Music/Concat"
                    } catch (error: Exception) {
                        Log.w(TAG, "could not publish audio ${m4a.name}", error)
                        null to "仅保存在应用内：${error.message}"
                    }
                }
                _state.value = ExportState.Done(title, m4a, uri, note, audioOnly = true)
                if (uri != null) runCatching { m4a.delete() }
                return@launch
            }
            val (uri, note) = withContext(Dispatchers.IO) {
                try {
                    publish(file, title) to null
                } catch (error: Exception) {
                    Log.w(TAG, "could not publish ${file.name}", error)
                    null to "仅保存在应用内：${error.message}"
                }
            }
            _state.value = ExportState.Done(title, file, uri, note, audioOnly = false)
            // Once the gallery holds it, the cache copy is dead weight:
            // exports used to pile up in cacheDir forever.
            if (uri != null) runCatching { file.delete() }
        }
    }

    /** Losslessly remuxes the AAC audio track from [sourceMp4] into a pure [targetM4a]. */
    private fun extractAudioTrackToM4a(sourceMp4: File, targetM4a: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(sourceMp4.absolutePath)
            var audioTrack = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || audioFormat == null) error("no audio track in rendered export")
            extractor.selectTrack(audioTrack)
            muxer = MediaMuxer(targetM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(audioFormat)
            muxer.start()
            val maxInput = runCatching { audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(256 * 1024)
            val buffer = ByteBuffer.allocate(maxOf(maxInput, 256 * 1024))
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(dstTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Copies the M4A file into Music/Concat, where audio players find it. */
    private fun publishAudio(file: File, title: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Concat")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                val music = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Concat").apply { mkdirs() }
                @Suppress("DEPRECATION")
                put(MediaStore.Audio.Media.DATA, File(music, file.name).absolutePath)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val uri = resolver.insert(collection, values) ?: error("媒体库未创建音频条目")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 20) } }
                ?: error("媒体库无法打开音频条目")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
        return uri
    }

    /** Copies the file into Movies/Concat, where the gallery finds it. */
    private fun publish(file: File, title: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.TITLE, title)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Concat")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else {
                // Before scoped storage the row names its file, which needs
                // WRITE_EXTERNAL_STORAGE (declared up to API 28).
                @Suppress("DEPRECATION")
                val movies = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Concat").apply { mkdirs() }
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, File(movies, file.name).absolutePath)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val uri = resolver.insert(collection, values) ?: error("媒体库未创建条目")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 20) } }
                ?: error("媒体库无法打开条目")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
        return uri
    }

    /** The share sheet for a finished export: its gallery entry, or the app's own copy. */
    fun shareIntent(done: ExportState.Done): Intent {
        val uri = done.published
            ?: FileProvider.getUriForFile(context, "${context.packageName}.files", done.file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (done.audioOnly) "audio/mp4" else "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, if (done.audioOnly) "分享音频" else "分享视频")
    }

    private companion object {
        const val TAG = "concat-export"

        /** The engine's stage names, as the sheet and the notification say them. */
        fun stageName(stage: String): String = when (stage) {
            "stabilize" -> "稳定画面"
            "cutout" -> "分析抠像"
            else -> stage
        }

        /** The timeline's shape with its short side at [short], both even. */
        fun sized(width: Int, height: Int, short: Int): Pair<Int, Int> {
            if (width <= 0 || height <= 0) return 1080 to 1920
            val scale = short.toDouble() / minOf(width, height)
            fun even(v: Double) = (Math.round(v / 2) * 2).toInt().coerceAtLeast(2)
            return even(width * scale) to even(height * scale)
        }
    }
}
