// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.concat.editor.ConcatApplication
import app.concat.editor.api.JobTracker
import app.concat.editor.api.errorMessage
import app.concat.editor.api.wasCancelled
import app.concat.editor.cloud.EdgeTts
import app.concat.editor.concat
import app.concat.editor.speech.MsEmbeddedTts
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.OptionRow
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import androidx.compose.foundation.border
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class SpeechUi(
    val text: String = "",
    /** Which engine reads: "embedded" (offline Microsoft), "edge" (online), "cloud" (MiMo), or "system". */
    val source: String = "embedded",
    val msVoice: String = MsEmbeddedTts.DEFAULT.folder,
    val edgeVoice: String = EdgeTts.DEFAULT.id,
    val speed: Float = 1f,
    val cloudVoice: String = "mimo_default",
    /** Whether a Xiaomi MiMo key is on file, read when the sheet opens. */
    val cloudReady: Boolean = false,
    val running: Boolean = false,
    /** The voice being auditioned, by its Chinese label; null when nothing plays. */
    val previewing: String? = null,
    val stage: String = "",
    val fraction: Float = 0f,
    /** The title clip this sheet reads for; null for free text. */
    val textClip: String? = null,
    /** Whether [textClip] already has a read-aloud sound linked to it. */
    val linked: Boolean = false,
    /** The title's words changed after its sound was made. */
    val stale: Boolean = false,
    val error: String? = null,
    val note: String? = null,
)

/**
 * Text read aloud, from Microsoft's embedded voices (the default, fully
 * offline), Microsoft's free online read-aloud voices, Xiaomi MiMo's cloud,
 * or the phone's own TTS engine; the file it makes is imported and placed at
 * the playhead as it was when the button was pressed. Every voice is
 * auditioned first: one short line, cached after the first time.
 */
class SpeechViewModel(application: Application, private val path: String) : AndroidViewModel(application) {
    private val api = application.concat.api
    private val _ui = MutableStateFlow(SpeechUi(cloudVoice = app.concat.editor.cloud.MiMoTts.voice(application)))
    val ui: StateFlow<SpeechUi> = _ui
    private val tracker = JobTracker("speech", ::handle)
    private var editor: EditorViewModel? = null
    private var at = 0.0
    private var finished: (() -> Unit)? = null
    private var cloudJob: Job? = null
    private var msJob: Job? = null
    private var previewJob: Job? = null
    private var player: MediaPlayer? = null
    private var systemTarget: String? = null
    /** A reread in flight, one line or a run of changed lines. */
    private var rereadJob: Job? = null

    init {
        viewModelScope.launch { api.rawEvents.collect { tracker.offer(it) } }
    }

    private fun app() = getApplication<ConcatApplication>()

    private fun handle(event: JSONObject) {
        when (event.optString("event")) {
            "speech.progress" -> _ui.update { it.copy(stage = event.optString("stage"), fraction = event.optDouble("fraction", 0.0).toFloat()) }
            "speech.done" -> {
                tracker.stop()
                val spoken = _ui.value.text
                _ui.update { it.copy(running = false, text = "") }
                val file = event.optString("file")
                val target = systemTarget
                systemTarget = null
                if (target != null && file.isNotBlank()) {
                    val linked = editor?.speechWillReplace(target) == true
                    val seconds = editor?.placeSpeechForText(target, File(file), "system", "system", spoken) ?: 0.0
                    val howLong = if (seconds >= 0.5) "，时长 ${seconds.roundToInt()} 秒" else ""
                    _ui.update { it.copy(linked = true, stale = false, note = if (linked) "已替换朗读音频$howLong，放在原处。" else "已生成朗读音频$howLong。") }
                    editor?.announce(if (linked) "朗读音频已替换$howLong。" else "朗读音频已生成$howLong。")
                } else {
                    editor?.placeSpeechFree(File(file), at, "system", "system", spoken)
                }
                finished?.invoke()
                finished = null
            }
            "speech.failed" -> {
                tracker.stop()
                systemTarget = null
                _ui.update { it.copy(running = false, error = if (event.wasCancelled()) null else event.errorMessage()) }
            }
        }
    }

