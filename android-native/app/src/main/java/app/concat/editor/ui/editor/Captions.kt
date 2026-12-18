// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.concat.editor.api.CaptionSegment
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.JobTracker
import app.concat.editor.api.Track
import app.concat.editor.api.errorMessage
import app.concat.editor.api.wasCancelled
import app.concat.editor.concat
import app.concat.editor.ConcatApplication
import app.concat.editor.models.SherpaModels
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.ScopePicker
import app.concat.editor.ui.shortTimecode
import kotlinx.coroutines.flow.first
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.ConcatBottomSheet
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.OptionRow
import app.concat.editor.ui.components.PanelLabel
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.StepAdjustButton
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import app.concat.editor.ui.timecode
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** The languages offered; null is "find it by ear". */
val CAPTION_LANGUAGES: List<Pair<String?, String>> = listOf(
    null to "自动", "zh" to "中文", "yue" to "粤语", "en" to "英语", "ja" to "日语", "ko" to "韩语",
    "es" to "西班牙语", "fr" to "法语", "de" to "德语",
    "pt" to "葡萄牙语", "it" to "意大利语", "nl" to "荷兰语", "ar" to "阿拉伯语", "hi" to "印地语",
    "ur" to "乌尔都语", "tr" to "土耳其语", "ru" to "俄语",
)

enum class CaptionsStep { Setup, Hearing, Review }

private fun stageName(stage: String): String = when (stage) {
    "reading" -> "读取声音"
    "loading" -> "加载模型"
    "hearing" -> "识别中"
    "starting" -> "正在启动"
    else -> stage
}

/**
 * Where a line breaks in two: the word start nearest the middle, so the cut
 * lands where the speaker paused rather than inside a word; then the
 * punctuation nearest that point, then the end of a joining word (但是、
 * 所以…), then the nearest space, else the point itself.
 */
private fun cutPoint(text: String, segment: CaptionSegment): Int {
    if (text.length < 2) return -1
    val span = (segment.end - segment.start).coerceAtLeast(0.001)
    val middle = segment.start + span / 2
    val nearest = segment.breaks.minByOrNull { kotlin.math.abs(it - middle) }
    val middleIndex = nearest
        ?.let { (((it - segment.start) / span) * text.length).roundToInt().coerceIn(1, text.length - 1) }
        ?: (text.length / 2)
    val reach = maxOf(2, text.length / 3)
    var best = -1
    var closeness = Int.MAX_VALUE
    for (i in text.indices) {
        if (text[i] !in "，,、。！？!?；;…") continue
        val cut = i + 1
        if (cut >= text.length) continue
        val distance = kotlin.math.abs(cut - middleIndex)
        if (distance <= reach && distance < closeness) {
            best = cut
            closeness = distance
        }
    }
    if (best > 0) return best
    for (word in SPLIT_AFTER) {
        var at = text.indexOf(word)
        while (at >= 0) {
            val cut = at + word.length
            val distance = kotlin.math.abs(cut - middleIndex)
            if (cut in 1 until text.length && distance <= reach && distance < closeness) {
                best = cut
                closeness = distance
            }
            at = text.indexOf(word, at + 1)
        }
    }
    if (best > 0) return best
    val space = text.indices.filter { text[it] == ' ' }.minByOrNull { kotlin.math.abs(it - middleIndex) }
    if (space != null && space > 0 && space < text.length - 1) return space
    return middleIndex
}

/** Words a Chinese sentence naturally breaks after. */
private val SPLIT_AFTER = listOf(
    "但是", "而且", "然后", "所以", "因为", "如果", "就是", "不过", "可是", "于是", "接着", "同时", "另外", "比如",
)

/** A space between two English words, none between two Chinese ones. */
private fun glue(left: String, right: String): String {
    val a = left.lastOrNull() ?: return ""
    val b = right.firstOrNull() ?: return ""
    return if (a.code < 128 && b.code < 128 && a.isLetterOrDigit() && b.isLetterOrDigit()) " " else ""
}

data class CaptionsUi(
    val step: CaptionsStep = CaptionsStep.Setup,
    val scope: ApplyScope = ApplyScope.Film,
    val clipId: String? = null,
    val batchTimelineTimes: Boolean = false,
    val model: String? = null,
    val language: String? = null,
    val placement: String = "bottom",
    val size: String = "medium",
    val stage: String = "",
    val fraction: Float = 0f,
    val segments: List<CaptionSegment> = emptyList(),
    val error: String? = null,
)

/**
 * Captions for one project: `captions.transcribe` as a job, its words
 * held for correcting, then `captions.place` through the editor, one undo
 * step. The job outlives the sheet: close it while hearing and open it
 * again to find it still going.
 */
class CaptionsViewModel(application: Application, private val path: String) : AndroidViewModel(application) {
    private val api = application.concat.api
    private val _ui = MutableStateFlow(CaptionsUi())
    val ui: StateFlow<CaptionsUi> = _ui
    private val tracker = JobTracker("captions", ::handle)
    /** The phone-side recognition, when the picked model is not the engine's. */
    private var local: Job? = null

    init {
        viewModelScope.launch { api.rawEvents.collect { tracker.offer(it) } }
    }

    private fun handle(event: JSONObject) {
        when (event.optString("event")) {
            "captions.progress" -> _ui.update {
                it.copy(stage = stageName(event.optString("stage")), fraction = event.optDouble("fraction", 0.0).toFloat())
            }
            "captions.done" -> {
                tracker.stop()
                val segments = CaptionSegment.list(event.optJSONArray("segments"))
                _ui.update {
                    it.copy(
                        step = if (segments.isEmpty()) CaptionsStep.Setup else CaptionsStep.Review,
                        segments = segments,
                        error = if (segments.isEmpty()) "那个片段里没有说话。" else null,
                    )
                }
            }
            "captions.failed" -> {
                tracker.stop()
                _ui.update { it.copy(step = CaptionsStep.Setup, error = if (event.wasCancelled()) null else event.errorMessage()) }
            }
        }
    }