    fun setText(text: String) = _ui.update { it.copy(text = text) }
    fun setSource(source: String) = _ui.update { it.copy(source = source) }
    fun chooseMsVoice(folder: String) = _ui.update { it.copy(msVoice = folder) }
    fun chooseEdgeVoice(id: String) = _ui.update { it.copy(edgeVoice = id) }
    fun setSpeed(speed: Float) = _ui.update { it.copy(speed = speed) }
    fun setCloudVoice(voice: String) {
        app.concat.editor.cloud.MiMoTts.setVoice(app(), voice)
        _ui.update { it.copy(cloudVoice = voice) }
    }

    /** Re-reads whether a key is on file: the settings page may have just set one. */
    fun refreshCloud() = _ui.update { it.copy(cloudReady = app.concat.editor.cloud.MiMoTts.hasKey(app())) }

    /**
     * Points the sheet at a title clip: fills in its words, the voice its
     * sound was made with, and whether the words changed since. A null
     * target is free text, as the "文字转语音" menu opens it.
     */
    fun target(editor: EditorViewModel, key: String?) {
        if (key == null) {
            _ui.update { ui ->
                ui.copy(
                    text = if (ui.textClip != null) "" else ui.text,
                    textClip = null,
                    linked = false,
                    stale = false,
                    note = null,
                    error = null,
                )
            }
            return
        }
        // A sound made from free text is linked under its own id; its
        // title may be long gone, and the link still holds the words.
        val clip = editor.ui.value.view?.clip(key)
        val link = editor.speechLink(key)
        val sound = key.removePrefix("audio:").takeIf { key.startsWith("audio:") }
            ?.let { editor.ui.value.view?.clip(it) }
        if (clip == null && link == null && sound == null) {
            _ui.update { it.copy(textClip = null, linked = false, stale = false, note = null) }
            return
        }
        val written = clip?.text?.optString("content").orEmpty()
        val words = written.ifBlank { link?.text.orEmpty() }
        _ui.update { ui ->
            val source = link?.source?.takeIf { it in SOURCES } ?: ui.source
            ui.copy(
                textClip = key,
                // A legacy sound has no words on file: the first voice
                // typed here is what it will be replaced with.
                text = if (link == null && clip == null) "" else words.ifBlank { ui.text },
                source = source,
                linked = link != null,
                stale = clip != null && link != null && link.text != written,
                msVoice = if (source == "embedded" && link != null) link.voice else ui.msVoice,
                edgeVoice = if (source == "edge" && link != null) link.voice else ui.edgeVoice,
                cloudVoice = if (source == "cloud" && link != null) link.voice else ui.cloudVoice,
                error = null,
                note = null,
            )
        }
    }

    /** The start button: whichever source is chosen reads the text. */
    fun speak(editor: EditorViewModel, done: () -> Unit) {
        if (_ui.value.text.isBlank()) return
        when (_ui.value.source) {
            "embedded" -> speakEmbedded(editor, done)
            "edge" -> speakEdge(editor, done)
            "cloud" -> speakCloud(editor, done)
            else -> speakSystem(editor, done)
        }
    }

    /** Microsoft's free read-aloud voice: text out, mp3 back, no key. */
    private fun speakEdge(editor: EditorViewModel, done: () -> Unit) {
        val now = _ui.value
        this.editor = editor
        at = editor.playhead.value
        finished = done
        _ui.update { it.copy(running = true, stage = "正在请求微软语音", fraction = 0f, error = null, note = null) }
        editor.announce("正在请求微软语音，请稍候。")
        cloudJob = viewModelScope.launch {
            try {
                val audio = EdgeTts.synthesize(now.text.trim(), now.edgeVoice, now.speed)
                val target = now.textClip
                val linked = target != null && editor.speechWillReplace(target)
                val seconds = if (target != null) {
                    editor.placeSpeechBytes(target, audio, "mp3", "微软语音", "edge", now.edgeVoice, now.text.trim())
                } else {
                    editor.placeSpeechFree(audio, "mp3", at, "edge", now.edgeVoice, now.text.trim(), "微软语音")
                }
                val howLong = if (seconds >= 0.5) "，时长 ${seconds.roundToInt()} 秒" else ""
                val size = "${(audio.size + 1023) / 1024} KB"
                val note = if (linked) "已替换朗读音频$howLong（$size），放在原处。" else "已生成微软语音$howLong（$size），放在当前位置。"
                _ui.update { it.copy(running = false, text = "", stage = "", note = note, linked = target != null, stale = false) }
                editor.announce(if (linked) "朗读音频已替换$howLong。" else "微软语音已生成$howLong，已放到当前位置。")
                finished?.invoke()
                finished = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: "微软语音失败。"
                _ui.update { it.copy(running = false, error = message) }
                editor.announce("微软语音失败：$message")
            }
        }
    }