    fun chooseScope(scope: ApplyScope) = _ui.update { if (it.step == CaptionsStep.Setup) it.copy(scope = scope, error = null) else it }
    fun chooseClip(id: String) = _ui.update { if (it.step == CaptionsStep.Setup) it.copy(clipId = id, error = null) else it }
    fun chooseModel(id: String) = _ui.update { it.copy(model = id) }
    fun chooseLanguage(code: String?) = _ui.update { it.copy(language = code) }
    fun choosePlacement(value: String) = _ui.update { it.copy(placement = value) }
    fun chooseSize(value: String) = _ui.update { it.copy(size = value) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    fun transcribe(targets: List<Clip>) {
        val now = _ui.value
        val model = now.model ?: return
        val ordered = targets.filter { it.kind.hasSound && !it.muted && it.duration > 0.05 }.sortedBy { it.start }
        if (ordered.isEmpty()) {
            _ui.update { it.copy(error = "所选范围内没有可识别的声音片段（静音片段已跳过）。") }
            return
        }
        if (ordered.size == 1) {
            val clip = ordered.first().id
            _ui.update {
                it.copy(
                    step = CaptionsStep.Hearing,
                    clipId = clip,
                    batchTimelineTimes = false,
                    stage = "准备音频",
                    fraction = 0f,
                    error = null,
                )
            }
            if (SherpaModels.find(model) != null) {
                transcribeOnPhone(clip, model, now.language)
                return
            }
            tracker.expect()
            viewModelScope.launch {
                try {
                    tracker.start(api.captionsTranscribe(path, clip, model, now.language))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    tracker.stop()
                    _ui.update { it.copy(step = CaptionsStep.Setup, error = error.message ?: "字幕没有启动。") }
                }
            }
            return
        }
        // Multi-clip batch transcription (Track / Film): transcribe each clip in order and shift to timeline times.
        _ui.update {
            it.copy(
                step = CaptionsStep.Hearing,
                batchTimelineTimes = true,
                stage = "准备识别 1/${ordered.size}",
                fraction = 0f,
                error = null,
            )
        }
        transcribeBatch(ordered, model, now.language)
    }

    private fun transcribeBatch(clips: List<Clip>, model: String, language: String?) {
        val app = getApplication<ConcatApplication>()
        val onPhone = SherpaModels.find(model) != null
        local = viewModelScope.launch(Dispatchers.IO) {
            val combined = mutableListOf<CaptionSegment>()
            var activeEngineJob: String? = null
            try {
                clips.forEachIndexed { idx, clip ->
                    if (!isActive) return@launch
                    val baseFrac = idx.toFloat() / clips.size
                    val share = 1f / clips.size
                    val prefix = "第 ${idx + 1}/${clips.size} 段"
                    _ui.update { it.copy(stage = "$prefix · 准备音频", fraction = baseFrac) }
                    val rawSegments: List<CaptionSegment> = if (onPhone) {
                        val wav = File(app.cacheDir, "captions-batch-${clip.id}-${System.currentTimeMillis()}.wav")
                        try {
                            api.captionsAudio(path, clip.id, wav.absolutePath)
                            if (!isActive) return@launch
                            app.asr.transcribe(wav, model, language) { stage, frac ->
                                _ui.update { it.copy(stage = "$prefix · $stage", fraction = baseFrac + frac * share) }
                                isActive
                            }
                        } finally {
                            wav.delete()
                        }
                    } else {
                        val job = api.captionsTranscribe(path, clip.id, model, language)
                        activeEngineJob = job
                        val doneEvent = api.rawEvents.first { ev ->
                            if (ev.optString("job") != job) return@first false
                            val name = ev.optString("event")
                            if (name == "captions.progress") {
                                val frac = ev.optDouble("fraction", 0.0).toFloat()
                                _ui.update {
                                    it.copy(
                                        stage = "$prefix · ${stageName(ev.optString("stage"))}",
                                        fraction = baseFrac + frac * share,
                                    )
                                }
                            }
                            name == "captions.done" || name == "captions.failed"
                        }
                        activeEngineJob = null
                        if (doneEvent.optString("event") == "captions.failed") {
                            if (doneEvent.wasCancelled()) throw CancellationException("cancelled")
                            error(doneEvent.errorMessage())
                        }
                        CaptionSegment.list(doneEvent.optJSONArray("segments"))
                    }
                    for (seg in rawSegments) {
                        if (seg.text.isBlank()) continue
                        val start = (clip.start + seg.start).coerceIn(clip.start, clip.end)
                        val end = (clip.start + seg.end).coerceIn(start + 0.05, clip.end.coerceAtLeast(start + 0.05))
                        val breaks = seg.breaks.map { (clip.start + it).coerceIn(start, end) }
                        combined += CaptionSegment(start, end, seg.text, breaks)
                    }
                }
                if (!isActive) return@launch
                combined.sortBy { it.start }
                _ui.update {
                    it.copy(
                        step = if (combined.isEmpty()) CaptionsStep.Setup else CaptionsStep.Review,
                        segments = combined,
                        stage = "",
                        fraction = 0f,
                        error = if (combined.isEmpty()) "这些片段里没有识别到说话。" else null,
                    )
                }
            } catch (error: CancellationException) {
                activeEngineJob?.let { j -> runCatching { api.captionsCancel(j) } }
                _ui.update { it.copy(step = CaptionsStep.Setup, stage = "", fraction = 0f) }
                throw error
            } catch (error: Exception) {
                _ui.update {
                    it.copy(step = CaptionsStep.Setup, stage = "", fraction = 0f, error = error.message ?: "识别失败。")
                }
            } finally {
                local = null
            }
        }
    }

    /** SenseVoice and Qwen3-ASR run here, on the WAV the engine writes for the clip. */
    private fun transcribeOnPhone(clip: String, model: String, language: String?) {
        val app = getApplication<ConcatApplication>()
        local = viewModelScope.launch(Dispatchers.IO) {
            val wav = File(app.cacheDir, "captions-$clip-${System.currentTimeMillis()}.wav")
            try {
                api.captionsAudio(path, clip, wav.absolutePath)
                if (!isActive) return@launch
                val heard = app.asr.transcribe(wav, model, language) { stage, fraction ->
                    _ui.update { it.copy(stage = stage, fraction = fraction) }
                    isActive
                }
                if (!isActive) return@launch
                _ui.update {
                    it.copy(
                        step = if (heard.isEmpty()) CaptionsStep.Setup else CaptionsStep.Review,
                        segments = heard,
                        stage = "",
                        fraction = 0f,
                        error = if (heard.isEmpty()) "那个片段里没有说话。" else null,
                    )
                }
            } catch (error: CancellationException) {
                _ui.update { it.copy(step = CaptionsStep.Setup, stage = "", fraction = 0f) }
                throw error
            } catch (error: Exception) {
                _ui.update {
                    it.copy(step = CaptionsStep.Setup, stage = "", fraction = 0f, error = error.message ?: "识别失败。")
                }
            } finally {
                wav.delete()
                local = null
            }
        }
    }

    fun cancel() {
        local?.let { running ->
            running.cancel()
            local = null
            _ui.update { it.copy(step = CaptionsStep.Setup, stage = "", fraction = 0f) }
            return
        }
        val job = tracker.job
        if (job == null) {
            tracker.stop()
            _ui.update { it.copy(step = CaptionsStep.Setup) }
            return
        }
        viewModelScope.launch {
            try {
                api.captionsCancel(job)
            } catch (error: Exception) {
                tracker.stop()
                _ui.update { it.copy(step = CaptionsStep.Setup) }
            }
        }
    }

    fun editSegment(index: Int, text: String) = _ui.update { ui ->
        ui.copy(segments = ui.segments.mapIndexed { i, segment -> if (i == index) segment.copy(text = text) else segment })
    }

    /** Breaks one line in two where the speaker paused nearest the middle, else at the punctuation there. */
    fun splitSegment(index: Int) = _ui.update { ui ->
        val segment = ui.segments.getOrNull(index) ?: return@update ui
        val text = segment.text.trim()
        val cut = cutPoint(text, segment)
        if (cut <= 0 || cut >= text.length) return@update ui
        val left = text.substring(0, cut).trim()
        val right = text.substring(cut).trim()
        if (left.isEmpty() || right.isEmpty()) return@update ui
        val share = left.length.toDouble() / (left.length + right.length)
        val at = segment.start + (segment.end - segment.start) * share
        ui.copy(segments = ui.segments.toMutableList().apply {
            removeAt(index)
            addAll(
                index,
                listOf(
                    CaptionSegment(segment.start, at, left, segment.breaks.filter { it < at }),
                    CaptionSegment(at, segment.end, right, segment.breaks.filter { it >= at }),
                ),
            )
        })
    }

    /** Puts one line onto the end of the one before it, and the two become one. */
    fun mergeSegment(index: Int) = _ui.update { ui ->
        val previous = ui.segments.getOrNull(index - 1) ?: return@update ui
        val segment = ui.segments.getOrNull(index) ?: return@update ui
        val left = previous.text.trimEnd()
        val right = segment.text.trimStart()
        ui.copy(segments = ui.segments.toMutableList().apply {
            set(
                index - 1,
                previous.copy(end = segment.end, text = left + glue(left, right) + right, breaks = previous.breaks + segment.breaks),
            )
            removeAt(index)
        })
    }

    fun deleteSegment(index: Int) = _ui.update { ui ->
        if (index !in ui.segments.indices) return@update ui
        val next = ui.segments.toMutableList().apply { removeAt(index) }
        if (next.isEmpty()) ui.copy(step = CaptionsStep.Setup, segments = emptyList())
        else ui.copy(segments = next)
    }

    fun discard() = _ui.update { it.copy(step = CaptionsStep.Setup, segments = emptyList()) }

    /** The words, as corrected, over their clip (or timeline when batch-transcribed) as titles. */
    fun place(editor: EditorViewModel, done: () -> Unit) {
        val now = _ui.value
        val segments = now.segments.filter { it.text.isNotBlank() }
        if (segments.isEmpty()) return
        if (now.batchTimelineTimes) {
            val app = getApplication<ConcatApplication>()
            val srtFile = File(app.cacheDir, "captions-batch-${System.currentTimeMillis()}.srt")
            srtFile.writeText(segmentsToSrt(segments))
            editor.importSrt(srtFile, now.placement, now.size)
        } else {
            val clip = now.clipId ?: return
            editor.edit("Captions") { api.captionsPlace(path, clip, segments, now.placement, now.size) }
        }
        _ui.update { it.copy(step = CaptionsStep.Setup, segments = emptyList(), batchTimelineTimes = false) }
        done()
    }

    private fun segmentsToSrt(segments: List<CaptionSegment>): String = buildString {
        segments.forEachIndexed { i, seg ->
            appendLine(i + 1)
            append(srtClock(seg.start)).append(" --> ").appendLine(srtClock(seg.end.coerceAtLeast(seg.start + 0.1)))
            appendLine(seg.text.trim())
            appendLine()
        }
    }

    private fun srtClock(seconds: Double): String {
        val totalMs = (seconds.coerceAtLeast(0.0) * 1000.0).roundToInt()
        val ms = totalMs % 1000
        val totalSec = totalMs / 1000
        val s = totalSec % 60
        val m = (totalSec / 60) % 60
        val h = totalSec / 3600
        return "%02d:%02d:%02d,%03d".format(h, m, s, ms)
    }
}

/** One caption sentence's words, alone: no lane style is touched here. */
@Composable
fun CaptionTextPanel(clip: Clip, onSave: (String) -> Unit, onClose: () -> Unit) {
    var text by remember(clip.id) { mutableStateOf(clip.text?.optString("content") ?: clip.name) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(clip.id) { runCatching { focus.requestFocus() } }
    ToolPanel(
        "改这句文字",
        onClose = onClose,
        onConfirm = {
            if (text.isNotBlank()) onSave(text.trim())
            onClose()
        },
        onCancel = onClose,
        scope = "仅改这一句",
        modifier = Modifier.imePadding(),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text("这一句的文字") },
            minLines = 2,
            maxLines = 5,
        )
        PanelLabel("只改这一句。")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptionsSheet(
    captions: CaptionsViewModel,
    editor: EditorViewModel,
    preferClip: String?,
    onDismiss: () -> Unit,
    speech: SpeechViewModel,
    onOpenSpeech: (String, Boolean) -> Unit,
) {
    val ui by captions.ui.collectAsStateWithLifecycle()
    val editorUi by editor.ui.collectAsStateWithLifecycle()
    val store = editor.models
    val models by store.state.collectAsStateWithLifecycle()
    val view = editorUi.view
    val sound: List<Clip> = view?.clips?.filter { it.kind.hasSound } ?: emptyList()
    // The captions already on the timeline: every title on a caption lane,
    // in the order they play.
    val captionLanes = view?.tracks?.filter { it.captions != null }?.map { it.id }?.toSet().orEmpty()
    val lines: List<Clip> = view?.clips
        ?.filter { it.kind == ClipKind.Text && it.trackId in captionLanes }
        ?.sortedBy { it.start }
        .orEmpty()
    // The read-aloud link each line already has, and the lines whose words
    // moved on since their sound was made.
    val links = remember(lines, view) { lines.associate { it.id to editor.speechLink(it.id) } }
    val stale = lines.filter { clip ->
        val link = links[clip.id] ?: return@filter false
        link.text != (clip.text?.optString("content") ?: clip.name)
    }
    val reread: (Clip) -> Unit = { clip ->
        val link = links[clip.id]
        if (link != null && link.source != "system") speech.rereadOne(editor, clip.id)
        else onOpenSpeech(clip.id, link != null)
    }
    val at by remember(editor) { derivedStateOf { (editor.playhead.value * 5.0).toInt() / 5.0 } }
    val current = lines.indexOfLast { it.start <= at + 1e-3 }
    // Direct 4-tab top navigation when captions exist (list / style / tidy / new) so recognition & import is 1 tap away (F-10).
    var activeTab by remember { mutableStateOf("list") }
    var editing by remember { mutableStateOf<String?>(null) }
    var timingFor by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    var runsFor by remember { mutableStateOf<String?>(null) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmRereadCloud by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importSrt = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val stamp = System.currentTimeMillis()
                val source = File(context.cacheDir, "import-$stamp.src")
                val file = File(context.cacheDir, "import-$stamp.srt")
                val copyResult = runCatching {
                    val stream = context.contentResolver.openInputStream(uri) ?: error("无法打开所选字幕文件")
                    stream.use { input ->
                        source.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                if (copyResult.isFailure) {
                    source.delete()
                    editor.say("读取字幕文件失败，请检查文件权限或是否已删除。")
                    return@launch
                }
                val convertResult = runCatching {
                    val text = source.readText()
                    if (text.removePrefix("\uFEFF").trimStart().startsWith("WEBVTT", ignoreCase = true)) {
                        file.writeText(SubtitleText.vttToSrt(text))
                        source.delete()
                    } else if (!source.renameTo(file)) {
                        source.copyTo(file, overwrite = true)
                        source.delete()
                    }
                }
                if (convertResult.isFailure) {
                    source.delete()
                    file.delete()
                    editor.say("解析字幕文件失败，请确认文件为 UTF-8 编码的 SRT 或 VTT。")
                    return@launch
                }
                if (file.length() == 0L) {
                    file.delete()
                    editor.say("这个字幕文件里没有可导入的句子。")
                    return@launch
                }
                val now = captions.ui.value
                // The import's edit deletes the temp file once the engine has read it.
                editor.importSrt(file, now.placement, now.size)
            }
        }
    }
    val exportSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val file = File(context.cacheDir, "export-${System.currentTimeMillis()}.srt")
                editor.exportSrt(file) { written ->
                    if (written) {
                        scope.launch(Dispatchers.IO) {
                            val saved = runCatching {
                                val out = context.contentResolver.openOutputStream(uri) ?: error("无法写入目标位置")
                                out.use { output ->
                                    file.inputStream().use { input -> input.copyTo(output) }
                                }
                            }
                            file.delete()
                            if (saved.isSuccess) editor.say("已导出 SRT 字幕文件。")
                            else editor.say("保存 SRT 字幕文件失败，请检查存储空间或权限。")
                        }
                    } else {
                        file.delete()
                    }
                }
            }
        }
    }
    val exportVtt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vtt")) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val stamp = System.currentTimeMillis()
                val srt = File(context.cacheDir, "export-$stamp.srt")
                editor.exportSrt(srt) { written ->
                    if (written) {
                        scope.launch(Dispatchers.IO) {
                            val vtt = File(context.cacheDir, "export-$stamp.vtt")
                            val saved = runCatching {
                                vtt.writeText(SubtitleText.srtToVtt(srt.readText()))
                                val out = context.contentResolver.openOutputStream(uri) ?: error("无法写入目标位置")
                                out.use { output ->
                                    vtt.inputStream().use { input -> input.copyTo(output) }
                                }
                            }
                            srt.delete()
                            vtt.delete()
                            if (saved.isSuccess) editor.say("已导出 VTT 字幕文件。")
                            else editor.say("保存 VTT 字幕文件失败，请检查存储空间或权限。")
                        }
                    } else {
                        srt.delete()
                    }
                }
            }
        }
    }
    val jump: (Clip) -> Unit = { clip ->
        editor.select(clip.id)
        // Moving the playhead no longer stops playback (0.2.87): start the
        // line only when nothing is playing, or the toggle would pause it.
        editor.scrubTo(clip.start)
        if (!editor.ui.value.playing) editor.togglePlay()
    }
    val step: (Int) -> Unit = { delta ->
        val target = if (current < 0) 0 else (current + delta).coerceIn(0, lines.lastIndex)
        lines.getOrNull(target)?.let(jump)
    }

    LaunchedEffect(Unit) { store.refresh() }
    val sortedSound = remember(sound) { sound.sortedBy { it.start } }
    LaunchedEffect(preferClip, sortedSound.size) {
        val wanted = preferClip?.takeIf { id -> sortedSound.any { it.id == id } }
            ?: ui.clipId?.takeIf { id -> sortedSound.any { it.id == id } }
        (wanted ?: sortedSound.firstOrNull()?.id)?.let(captions::chooseClip)
        if (preferClip != null && sortedSound.any { it.id == preferClip }) {
            captions.chooseScope(ApplyScope.Clip)
        } else if (sortedSound.size <= 1) {
            captions.chooseScope(ApplyScope.Clip)
        }
    }
    val transcribeTargets = remember(ui.scope, ui.clipId, sortedSound) {
        when (ui.scope) {
            ApplyScope.Film -> sortedSound
            ApplyScope.Track -> {
                val anchor = sortedSound.firstOrNull { it.id == ui.clipId } ?: sortedSound.firstOrNull()
                if (anchor == null) emptyList() else sortedSound.filter { it.trackId == anchor.trackId }
            }
            ApplyScope.Clip -> sortedSound.filter { it.id == ui.clipId }
        }
    }
    LaunchedEffect(models.info.transcribers) {
        if (ui.model == null || models.info.transcribers.none { it.id == ui.model && it.downloaded }) {
            SherpaModels.preferredInstalled(context, models.info.transcribers)?.let { captions.chooseModel(it.id) }
        }
    }
    LaunchedEffect(ui.model, models.info.transcribers) {
        val picked = models.info.transcribers.firstOrNull { it.id == ui.model }
        val allowed = picked?.languages ?: CAPTION_LANGUAGES.mapNotNull { it.first }.filter { it != "yue" }
        if (ui.language != null && (picked?.languageHint == false || ui.language !in allowed)) captions.chooseLanguage(null)
    }

    val inSetupForm = ui.step == CaptionsStep.Setup && (lines.isEmpty() || activeTab == "new")
    val inSentenceList = ui.step == CaptionsStep.Setup && lines.isNotEmpty() && activeTab == "list"

    CompositionLocalProvider(LocalPanelScope provides "字幕轨上的 ${lines.size} 句") {
    ToolPanel(
        "字幕",
        onClose = onDismiss,
        scroll = false,
        padding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        footer = when {
            inSetupForm -> ({
                val ready = models.info.transcribers.any { it.id == ui.model && it.downloaded }
                val targetCount = transcribeTargets.count { !it.muted }
                AccentButton(
                    if (targetCount > 1) "开始转写（$targetCount 段）" else "开始转写",
                    onClick = { captions.transcribe(transcribeTargets) },
                    enabled = targetCount > 0 && ready,
                    modifier = Modifier.fillMaxWidth(),
                )
            })
            ui.step == CaptionsStep.Hearing -> ({
                GhostButton("取消识别", onClick = captions::cancel, modifier = Modifier.fillMaxWidth())
            })
            ui.step == CaptionsStep.Review -> ({
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    GhostButton("丢弃", onClick = { confirmDiscard = true }, modifier = Modifier.weight(0.8f))
                    AccentButton(
                        "放入字幕轨",
                        onClick = { captions.place(editor) { activeTab = "list" } },
                        enabled = ui.segments.any { it.text.isNotBlank() },
                        modifier = Modifier.weight(1.4f),
                    )
                }
            })
            inSentenceList -> ({
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    GhostButton("上一句", onClick = { step(-1) }, enabled = lines.size > 1, modifier = Modifier.weight(1f), height = 36.dp)
                    GhostButton("下一句", onClick = { step(1) }, enabled = lines.size > 1, modifier = Modifier.weight(1f), height = 36.dp)
                }
            })
            else -> null
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs).imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ui.error?.let {
                Text(it, color = ConcatColors.warn, style = ConcatType.label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            when (ui.step) {
                CaptionsStep.Setup -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val lane = lines.firstOrNull()?.let { first -> view?.tracks?.firstOrNull { it.id == first.trackId } }
                    val effectiveTab = if (lines.isEmpty()) "new" else activeTab
                    if (lines.isNotEmpty()) {
                        SegmentedControl(
                            options = listOf("list", "style", "tidy", "new"),
                            selected = effectiveTab,
                            label = {
                                when (it) {
                                    "list" -> "句子(${lines.size})"
                                    "style" -> "样式"
                                    "tidy" -> "整理"
                                    else -> "识别导入"
                                }
                            },
                            speak = {
                                when (it) {
                                    "list" -> "句子列表，共 ${lines.size} 句"
                                    "style" -> "全部字幕样式"
                                    "tidy" -> "全部字幕整理"
                                    else -> "识别与导入导出"
                                }
                            },
                            onSelect = { tab ->
                                activeTab = tab
                                timingFor = null
                            },
                        )
                    }
                    when (effectiveTab) {
                        "style" -> {
                            if (lane != null) CaptionStyleEditor(lane, editor)
                        }
                        "tidy" -> {
                            CaptionTidy(
                                replacing = replacing,
                                onReplacing = { replacing = it },
                                find = find,
                                onFind = { find = it },
                                replacement = replacement,
                                onReplacement = { replacement = it },
                                onResegment = { editor.resegmentCaptions() },
                                onTidy = { editor.tidyCaptions() },
                                onReplace = { editor.replaceInCaptions(find, replacement) },
                                onHighlight = { kws, nums, quotes, color, bold ->
                                    editor.highlightCaptions(kws, nums, quotes, color, bold)
                                },
                                onClearHighlights = { editor.clearCaptionHighlights() },
                                staleCount = stale.size,
                                onRereadStale = {
                                    if (stale.any { links[it.id]?.source == "cloud" }) confirmRereadCloud = true
                                    else speech.rereadStale(editor, stale.map { it.id })
                                },
                                onExportSrt = { exportSrt.launch("字幕.srt") },
                                onExportVtt = { exportVtt.launch("字幕.vtt") },
                            )
                        }
                        "list" -> {
                            CaptionList(
                                lines = lines,
                                current = current,
                                fps = view?.fps ?: 30.0,
                                playhead = at,
                                editing = editing,
                                timingFor = timingFor,
                                draft = draft,
                                links = links,
                                onDraft = { draft = it },
                                onEdit = { clip ->
                                    editing = clip.id
                                    timingFor = null
                                    draft = clip.text?.optString("content") ?: clip.name
                                },
                                onCancel = { editing = null },
                                onSave = { clip ->
                                    editor.setCaptionText(clip.id, draft.trim())
                                    editing = null
                                },
                                onSaveAndReread = { clip ->
                                    val words = draft.trim()
                                    editor.setCaptionText(clip.id, words)
                                    editing = null
                                    val link = editor.speechLink(clip.id)
                                    if (link != null && link.source != "system") {
                                        speech.rereadOne(editor, clip.id, words)
                                    } else {
                                        onOpenSpeech(clip.id, link != null)
                                    }
                                },
                                onReread = reread,
                                onJump = jump,
                                onDelete = { clip ->
                                    editor.deleteCaption(clip.id)
                                    if (editing == clip.id) editing = null
                                    if (timingFor == clip.id) timingFor = null
                                },
                                onTiming = { clip ->
                                    editing = null
                                    timingFor = if (timingFor == clip.id) null else clip.id
                                },
                                onShift = { clip, delta -> editor.moveCaption(clip.id, clip.start + delta) },
                                onLength = { clip, delta -> editor.resizeCaption(clip.id, clip.duration + delta) },
                                onFromPlayhead = { clip -> editor.moveCaption(clip.id, at) },
                                onSplit = { clip -> editor.splitCaption(clip.id, at) },
                                onRuns = { clip -> runsFor = clip.id },
                                onMerge = { first, second -> editor.mergeCaptions(first.id, second.id) },
                                onCutSpan = { clip -> editor.cutCaptionSpan(clip.id) },
                                onDeleteAll = { confirmDeleteAll = true },
                            )
                        }
                        else -> {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (sortedSound.isEmpty()) {
                                    SectionLabel("先添加一段带人声的视频或音频。")
                                } else {
                                    if (sortedSound.size > 1) {
                                        SectionLabel("识别范围")
                                        ScopePicker(ui.scope) { captions.chooseScope(it) }
                                    }
                                    if (ui.scope == ApplyScope.Clip || sortedSound.size == 1) {
                                        SectionLabel("选择片段")
                                        ChoiceChips(sortedSound.map { it.id }, ui.clipId ?: "", { id ->
                                            val idx = sortedSound.indexOfFirst { it.id == id }
                                            val clip = sortedSound[idx]
                                            "第 ${idx + 1} 段 · ${shortTimecode(clip.start)}（${clip.duration.roundToInt()}秒）"
                                        }, captions::chooseClip)
                                    } else {
                                        val activeCount = transcribeTargets.count { !it.muted }
                                        val mutedCount = transcribeTargets.size - activeCount
                                        SectionLabel(
                                            if (mutedCount > 0) "将按顺序识别 ${activeCount} 段（已跳过 ${mutedCount} 段静音）。"
                                            else "将按顺序识别 ${ui.scope.spoken}的 ${activeCount} 段声音。",
                                        )
                                    }
                                }
                                SectionLabel("语音模型")
                                ModelPicker(models.info.transcribers, ui.model, models.downloads, { captions.chooseModel(it.id) }, store::download)
                                val picked = models.info.transcribers.firstOrNull { it.id == ui.model }
                                val codes = picked?.languages
                                val offered = when {
                                    codes != null -> CAPTION_LANGUAGES.filter { it.first == null || it.first in codes }
                                    picked?.languageHint == false -> CAPTION_LANGUAGES
                                    else -> CAPTION_LANGUAGES.filter { it.first != "yue" }
                                }
                                if (picked?.englishOnly != true && picked?.languageHint != false) {
                                    SectionLabel("语言")
                                    ChoiceChips(offered, offered.firstOrNull { it.first == ui.language } ?: offered.first(), { it.second }) {
                                        captions.chooseLanguage(it.first)
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        SectionLabel("位置")
                                        SegmentedControl(
                                            options = listOf("top", "middle", "bottom"),
                                            selected = ui.placement,
                                            label = { when (it) { "top" -> "顶部"; "middle" -> "居中"; else -> "底部" } },
                                            onSelect = captions::choosePlacement,
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        SectionLabel("大小")
                                        SegmentedControl(
                                            options = listOf("small", "medium", "large"),
                                            selected = ui.size,
                                            label = { when (it) { "small" -> "小"; "medium" -> "中"; else -> "大" } },
                                            onSelect = captions::chooseSize,
                                        )
                                    }
                                }
                                SectionLabel("导入字幕文件")
                                GhostButton(
                                    "导入 SRT / VTT",
                                    onClick = { importSrt.launch(arrayOf("text/plain", "text/vtt", "application/x-subrip", "*/*")) },
                                    height = 36.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
                CaptionsStep.Hearing -> {
                    JobProgress(ui.stage, ui.fraction)
                    SectionLabel("关闭此面板后识别仍会在后台继续。")
                }
                CaptionsStep.Review -> {
                    SectionLabel("识别到 ${ui.segments.size} 行，核对后点击底部「放入字幕轨」。")
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(ui.segments) { index, segment ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        timecode(segment.start, view?.fps ?: 30.0),
                                        color = ConcatColors.fgMuted,
                                        style = ConcatType.timecode,
                                        modifier = Modifier.padding(end = 8.dp),
                                    )
                                    OutlinedTextField(
                                        value = segment.text,
                                        onValueChange = { captions.editSegment(index, it) },
                                        modifier = Modifier.weight(1f),
                                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                        maxLines = 3,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(
                                        onClick = { captions.splitSegment(index) },
                                        modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 行：对半断开" },
                                    ) { Text("对半断开", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                                    if (index > 0) {
                                        TextButton(
                                            onClick = { captions.mergeSegment(index) },
                                            modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 行：并到上一行" },
                                        ) { Text("并到上一行", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                                    }
                                    TextButton(
                                        onClick = { captions.deleteSegment(index) },
                                        modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 行：删除" },
                                    ) { Text("删除", color = ConcatColors.danger, style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
    runsFor?.let { id ->
        view?.clip(id)?.let { clip ->
            val targetText = if (editing == id && draft.isNotBlank()) draft.trim() else clip.text?.optString("content").orEmpty()
            CaptionRunDialog(
                content = targetText,
                existingRuns = clip.text?.optJSONArray("runs"),
                onApply = { runs ->
                    if (editing == id && draft.isNotBlank() && draft.trim() != clip.text?.optString("content")) {
                        editor.setCaptionText(clip.id, draft.trim())
                    }
                    editor.setCaptionRuns(clip.id, runs)
                    runsFor = null
                },
                onDismiss = { runsFor = null },
            )
        }
    }
    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("删除全部字幕", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("删掉字幕轨上的 ${lines.size} 句字幕？画面和声音不动，删完可以一步撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    editor.deleteAllCaptions()
                }) { Text("删除", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("取消") } },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("丢弃识别结果", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("丢弃刚识别出的 ${ui.segments.size} 行字幕？丢弃后需要重新识别。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    captions.discard()
                }) { Text("丢弃", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续核对") } },
        )
    }
    if (confirmRereadCloud) {
        val cloudCount = stale.count { links[it.id]?.source == "cloud" }
        AlertDialog(
            onDismissRequest = { confirmRereadCloud = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("重读改过的字幕", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("共 ${stale.size} 句，其中 $cloudCount 句使用云端语音（按字符计费）。开始重读吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRereadCloud = false
                    speech.rereadStale(editor, stale.map { it.id })
                }) { Text("开始重读", color = ConcatColors.accent) }
            },
            dismissButton = { TextButton(onClick = { confirmRereadCloud = false }) { Text("取消") } },
        )
    }
}

/**
 * The captions already on the timeline, line by line: tap one to hear it
 * from its start, rewrite it in place, drop it, or step to the next.
 */
@Composable
private fun ColumnScope.CaptionList(
    lines: List<Clip>,
    current: Int,
    fps: Double,
    playhead: Double,
    editing: String?,
    timingFor: String?,
    draft: String,
    links: Map<String, SpeechLinks.Link?>,
    onDraft: (String) -> Unit,
    onEdit: (Clip) -> Unit,
    onCancel: () -> Unit,
    onSave: (Clip) -> Unit,
    onSaveAndReread: (Clip) -> Unit,
    onReread: (Clip) -> Unit,
    onJump: (Clip) -> Unit,
    onDelete: (Clip) -> Unit,
    onTiming: (Clip) -> Unit,
    onShift: (Clip, Double) -> Unit,
    onLength: (Clip, Double) -> Unit,
    onFromPlayhead: (Clip) -> Unit,
    onSplit: (Clip) -> Unit,
    onRuns: (Clip) -> Unit,
    onMerge: (Clip, Clip) -> Unit,
    onCutSpan: (Clip) -> Unit,
    onDeleteAll: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "点一句从那里播放；共 ${lines.size} 句。",
            color = ConcatColors.fgMuted,
            style = ConcatType.caption,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onDeleteAll,
            modifier = Modifier.semantics { contentDescription = "删除全部 ${lines.size} 句字幕" },
        ) {
            Text("删除全部", color = ConcatColors.danger, style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {})
        }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(lines, key = { _, clip -> clip.id }) { index, clip ->
            val now = index == current
            val link = links[clip.id]
            val lineContent = clip.text?.optString("content") ?: clip.name
            val staleRead = link != null && link.text != lineContent
            val spokenLine = buildString {
                append("第 ${index + 1} 句，${timecode(clip.start, fps)}，$lineContent")
                if (staleRead) append("，朗读还是旧文字")
            }
            Column(
                Modifier.fillMaxWidth()
                    .background(if (now) ConcatColors.selectedChipBg else ConcatColors.controlWell, RoundedCornerShape(10.dp))
                    .border(1.dp, if (now) ConcatColors.selectedChipBorder else ConcatColors.line, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable(enabled = editing != clip.id, role = Role.Button) { onJump(clip) }
                            .semantics {
                                contentDescription = spokenLine
                                if (now) stateDescription = "当前播放"
                                if (editing != clip.id) {
                                    customActions = listOf(
                                        androidx.compose.ui.semantics.CustomAccessibilityAction("改字") { onEdit(clip); true },
                                        androidx.compose.ui.semantics.CustomAccessibilityAction("调时间") { onTiming(clip); true },
                                        androidx.compose.ui.semantics.CustomAccessibilityAction(if (link != null) "重读这句" else "朗读这句") { onReread(clip); true },
                                        androidx.compose.ui.semantics.CustomAccessibilityAction("删除") { onDelete(clip); true },
                                    )
                                }
                            },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${index + 1}",
                                color = if (now) ConcatColors.accent else ConcatColors.fgMuted,
                                style = ConcatType.caption,
                                modifier = Modifier.width(22.dp).clearAndSetSemantics {},
                            )
                            Text(
                                timecode(clip.start, fps),
                                color = ConcatColors.fgMuted,
                                style = ConcatType.timecode,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                        if (editing != clip.id) {
                            Text(
                                lineContent,
                                color = ConcatColors.fg,
                                style = ConcatType.bodySmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            if (staleRead) {
                                Text("朗读还是旧文字", color = ConcatColors.warn, style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {})
                            }
                        }
                    }
                    if (editing != clip.id) {
                        TextButton(
                            onClick = { onTiming(clip) },
                            modifier = Modifier.semantics { contentDescription = "调时间" },
                        ) { Text("时间", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                        TextButton(
                            onClick = { onEdit(clip) },
                            modifier = Modifier.semantics { contentDescription = "改字" },
                        ) { Text("改", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                        TextButton(
                            onClick = { onReread(clip) },
                            modifier = Modifier.semantics {
                                contentDescription = if (link != null) "重读" else "朗读"
                            },
                        ) { Text(if (link != null) "重读" else "朗读", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                        TextButton(
                            onClick = { onDelete(clip) },
                            modifier = Modifier.semantics { contentDescription = "删除" },
                        ) {
                            Text("删", color = ConcatColors.danger, style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                }
                if (timingFor == clip.id) {
                    Text(
                        "开始 ${timecode(clip.start, fps)} · 时长 %.1f 秒".format(clip.duration),
                        color = ConcatColors.fgMuted,
                        style = ConcatType.caption,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StepAdjustButton("开始 −0.1", "开始减 0.1 秒") { onShift(clip, -0.1) }
                        StepAdjustButton("开始 +0.1", "开始加 0.1 秒") { onShift(clip, 0.1) }
                        TextButton(
                            onClick = { onFromPlayhead(clip) },
                            modifier = Modifier.semantics { contentDescription = "用播放位置" },
                        ) { Text("用当前位置", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StepAdjustButton("时长 −0.1", "时长减 0.1 秒") { onLength(clip, -0.1) }
                        StepAdjustButton("时长 +0.1", "时长加 0.1 秒") { onLength(clip, 0.1) }
                        if (playhead > clip.start + 0.05 && playhead < clip.end - 0.05) {
                            TextButton(
                                onClick = { onSplit(clip) },
                                modifier = Modifier.semantics { contentDescription = "在这里分开" },
                            ) { Text("在这里分开", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                        }
                        lines.getOrNull(index + 1)?.let { next ->
                            TextButton(
                                onClick = { onMerge(clip, next) },
                                modifier = Modifier.semantics { contentDescription = "合并下一句" },
                            ) { Text("合并下一句", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                        }
                    }
                    SectionLabel("播放位置在 ${timecode(playhead, fps)}。")
                    TextButton(
                        onClick = { onCutSpan(clip) },
                        modifier = Modifier.semantics { contentDescription = "连同画面剪掉" },
                    ) {
                        Text(
                            "连同画面剪掉这一句",
                            color = ConcatColors.danger,
                            style = ConcatType.caption,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
                if (editing == clip.id) {
                    val editFocus = remember(clip.id) { androidx.compose.ui.focus.FocusRequester() }
                    LaunchedEffect(clip.id) { runCatching { editFocus.requestFocus() } }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraft,
                        modifier = Modifier.fillMaxWidth().focusRequester(editFocus),
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("取消", onClick = onCancel, height = 36.dp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onRuns(clip) }) { Text("局部强调", style = ConcatType.caption) }
                        AccentButton(
                            if (link != null) "只保存" else "保存",
                            onClick = { onSave(clip) },
                            enabled = draft.isNotBlank(),
                            height = 36.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (link != null) {
                        AccentButton(
                            "保存并重读",
                            onClick = { onSaveAndReread(clip) },
                            enabled = draft.isNotBlank(),
                            height = 36.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleChip(text: String, selected: Boolean, onPick: () -> Unit) =
    ChoiceChip(text, selected, onPick)

/**
 * A caption lane's whole look: its words stay each line's own, the style
 * restyles every caption on the lane through `setCaptionLook`.
 */
@Composable
private fun ColumnScope.CaptionStyleEditor(lane: Track, editor: EditorViewModel) {
    val captions = lane.captions ?: return
    val base = captions.optJSONObject("style") ?: JSONObject()
    val snapKey = captions.toString()
    var style by remember(lane.id, snapKey) { mutableStateOf(JSONObject(base.toString())) }
    var offsetY by remember(lane.id, snapKey) { mutableFloatStateOf(captions.optDouble("offsetY", 0.0).toFloat()) }
    var localSize by remember(lane.id, snapKey) { mutableFloatStateOf(style.optDouble("fontSize", 0.05).toFloat()) }
    var localLine by remember(lane.id, snapKey) { mutableFloatStateOf(style.optDouble("lineHeight", 1.2).toFloat()) }
    var pickingFont by remember { mutableStateOf(false) }
    var families by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(lane.id) { families = runCatching { editor.fontFamilies() }.getOrDefault(emptyList()) }
    // One look for the whole lane; every change is its own undo step.
    fun commit(block: (JSONObject) -> Unit) {
        val next = JSONObject(style.toString())
        block(next)
        style = next
        localSize = next.optDouble("fontSize", localSize.toDouble()).toFloat()
        localLine = next.optDouble("lineHeight", localLine.toDouble()).toFloat()
        editor.setCaptionLook(lane.id, next, offsetY.toDouble())
    }
    val strokeWidth = style.optDouble("strokeWidth", 0.0).toFloat()
    val weight = style.optDouble("fontWeight", 700.0)
    val colour = style.optString("color", "#ffffff")
    val align = style.optString("align", "center")

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel("花字模板（一次改全部字幕）")
        TextPresetRow(style) { preset ->
            commit { applyTextStylePreset(it, preset) }
        }
        SectionLabel("字体")
        GhostButton("字体：${style.optString("fontFamily").ifBlank { "默认" }}", onClick = { pickingFont = true }, modifier = Modifier.fillMaxWidth())
        if (pickingFont) {
            FontPickerDialog(
                families = families,
                selected = style.optString("fontFamily"),
                onPick = { family ->
                    pickingFont = false
                    commit { it.put("fontFamily", family) }
                },
                onDismiss = { pickingFont = false },
            )
        }
        ValueSlider("字号", localSize, 0.03f..0.16f, { "${(it * 100).roundToInt()}%" }, onChange = { localSize = it }, onDone = {
            commit { it.put("fontSize", localSize.toDouble()) }
        })
        SectionLabel("粗细")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChip("常规", weight < 600.0) { commit { it.put("fontWeight", 400.0) } }
            StyleChip("粗体", weight in 600.0..800.0) { commit { it.put("fontWeight", 700.0) } }
            StyleChip("特粗", weight > 800.0) { commit { it.put("fontWeight", 900.0) } }
        }
        SectionLabel("颜色")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (hex in TEXT_COLOURS) {
                val picked = hex.equals(colour, ignoreCase = true)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { commit { it.put("color", hex) } }
                        .semantics {
                            contentDescription = "颜色：${colourName(hex)}"
                            if (picked) stateDescription = "已选"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape)
                            .border(if (picked) 2.dp else 1.dp, if (picked) ConcatColors.accent else ConcatColors.lineStrong, CircleShape)
                            .padding(if (picked) 3.dp else 0.dp)
                            .clip(CircleShape)
                            .background(colourOf(hex)),
                    )
                }
            }
        }
        SectionLabel("描边")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChip("无", strokeWidth <= 0.0005f) { commit { it.put("strokeWidth", 0.0) } }
            StyleChip("细", strokeWidth in 0.0006f..0.006f) {
                commit {
                    it.put("strokeWidth", 0.004)
                    it.put("strokeColor", "#000000")
                }
            }
            StyleChip("粗", strokeWidth > 0.006f) {
                commit {
                    it.put("strokeWidth", 0.008)
                    it.put("strokeColor", "#000000")
                }
            }
        }
        SectionLabel("阴影与底板")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChip("阴影开", style.optBoolean("shadow")) { commit { it.put("shadow", !it.optBoolean("shadow")) } }
            StyleChip("无底板", style.optString("background").isBlank()) { commit { it.put("background", "") } }
            StyleChip("黑底", style.optString("background").startsWith("#000000")) {
                commit {
                    it.put("background", "#000000aa")
                    it.put("backgroundRadius", 0.02)
                    it.put("backgroundPaddingX", 0.02)
                    it.put("backgroundPaddingY", 0.01)
                }
            }
        }
        SectionLabel("对齐")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChip("左", align == "left") { commit { it.put("align", "left") } }
            StyleChip("中", align == "center") { commit { it.put("align", "center") } }
            StyleChip("右", align == "right") { commit { it.put("align", "right") } }
        }
        ValueSlider("行距", localLine, 0.8f..2.0f, { "%.1f".format(it) }, onChange = { localLine = it }, onDone = {
            commit { it.put("lineHeight", localLine.toDouble()) }
        })
        ValueSlider("位置（正数往下）", offsetY, -0.5f..0.5f, { "${(it * 100).roundToInt()}%" }, onChange = { offsetY = it }, onDone = {
            editor.setCaptionLook(lane.id, style, offsetY.toDouble())
        })
        SectionLabel("这里改的是全部字幕的样式；单句只改文字。")
    }
}

/**
 * A stretch of one title's characters in a colour and weight of its own,
 * for emphasis. Taps pick the first and last character; what lies between
 * becomes the run (`TextRun`: start up to, not including, end). A caption
 * calls it 局部强调; a title's panel calls it 局部样式.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptionRunDialog(
    content: String,
    onApply: (JSONArray) -> Unit,
    onDismiss: () -> Unit,
    title: String = "局部强调",
    existingRuns: JSONArray? = null,
) {
    var from by remember(content) { mutableIntStateOf(-1) }
    var to by remember(content) { mutableIntStateOf(-1) }
    var colour by remember(content) { mutableStateOf("#ffd60a") }
    var bold by remember(content) { mutableStateOf(true) }
    val first = if (from < 0) -1 else minOf(from, if (to >= 0) to else from)
    val last = if (from < 0) -1 else maxOf(from, if (to >= 0) to else from)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.dialogSurface,
        title = { Text(title, color = ConcatColors.fgHot) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("点第一个字和最后一个字，选中要强调的一段。")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    content.forEachIndexed { index, ch ->
                        val picked = first >= 0 && index in first..last
                        Box(
                            Modifier.clip(RoundedCornerShape(4.dp))
                                .background(if (picked) ConcatColors.selectedChipBg else ConcatColors.controlWell)
                                .border(1.dp, if (picked) ConcatColors.selectedChipBorder else ConcatColors.line, RoundedCornerShape(4.dp))
                                .clickable(role = Role.Button) {
                                    when {
                                        from < 0 || to >= 0 -> {
                                            from = index
                                            to = -1
                                        }
                                        index >= from -> to = index
                                        else -> {
                                            to = from
                                            from = index
                                        }
                                    }
                                }
                                .semantics {
                                    contentDescription = "第 ${index + 1} 个字：$ch"
                                    stateDescription = if (picked) "已选" else "未选"
                                }
                                .padding(horizontal = 5.dp, vertical = 4.dp),
                        ) {
                            Text(
                                ch.toString(),
                                color = if (picked) ConcatColors.fgHot else ConcatColors.fg,
                                fontSize = 17.sp,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                }
                SectionLabel("颜色")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (hex in TEXT_COLOURS) {
                        val picked = hex.equals(colour, ignoreCase = true)
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { colour = hex }
                                .semantics {
                                    contentDescription = "颜色：${colourName(hex)}"
                                    if (picked) stateDescription = "已选"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.size(30.dp).clip(CircleShape)
                                    .border(if (picked) 2.dp else 1.dp, if (picked) ConcatColors.accent else ConcatColors.lineStrong, CircleShape)
                                    .padding(if (picked) 3.dp else 0.dp)
                                    .clip(CircleShape)
                                    .background(colourOf(hex)),
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StyleChip("加粗", bold) { bold = true }
                    StyleChip("常规", !bold) { bold = false }
                }
                SectionLabel(if (first >= 0) "已选第 ${first + 1} 到 ${last + 1} 个字。" else "还没选字。")
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (first >= 0) {
                        val newStart = first
                        val newEnd = last + 1
                        val run = JSONObject().put("start", newStart).put("end", newEnd).put("color", colour)
                        if (bold) run.put("fontWeight", 700.0)
                        val merged = mutableListOf<JSONObject>()
                        if (existingRuns != null) {
                            for (i in 0 until existingRuns.length()) {
                                val old = existingRuns.optJSONObject(i) ?: continue
                                val os = old.optInt("start", -1)
                                val oe = old.optInt("end", -1)
                                if (os >= 0 && oe > os && (oe <= newStart || os >= newEnd)) {
                                    merged += JSONObject(old.toString())
                                }
                            }
                        }
                        merged += run
                        merged.sortBy { it.optInt("start", 0) }
                        val out = JSONArray()
                        merged.forEach { out.put(it) }
                        onApply(out)
                    }
                },
                enabled = first >= 0,
            ) { Text("用这个") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(onClick = { onApply(JSONArray()) }) { Text("清除强调") }
            }
        },
    )
}

/**
 * Whole-lane housekeeping: every entry says in one line that it changes
 * every line of the track, so 断句 and 清理 are never mistaken for one
 * sentence's edit.
 */
@Composable
private fun ColumnScope.CaptionTidy(
    replacing: Boolean,
    onReplacing: (Boolean) -> Unit,
    find: String,
    onFind: (String) -> Unit,
    replacement: String,
    onReplacement: (String) -> Unit,
    onResegment: () -> Unit,
    onTidy: () -> Unit,
    onReplace: () -> Unit,
    onHighlight: (keywords: List<String>, numbers: Boolean, quotes: Boolean, color: String, bold: Boolean) -> Unit,
    onClearHighlights: () -> Unit,
    staleCount: Int,
    onRereadStale: () -> Unit,
    onExportSrt: () -> Unit = {},
    onExportVtt: () -> Unit = {},
) {
    var highlighting by remember { mutableStateOf(false) }
    var keywordText by remember { mutableStateOf("") }
    var hitNumbers by remember { mutableStateOf(true) }
    var hitQuotes by remember { mutableStateOf(true) }
    var hiColor by remember { mutableStateOf("#ffd60a") }
    var hiBold by remember { mutableStateOf(true) }

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel("导出字幕文件")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            GhostButton("导出 SRT", onClick = onExportSrt, height = 36.dp, modifier = Modifier.weight(1f))
            GhostButton("导出 VTT", onClick = onExportVtt, height = 36.dp, modifier = Modifier.weight(1f))
        }
        SectionLabel("批量整理全部字幕")
        TidyRow("按标点断句", "一句里含多个句号时拆成多条，时间按字数分摊。", onResegment)
        TidyRow("清理标点", "全角字母数字转半角，补齐中文标点，压缩多余空格。", onTidy)
        if (staleCount > 0) {
            TidyRow(
                "重读改过的句子（$staleCount）",
                "文字改过、已有朗读的句子按原音色重读；系统语音的句子会跳过；云端音色按字符计费。",
                onRereadStale,
            )
        }
        if (highlighting) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ConcatColors.controlWell)
                    .border(1.dp, ConcatColors.line, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("批量高亮重点", style = ConcatType.body.copy(fontWeight = FontWeight.Medium), color = ConcatColors.fgHot)
                OutlinedTextField(
                    value = keywordText,
                    onValueChange = { keywordText = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("输入关键词，用空格或逗号分隔") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StyleChip("高亮数字/百分比", hitNumbers) { hitNumbers = !hitNumbers }
                    StyleChip("高亮引号/书名号", hitQuotes) { hitQuotes = !hitQuotes }
                    StyleChip("加粗", hiBold) { hiBold = !hiBold }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (hex in TEXT_COLOURS) {
                        val picked = hex.equals(hiColor, ignoreCase = true)
                        Box(
                            Modifier.size(30.dp).clip(CircleShape)
                                .border(if (picked) 2.dp else 1.dp, if (picked) ConcatColors.accent else ConcatColors.lineStrong, CircleShape)
                                .padding(if (picked) 3.dp else 0.dp)
                                .clip(CircleShape)
                                .background(colourOf(hex))
                                .clickable(role = Role.Button) { hiColor = hex }
                                .semantics {
                                    contentDescription = "高亮颜色：${colourName(hex)}"
                                    if (picked) stateDescription = "已选"
                                },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("收起", onClick = { highlighting = false }, height = 36.dp, modifier = Modifier.weight(0.75f))
                    GhostButton("清除高亮", onClick = onClearHighlights, height = 36.dp, modifier = Modifier.weight(1f))
                    AccentButton(
                        "批量高亮",
                        onClick = {
                            onHighlight(parseKeywords(keywordText), hitNumbers, hitQuotes, hiColor, hiBold)
                        },
                        enabled = keywordText.isNotBlank() || hitNumbers || hitQuotes,
                        height = 36.dp,
                        modifier = Modifier.weight(1.1f),
                    )
                }
            }
        } else {
            TidyRow("批量高亮重点", "按关键词、数字/百分比或引号一键给全部字幕加醒目变色与加粗。", { highlighting = true })
        }
        if (replacing) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = find,
                    onValueChange = onFind,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("查找") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = replacement,
                    onValueChange = onReplacement,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("换成") },
                    singleLine = true,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("收起", onClick = { onReplacing(false) }, height = 36.dp, modifier = Modifier.weight(1f))
                AccentButton("全部替换", onClick = onReplace, enabled = find.isNotEmpty(), height = 36.dp, modifier = Modifier.weight(1f))
            }
        } else {
            TidyRow("批量替换", "整条轨里所有句子的文字做查找替换。", { onReplacing(true) })
        }
    }
}

/** One whole-lane action: its name, and a line saying what it changes. */
@Composable
private fun TidyRow(title: String, hint: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(ConcatColors.controlWell)
            .border(1.dp, ConcatColors.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = ConcatType.body.copy(fontWeight = FontWeight.Medium), color = ConcatColors.fgHot)
        Text(hint, color = ConcatColors.fgMuted, style = ConcatType.caption)
    }
}

@Composable
fun FontPickerDialog(families: List<String>, selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(families.isNotEmpty()) { if (families.isNotEmpty()) runCatching { focus.requestFocus() } }
    val shown = remember(families, query) {
        if (query.isBlank()) families
        else families.filter { it.contains(query.trim(), ignoreCase = true) }
    }
    ConcatBottomSheet(
        title = "选择字体",
        scope = if (families.isEmpty()) "正在读取本机与内置字体…" else "共 ${families.size} 款字体，可搜索或直接点选",
        scroll = false,
        onDismiss = onDismiss,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            if (families.isEmpty()) {
                Text("正在读取字体…", color = ConcatColors.fgMuted, style = ConcatType.bodySmall)
            } else {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    placeholder = { Text("搜索字体名称") },
                    trailingIcon = if (query.isNotEmpty()) ({
                        app.concat.editor.ui.components.IconAction(
                            ConcatIcons.Close,
                            "清空搜索",
                            { query = "" },
                            size = 18.dp,
                            box = 44.dp,
                        )
                    }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { keyboard?.hide() }),
                )
                if (shown.isEmpty()) {
                    Text("没有匹配 \"$query\" 的字体。", color = ConcatColors.fgMuted, style = ConcatType.bodySmall)
                } else {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(shown, key = { it }) { family ->
                            val picked = family.equals(selected, ignoreCase = true)
                            val shape = RoundedCornerShape(Radii.md)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(shape)
                                    .background(if (picked) ConcatColors.selectedChipBg else ConcatColors.controlWell)
                                    .border(1.dp, if (picked) ConcatColors.selectedChipBorder else ConcatColors.line, shape)
                                    .clickable(role = Role.Button) { onPick(family) }
                                    .semantics {
                                        contentDescription = family
                                        if (picked) stateDescription = "已选"
                                    }
                                    .padding(horizontal = Spacing.md, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    family,
                                    style = ConcatType.body.copy(fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal),
                                    color = if (picked) ConcatColors.fgHot else ConcatColors.fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).clearAndSetSemantics {},
                                )
                                if (picked) {
                                    ConcatIcon(ConcatIcons.Check, tint = ConcatColors.accent, size = 18.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