    /** Microsoft's embedded voice: the model runs on the phone, offline. */
    private fun speakEmbedded(editor: EditorViewModel, done: () -> Unit) {
        val now = _ui.value
        val voice = MsEmbeddedTts.VOICES.firstOrNull { it.folder == now.msVoice } ?: MsEmbeddedTts.DEFAULT
        this.editor = editor
        at = editor.playhead.value
        finished = done
        val firstUse = !MsEmbeddedTts.ready(app(), voice)
        _ui.update {
            it.copy(
                running = true,
                stage = if (firstUse) "首次使用，正在解包语音" else "正在本机合成",
                fraction = 0f, error = null, note = null,
            )
        }
        editor.announce(if (firstUse) "首次使用，正在解包微软离线语音，请稍候。" else "正在用微软离线语音合成，请稍候。")
        msJob = viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val tmp = File(app().cacheDir, "ms-voice-${System.nanoTime()}.wav")
                    try {
                        MsEmbeddedTts.synthesize(app(), voice, now.speed, now.text.trim(), tmp)
                        tmp.readBytes()
                    } finally {
                        tmp.delete()
                    }
                }
                val target = now.textClip
                val linked = target != null && editor.speechWillReplace(target)
                val seconds = if (target != null) {
                    editor.placeSpeechBytes(target, bytes, "wav", "微软离线", "embedded", voice.folder, now.text.trim())
                } else {
                    editor.placeSpeechFree(bytes, "wav", at, "embedded", voice.folder, now.text.trim(), "微软离线")
                }
                val howLong = if (seconds >= 0.5) "，时长 ${seconds.roundToInt()} 秒" else ""
                val note = if (linked) "已替换朗读音频$howLong，放在原处。" else "已用微软离线语音生成$howLong，放在当前位置。"
                _ui.update { it.copy(running = false, text = "", stage = "", note = note, linked = target != null, stale = false) }
                editor.announce(if (linked) "朗读音频已替换$howLong。" else "微软离线语音已生成$howLong，已放到当前位置。")
                finished?.invoke()
                finished = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: "本机合成失败。"
                _ui.update { it.copy(running = false, error = message) }
                editor.announce("本机合成失败：$message")
            } finally {
                msJob = null
            }
        }
    }

    /** The phone's own TTS engine, through the engine's "system-voice" model. */
    private fun speakSystem(editor: EditorViewModel, done: () -> Unit) {
        val now = _ui.value
        this.editor = editor
        at = editor.playhead.value
        systemTarget = now.textClip
        finished = done
        _ui.update { it.copy(running = true, stage = "starting", fraction = 0f, error = null) }
        val voice = 3000
        viewModelScope.launch {
            try {
                tracker.expect()
                tracker.start(api.speechSpeak(path, now.text.trim(), "system-voice", voice, now.speed.toDouble()))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                tracker.stop()
                _ui.update { it.copy(running = false, error = error.message ?: "朗读没有启动。") }
            }
        }
    }

    /** The same words from Xiaomi MiMo's cloud, as mp3, then placed like any read-aloud. */
    private fun speakCloud(editor: EditorViewModel, done: () -> Unit) {
        val now = _ui.value
        val key = app.concat.editor.cloud.MiMoTts.key(app())
        if (key.isBlank()) {
            _ui.update { it.copy(error = "先在设置里填写小米 MiMo API Key。") }
            editor.announce("还没有填小米 MiMo API Key，云端语音无法生成。")
            return
        }
        this.editor = editor
        at = editor.playhead.value
        finished = done
        _ui.update { it.copy(running = true, stage = "正在请求云端语音", fraction = 0f, error = null, note = null) }
        editor.announce("正在请求小米云端语音，请稍候。")
        cloudJob = viewModelScope.launch {
            try {
                val audio = app.concat.editor.cloud.MiMoTts.synthesize(key, now.text.trim(), now.cloudVoice)
                val target = now.textClip
                val linked = target != null && editor.speechWillReplace(target)
                val seconds = if (target != null) {
                    editor.placeSpeechBytes(target, audio, "mp3", "云端语音", "cloud", now.cloudVoice, now.text.trim())
                } else {
                    editor.placeSpeechFree(audio, "mp3", at, "cloud", now.cloudVoice, now.text.trim(), "云端语音")
                }
                val howLong = if (seconds >= 0.5) "，时长 ${seconds.roundToInt()} 秒" else ""
                val size = "${(audio.size + 1023) / 1024} KB"
                val note = if (linked) "已替换朗读音频$howLong（$size），放在原处。" else "已生成云端语音$howLong（$size），放在当前位置。"
                _ui.update { it.copy(running = false, text = "", stage = "", note = note, linked = target != null, stale = false) }
                editor.announce(if (linked) "朗读音频已替换$howLong。" else "云端语音已生成$howLong，已放到当前位置。")
                finished?.invoke()
                finished = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: "云端语音失败。"
                _ui.update { it.copy(running = false, error = message) }
                editor.announce("云端语音失败：$message")
            }
        }
    }

    /** Auditions a Microsoft voice: one short line, cached after the first request. */
    fun previewEdge(editor: EditorViewModel, voice: EdgeTts.Voice) = preview(editor, voice.label) {
        val cache = File(app().cacheDir, "edge-${voice.id}.mp3")
        if (cache.isFile && cache.length() > 0) {
            cache
        } else {
            val bytes = EdgeTts.synthesize(MsEmbeddedTts.SAMPLE_TEXT, voice.id, 1f)
            cache.writeBytes(bytes)
            cache
        }
    }

    /** Auditions an offline Microsoft voice: one short line, cached after the first synthesis. */
    fun previewEmbedded(editor: EditorViewModel, voice: MsEmbeddedTts.Voice) = preview(editor, voice.label) {
        val cache = File(app().cacheDir, "ms-${voice.folder}.wav")
        if (cache.isFile && cache.length() > 0) {
            cache
        } else {
            MsEmbeddedTts.synthesize(app(), voice, 1f, MsEmbeddedTts.SAMPLE_TEXT, cache)
            cache
        }
    }

    /** Auditions the phone's voice: one short line, synthesised now. */
    fun previewSystem(editor: EditorViewModel) = preview(editor, "手机默认") {
        val file = File(app().cacheDir, "preview-system.wav")
        val voice = (app() as? ConcatApplication)?.phoneVoice
            ?: error("手机朗读还没有准备好。")
        voice.say(MsEmbeddedTts.SAMPLE_TEXT, file.absolutePath, 1f)?.let { error(it) }
        file
    }

    /** Auditions a MiMo voice: one short line through the cloud, billed like any request. */
    fun previewCloud(editor: EditorViewModel, id: String, label: String) {
        val key = app.concat.editor.cloud.MiMoTts.key(app())
        if (key.isBlank()) {
            _ui.update { it.copy(error = "先在设置里填写小米 MiMo API Key。") }
            editor.announce("还没有填小米 MiMo API Key。")
            return
        }
        preview(editor, label) {
            val audio = app.concat.editor.cloud.MiMoTts.synthesize(key, MsEmbeddedTts.SAMPLE_TEXT, id)
            File(app().cacheDir, "preview-cloud-${id}.mp3").apply { writeBytes(audio) }
        }
    }

    private fun preview(editor: EditorViewModel, label: String, work: suspend () -> File) {
        editor.pause()
        previewJob?.cancel()
        previewJob = null
        stopPlayback()
        _ui.update { it.copy(previewing = label, error = null, note = null) }
        editor.announce("正在试听 $label。")
        previewJob = viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { work() }
                play(file)
                _ui.update { it.copy(previewing = null, note = "正在试听 $label。") }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: "试听失败。"
                _ui.update { it.copy(previewing = null, error = message) }
                editor.announce("试听失败：$message")
            } finally {
                previewJob = null
            }
        }
    }

    private fun play(file: File) {
        stopPlayback()
        player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener {
                stopPlayback()
                _ui.update { it.copy(note = null) }
            }
            setOnErrorListener { _, _, _ ->
                stopPlayback()
                _ui.update { it.copy(note = null) }
                true
            }
            prepare()
            start()
        }
    }

    private fun stopPlayback() {
        val old = player ?: return
        player = null
        runCatching { old.stop() }
        old.release()
    }

    fun cancel() {
        stopPlayback()
        rereadJob?.let { job ->
            rereadJob = null
            job.cancel()
            _ui.update { it.copy(running = false, stage = "", fraction = 0f, note = "已取消重读。") }
            return
        }
        msJob?.let { job ->
            msJob = null
            finished = null
            job.cancel()
            _ui.update { it.copy(running = false) }
            return
        }
        cloudJob?.let { job ->
            cloudJob = null
            finished = null
            job.cancel()
            _ui.update { it.copy(running = false) }
            return
        }
        val job = tracker.job ?: return
        finished = null
        viewModelScope.launch {
            try {
                api.speechCancel(job)
            } catch (error: Exception) {
                tracker.stop()
                _ui.update { it.copy(running = false) }
            }
        }
    }

    /** The sheet closed: what finishes still lands, the sheet just is not there to close. */
    fun detach() {
        finished = null
        stopPlayback()
    }

    /**
     * Reads [id]'s current words again in the voice its sound was made
     * with, replacing it in place. The sheet stays closed: this is the
     * caption line's own "read again".
     */
    fun rereadOne(editor: EditorViewModel, id: String, words: String? = null) {
        val link = editor.speechLink(id) ?: return
        val text = (words ?: editor.ui.value.view?.clip(id)?.text?.optString("content")).orEmpty().trim()
        if (text.isBlank() || link.source == "system") return
        if (rereadJob?.isActive == true) {
            editor.say("正在重读，等这一轮完成。")
            return
        }
        rereadJob = viewModelScope.launch {
            _ui.update { it.copy(running = true, stage = "重读这一句", fraction = 0f, error = null) }
            editor.say("正在重读这一句。")
            try {
                val file = runCatching { speechFile(link, text) }.getOrNull()
                if (file == null) {
                    editor.say("这一句没有重读成功，检查音源或网络。")
                    return@launch
                }
                editor.placeSpeechForText(id, file, link.source, link.voice, text)
                editor.say("这一句已重读。")
            } finally {
                rereadJob = null
                _ui.update { it.copy(running = false, stage = "", fraction = 0f) }
            }
        }
    }

    /**
     * Reads again every line whose words changed since its sound was made,
     * one after another. Lines read by the phone's own engine are left to
     * the sheet: that engine answers through a job event, not here.
     */
    fun rereadStale(editor: EditorViewModel, ids: List<String>) {
        if (ids.isEmpty()) return
        if (rereadJob?.isActive == true) {
            editor.say("正在重读，等这一轮完成。")
            return
        }
        rereadJob = viewModelScope.launch {
            var done = 0
            var skipped = 0
            var failed = 0
            _ui.update { it.copy(running = true, stage = "批量重读 1/${ids.size}", fraction = 0f, error = null) }
            editor.say("开始重读 ${ids.size} 句改过的字幕。")
            try {
                ids.forEachIndexed { idx, id ->
                    _ui.update { it.copy(stage = "批量重读 ${idx + 1}/${ids.size}", fraction = idx.toFloat() / ids.size) }
                    val clip = editor.ui.value.view?.clip(id) ?: return@forEachIndexed
                    val link = editor.speechLink(id) ?: return@forEachIndexed
                    val text = clip.text?.optString("content").orEmpty().trim()
                    if (text.isBlank() || link.text == text) return@forEachIndexed
                    if (link.source == "system") {
                        skipped++
                        return@forEachIndexed
                    }
                    val file = runCatching { speechFile(link, text) }.getOrNull()
                    if (file == null) {
                        failed++
                        return@forEachIndexed
                    }
                    editor.placeSpeechForText(id, file, link.source, link.voice, text)
                    done++
                }
                editor.say("重读完成：$done 句，跳过 $skipped 句，失败 $failed 句。")
            } finally {
                rereadJob = null
                _ui.update { it.copy(running = false, stage = "", fraction = 0f) }
            }
        }
    }

    /** Speech for a link, in the voice it remembers, written beside the picks. */
    private suspend fun speechFile(link: SpeechLinks.Link, text: String): File? = withContext(Dispatchers.IO) {
        val stamp = "${System.currentTimeMillis()}-reread"
        when (link.source) {
            "embedded" -> {
                val voice = MsEmbeddedTts.VOICES.firstOrNull { it.folder == link.voice } ?: MsEmbeddedTts.DEFAULT
                File(app().mediaDir, "$stamp.wav").also { MsEmbeddedTts.synthesize(app(), voice, 1f, text, it) }
            }
            "edge" -> {
                val bytes = EdgeTts.synthesize(text, link.voice, 1f)
                File(app().mediaDir, "$stamp.mp3").also { it.writeBytes(bytes) }
            }
            "cloud" -> {
                val key = app.concat.editor.cloud.MiMoTts.key(app())
                if (key.isBlank()) {
                    null
                } else {
                    val bytes = app.concat.editor.cloud.MiMoTts.synthesize(key, text, link.voice)
                    File(app().mediaDir, "$stamp.mp3").also { it.writeBytes(bytes) }
                }
            }
            else -> null
        }
    }
}

private val SOURCES = listOf("embedded", "edge", "cloud", "system")
private val SOURCE_LABELS = listOf("微软离线", "微软免费", "小米 MiMo", "系统语音")

/** One voice in the pill row: what it says, and what tapping it and its 试听 do. */
private data class VoiceChoice(
    val key: String,
    val label: String,
    val selected: Boolean,
    val ready: Boolean,
    val select: () -> Unit,
    val preview: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpeechSheet(
    speech: SpeechViewModel,
    editor: EditorViewModel,
    onDismiss: () -> Unit,
    textClipId: String? = null,
    title: String = "文字朗读",
    replaceSound: Boolean = false,
    /** Opens already reading, with the voice the text or sound remembers. */
    autoStart: Boolean = false,
    onOpenSettings: () -> Unit = {},
) {
    val ui by speech.ui.collectAsStateWithLifecycle()
    val context = editor.getApplication<Application>()
    val canStart = ui.text.isNotBlank() && when (ui.source) {
        "cloud" -> ui.cloudReady
        else -> true
    }

    val close = {
        speech.detach()
        onDismiss()
    }
    LaunchedEffect(textClipId, autoStart) {
        speech.target(editor, textClipId)
        val state = speech.ui.value
        if (autoStart && textClipId != null && state.textClip == textClipId && state.linked && state.text.isNotBlank()) {
            speech.speak(editor) { close() }
        }
    }
    LaunchedEffect(Unit) { speech.refreshCloud() }
    val choices: List<VoiceChoice> = when (ui.source) {
        "edge" -> EdgeTts.VOICES.map { voice ->
            VoiceChoice(
                voice.id, voice.label, ui.edgeVoice == voice.id, !ui.running,
                { speech.chooseEdgeVoice(voice.id) },
                { speech.previewEdge(editor, voice) },
            )
        }
        "embedded" -> MsEmbeddedTts.VOICES.map { voice ->
            VoiceChoice(
                voice.folder, voice.label, ui.msVoice == voice.folder, !ui.running,
                { speech.chooseMsVoice(voice.folder) },
                { speech.previewEmbedded(editor, voice) },
            )
        }
        "cloud" -> app.concat.editor.cloud.MiMoTts.VOICES.map { (id, label) ->
            VoiceChoice(
                id, label, ui.cloudVoice == id, ui.cloudReady && !ui.running,
                { speech.setCloudVoice(id) },
                { speech.previewCloud(editor, id, label) },
            )
        }
        else -> listOf(
            VoiceChoice("system", "手机默认", true, !ui.running, {}, { speech.previewSystem(editor) }),
        )
    }

    ToolPanel(
        title,
        onClose = close,
        scroll = false,
        padding = PaddingValues(0.dp),
        scope = when {
            replaceSound -> "作用于：这段朗读音频"
            textClipId != null -> "作用于：当前文字片段（换音色会替换它下面已有的朗读）"
            else -> "作用于：当前项目（朗读音频放在当前位置）"
        },
        footer = {
            if (ui.running) {
                GhostButton("取消生成", onClick = speech::cancel, modifier = Modifier.fillMaxWidth())
            } else {
                AccentButton(
                    when {
                        replaceSound || ui.linked -> "重新生成并替换配音"
                        textClipId != null -> "生成并对齐到文字"
                        else -> "开始生成朗读"
                    },
                    onClick = { speech.speak(editor) { close() } },
                    enabled = canStart,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs).imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ui.error?.let {
                Text(it, color = ConcatColors.warn, style = ConcatType.label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            SegmentedControl(
                options = SOURCES,
                selected = ui.source,
                label = { id -> SOURCE_LABELS[SOURCES.indexOf(id)] },
                onSelect = { id ->
                    speech.setSource(id)
                    speech.refreshCloud()
                },
            )
            if (ui.source == "cloud" && !ui.cloudReady) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radii.md))
                        .background(ConcatColors.controlWell)
                        .border(1.dp, ConcatColors.warn.copy(alpha = 0.5f), RoundedCornerShape(Radii.md))
                        .padding(horizontal = Spacing.md, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text("还没填小米 MiMo API Key", style = ConcatType.caption, color = ConcatColors.warn, modifier = Modifier.weight(1f))
                    GhostButton("去设置", onClick = onOpenSettings, height = 34.dp)
                }
            } else {
                Text(
                    when (ui.source) {
                        "cloud" -> "联网 · 按字计费"
                        "embedded" -> "离线"
                        "edge" -> "联网免费"
                        else -> "本机系统语音"
                    },
                    color = ConcatColors.fgMuted,
                    style = ConcatType.caption,
                )
            }

            OutlinedTextField(
                value = ui.text,
                onValueChange = speech::setText,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("输入要朗读的内容") },
                trailingIcon = if (ui.text.isNotEmpty() && !ui.running) ({
                    app.concat.editor.ui.components.IconAction(
                        app.concat.editor.ui.icons.ConcatIcons.Close,
                        "清空文字",
                        { speech.setText("") },
                        size = 18.dp,
                        box = 44.dp,
                    )
                }) else null,
                supportingText = if (ui.text.isNotBlank()) ({
                    Text("共 ${ui.text.trim().length} 字", style = ConcatType.caption, color = ConcatColors.fgMuted)
                }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                minLines = 2,
                maxLines = 4,
                enabled = !ui.running,
            )

            if (ui.running) JobProgress(ui.stage, ui.fraction)
            if (ui.textClip != null && ui.stale) {
                Text(
                    "文字已修改，点底部按钮重读替换。",
                    color = ConcatColors.warn,
                    style = ConcatType.caption,
                )
            }

            val paidCloud = ui.source == "cloud"
            SectionLabel(if (paidCloud) "音色" else "音色（点选即试听）")
            val pickedChoice = choices.firstOrNull { it.selected }
            OptionRow(
                options = choices,
                selected = pickedChoice,
                label = { it.label },
                onSelect = { choice ->
                    choice.select()
                    if (!paidCloud) choice.preview()
                },
                enabled = { it.ready },
            )
            if (paidCloud && pickedChoice != null) {
                GhostButton(
                    "试听当前音色（按字计费）",
                    onClick = pickedChoice.preview,
                    enabled = pickedChoice.ready,
                    height = 36.dp,
                )
            }

            if (ui.source != "cloud") {
                ValueSlider(
                    label = "语速",
                    value = ui.speed,
                    range = 0.5f..2f,
                    describe = { "%.2fx".format(it) },
                    onChange = speech::setSpeed,
                    steps = 14,
                )
            }

            ui.note?.let {
                Text(it, color = ConcatColors.fg, style = ConcatType.label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}
