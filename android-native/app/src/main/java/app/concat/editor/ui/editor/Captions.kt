// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import app.concat.editor.media.SilenceFound
import app.concat.editor.ui.Palette
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.OptionRow
import app.concat.editor.ui.components.PanelLabel
import app.concat.editor.ui.components.StepAdjustButton
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.theme.ConcatColors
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
    val clipId: String? = null,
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

    fun chooseClip(id: String) = _ui.update { if (it.step == CaptionsStep.Setup) it.copy(clipId = id, error = null) else it }
    fun chooseModel(id: String) = _ui.update { it.copy(model = id) }
    fun chooseLanguage(code: String?) = _ui.update { it.copy(language = code) }
    fun choosePlacement(value: String) = _ui.update { it.copy(placement = value) }
    fun chooseSize(value: String) = _ui.update { it.copy(size = value) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    fun transcribe() {
        val now = _ui.value
        val clip = now.clipId ?: return
        val model = now.model ?: return
        _ui.update { it.copy(step = CaptionsStep.Hearing, stage = "准备音频", fraction = 0f, error = null) }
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

    fun discard() = _ui.update { it.copy(step = CaptionsStep.Setup, segments = emptyList()) }

    /** The words, as corrected, over their clip as titles. */
    fun place(editor: EditorViewModel, done: () -> Unit) {
        val now = _ui.value
        val clip = now.clipId ?: return
        val segments = now.segments.filter { it.text.isNotBlank() }
        if (segments.isEmpty()) return
        editor.edit("Captions") { api.captionsPlace(path, clip, segments, now.placement, now.size) }
        _ui.update { it.copy(step = CaptionsStep.Setup, segments = emptyList()) }
        done()
    }
}

/** One caption sentence's words, alone: no lane style is touched here. */
@Composable
fun CaptionTextPanel(clip: Clip, onSave: (String) -> Unit, onClose: () -> Unit) {
    var text by remember(clip.id) { mutableStateOf(clip.text?.optString("content") ?: clip.name) }
    ToolPanel(
        "改这句文字",
        onClose = onClose,
        onConfirm = {
            if (text.isNotBlank()) onSave(text.trim())
            onClose()
        },
        onCancel = onClose,
        scope = "作用于：当前这一句字幕（只改这一句，不改全部字幕的样式）",
        modifier = Modifier.imePadding(),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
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
    val at = editorUi.position
    val current = lines.indexOfLast { it.start <= at + 1e-3 }
    var showNew by remember { mutableStateOf(false) }
    var showStyle by remember { mutableStateOf(false) }
    var showTidy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var timingFor by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    var runsFor by remember { mutableStateOf<String?>(null) }
    var silenceOpen by remember { mutableStateOf(false) }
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
                val copied = runCatching {
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        source.outputStream().use { output -> input.copyTo(output) }
                    }
                }.isSuccess
                if (copied) {
                    val text = runCatching { source.readText() }.getOrDefault("")
                    if (text.removePrefix("\uFEFF").trimStart().startsWith("WEBVTT", ignoreCase = true)) {
                        file.writeText(SubtitleText.vttToSrt(text))
                        source.delete()
                    } else if (!source.renameTo(file)) {
                        source.copyTo(file, overwrite = true)
                        source.delete()
                    }
                    if (file.length() == 0L) {
                        file.delete()
                        editor.say("这个字幕文件里没有可导入的句子。")
                        return@launch
                    }
                    val now = captions.ui.value
                    // The import's edit deletes the temp file once the engine has read it.
                    editor.importSrt(file, now.placement, now.size)
                } else {
                    source.delete()
                }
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
                            runCatching {
                                context.contentResolver.openOutputStream(uri)?.use { output ->
                                    file.inputStream().use { input -> input.copyTo(output) }
                                }
                            }
                            file.delete()
                        }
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
                            runCatching { vtt.writeText(SubtitleText.srtToVtt(srt.readText())) }
                            runCatching {
                                context.contentResolver.openOutputStream(uri)?.use { output ->
                                    vtt.inputStream().use { input -> input.copyTo(output) }
                                }
                            }
                            srt.delete()
                            vtt.delete()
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
    LaunchedEffect(preferClip, sound.size) {
        val wanted = preferClip?.takeIf { id -> sound.any { it.id == id } } ?: ui.clipId?.takeIf { id -> sound.any { it.id == id } }
        (wanted ?: sound.firstOrNull()?.id)?.let(captions::chooseClip)
    }
    LaunchedEffect(models.info.transcribers) {
        if (ui.model == null || models.info.transcribers.none { it.id == ui.model && it.downloaded }) {
            models.info.transcribers.firstOrNull { it.downloaded }?.let { captions.chooseModel(it.id) }
        }
    }
    LaunchedEffect(ui.model, models.info.transcribers) {
        val picked = models.info.transcribers.firstOrNull { it.id == ui.model }
        val allowed = picked?.languages ?: CAPTION_LANGUAGES.mapNotNull { it.first }.filter { it != "yue" }
        if (ui.language != null && (picked?.languageHint == false || ui.language !in allowed)) captions.chooseLanguage(null)
    }

    CompositionLocalProvider(LocalPanelScope provides "字幕轨上的 ${lines.size} 句") {
    ToolPanel("字幕", onClose = onDismiss, scroll = false, padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ui.error?.let {
                Text(it, color = ConcatColors.warn, fontSize = 12.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            when (ui.step) {
                CaptionsStep.Setup -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (lines.isNotEmpty()) {
                        ChoiceChips(
                            listOf("list", "new", "style", "tidy"),
                            when {
                                showStyle -> "style"
                                showNew -> "new"
                                showTidy -> "tidy"
                                else -> "list"
                            },
                            {
                                when (it) {
                                    "list" -> "字幕句子（${lines.size}）"
                                    "new" -> "识别与导入"
                                    "style" -> "全部字幕样式"
                                    else -> "全部字幕整理"
                                }
                            },
                            { mode ->
                                showStyle = mode == "style"
                                showNew = mode == "new"
                                showTidy = mode == "tidy"
                                if (mode != "list") timingFor = null
                            },
                        )
                    }
                    if (showStyle && lines.isNotEmpty()) {
                        val lane = view?.tracks?.firstOrNull { it.id == lines.first().trackId }
                        if (lane != null) CaptionStyleEditor(lane, editor)
                    } else if (showTidy && lines.isNotEmpty()) {
                        CaptionTidy(
                            replacing = replacing,
                            onReplacing = { replacing = it },
                            find = find,
                            onFind = { find = it },
                            replacement = replacement,
                            onReplacement = { replacement = it },
                            onResegment = { editor.resegmentCaptions() },
                            onTidy = { editor.tidyCaptions() },
                            onRemoveFillers = { editor.cutFillerCaptions() },
                            onCloseGaps = { editor.cutCaptionGaps() },
                            onCutSilence = { silenceOpen = true },
                            onReplace = { editor.replaceInCaptions(find, replacement) },
                            staleCount = stale.size,
                            onRereadStale = { speech.rereadStale(editor, stale.map { it.id }) },
                        )
                    } else if (!showNew && lines.isNotEmpty()) {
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
                            onStep = step,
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
                        )
                    } else {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (sound.isEmpty()) {
                                SectionLabel("先添加一段带人声的视频或音频。")
                            } else {
                                SectionLabel("识别哪一段的声音")
                                ChoiceChips(sound.map { it.id }, ui.clipId ?: "", { id ->
                                    val clip = sound.first { it.id == id }
                                    "${clip.name.ifBlank { clip.kind.name }.take(18)} · ${timecode(clip.start, view?.fps ?: 30.0)}"
                                }, captions::chooseClip)
                            }
                            SectionLabel("语音模型")
                            ModelPicker(models.info.transcribers, ui.model, models.downloads, { captions.chooseModel(it.id) }, store::download)
                            val picked = models.info.transcribers.firstOrNull { it.id == ui.model }
                            val codes = picked?.languages
                            val offered = when {
                                codes != null -> CAPTION_LANGUAGES.filter { it.first == null || it.first in codes }
                                picked?.languageHint == false -> CAPTION_LANGUAGES
                                // Whisper has no Cantonese code; the five-language models above do.
                                else -> CAPTION_LANGUAGES.filter { it.first != "yue" }
                            }
                            if (picked?.englishOnly != true && picked?.languageHint != false) {
                                SectionLabel("语言")
                                ChoiceChips(offered, offered.firstOrNull { it.first == ui.language } ?: offered.first(), { it.second }) {
                                    captions.chooseLanguage(it.first)
                                }
                            }
                            SectionLabel("位置")
                            ChoiceChips(listOf("top", "middle", "bottom"), ui.placement, { when (it) { "top" -> "顶部"; "middle" -> "居中"; else -> "底部" } }, captions::choosePlacement)
                            SectionLabel("大小")
                            ChoiceChips(listOf("small", "medium", "large"), ui.size, { when (it) { "small" -> "小"; "medium" -> "中"; else -> "大" } }, captions::chooseSize)
                            OutlinedButton(
                                onClick = { importSrt.launch(arrayOf("text/plain", "text/vtt", "application/x-subrip", "*/*")) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("导入字幕文件（SRT / VTT）") }
                            OutlinedButton(
                                onClick = { exportSrt.launch("字幕.srt") },
                                enabled = lines.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("导出 SRT（全部字幕）") }
                            OutlinedButton(
                                onClick = { exportVtt.launch("字幕.vtt") },
                                enabled = lines.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("导出 VTT（全部字幕）") }
                            Button(
                                onClick = captions::transcribe,
                                enabled = ui.clipId != null && models.info.transcribers.any { it.id == ui.model && it.downloaded },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("转写") }
                            if (lines.isEmpty()) {
                                SectionLabel("没有字幕也能按声音剪。")
                                TidyRow("剪掉静音", "按主轨画面自己的声音找停顿，整段剪掉，所有轨一起前移。", { silenceOpen = true })
                            }
                        }
                    }
                }
                CaptionsStep.Hearing -> {
                    JobProgress(ui.stage, ui.fraction)
                    SectionLabel("关闭此面板后仍会继续。")
                    OutlinedButton(onClick = captions::cancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
                }
                CaptionsStep.Review -> {
                    SectionLabel("识别到 ${ui.segments.size} 行，核对后放入。")
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(ui.segments) { index, segment ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        timecode(segment.start, view?.fps ?: 30.0),
                                        color = Palette.muted,
                                        fontSize = 11.sp,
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
                                    ) { Text("对半断开", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                                    if (index > 0) {
                                        TextButton(
                                            onClick = { captions.mergeSegment(index) },
                                            modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 行：并到上一行" },
                                        ) { Text("并到上一行", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = captions::discard, modifier = Modifier.weight(1f)) { Text("丢弃") }
                        Button(
                            onClick = { captions.place(editor, onDismiss) },
                            enabled = ui.segments.any { it.text.isNotBlank() },
                            modifier = Modifier.weight(1f),
                        ) { Text("放入") }
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().padding(bottom = 8.dp))
        }
    }
    }
    runsFor?.let { id ->
        view?.clip(id)?.let { clip ->
            CaptionRunDialog(
                content = clip.text?.optString("content").orEmpty(),
                onApply = { runs ->
                    editor.setCaptionRuns(clip.id, runs)
                    runsFor = null
                },
                onDismiss = { runsFor = null },
            )
        }
    }
    if (silenceOpen) {
        val lane = view?.let { shown -> shown.tracks.getOrNull(mainTrackIndex(shown))?.id }
        val picked = view?.clip(editorUi.selected)
        val onlyClip = picked?.takeIf { it.kind == ClipKind.Video && it.trackId == lane }?.id
        SilenceDialog(editor, onlyClip, view?.fps ?: 30.0) { silenceOpen = false }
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
    onStep: (Int) -> Unit,
    onTiming: (Clip) -> Unit,
    onShift: (Clip, Double) -> Unit,
    onLength: (Clip, Double) -> Unit,
    onFromPlayhead: (Clip) -> Unit,
    onSplit: (Clip) -> Unit,
    onRuns: (Clip) -> Unit,
    onMerge: (Clip, Clip) -> Unit,
    onCutSpan: (Clip) -> Unit,
) {
    SectionLabel("点一句从那里播放；共 ${lines.size} 句。")
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(lines, key = { _, clip -> clip.id }) { index, clip ->
            val now = index == current
            val link = links[clip.id]
            Column(
                Modifier.fillMaxWidth()
                    .background(if (now) ConcatColors.accentSoft else ConcatColors.raised, RoundedCornerShape(10.dp))
                    .clickable { if (editing != clip.id) onJump(clip) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${index + 1}",
                        color = if (now) ConcatColors.accent else Palette.muted,
                        fontSize = 11.sp,
                        modifier = Modifier.width(22.dp),
                    )
                    Text(timecode(clip.start, fps), color = Palette.muted, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    if (editing != clip.id) {
                        TextButton(
                            onClick = { onTiming(clip) },
                            modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：时间" },
                        ) { Text("时间", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                        TextButton(
                            onClick = { onEdit(clip) },
                            modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：改字" },
                        ) { Text("改", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                        TextButton(
                            onClick = { onReread(clip) },
                            modifier = Modifier.semantics {
                                contentDescription = "第 ${index + 1} 句：" + if (link != null) "重读这句" else "朗读这句"
                            },
                        ) { Text(if (link != null) "重读" else "朗读", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                        TextButton(
                            onClick = { onDelete(clip) },
                            modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：删除" },
                        ) {
                            Text("删", color = ConcatColors.danger, fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                }
                if (timingFor == clip.id) {
                    Text(
                        "开始 ${timecode(clip.start, fps)} · 时长 %.1f 秒".format(clip.duration),
                        color = Palette.muted,
                        fontSize = 11.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StepAdjustButton("开始 −0.1", "第 ${index + 1} 句：开始减 0.1 秒") { onShift(clip, -0.1) }
                        StepAdjustButton("开始 +0.1", "第 ${index + 1} 句：开始加 0.1 秒") { onShift(clip, 0.1) }
                        TextButton(
                            onClick = { onFromPlayhead(clip) },
                            modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：用播放位置的时间" },
                        ) { Text("用当前位置", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StepAdjustButton("时长 −0.1", "第 ${index + 1} 句：时长减 0.1 秒") { onLength(clip, -0.1) }
                        StepAdjustButton("时长 +0.1", "第 ${index + 1} 句：时长加 0.1 秒") { onLength(clip, 0.1) }
                        if (playhead > clip.start + 0.05 && playhead < clip.end - 0.05) {
                            TextButton(
                                onClick = { onSplit(clip) },
                                modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：在这里分开" },
                            ) { Text("在这里分开", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                        }
                        lines.getOrNull(index + 1)?.let { next ->
                            TextButton(
                                onClick = { onMerge(clip, next) },
                                modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：合并下一句" },
                            ) { Text("合并下一句", fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {}) }
                        }
                    }
                    SectionLabel("播放位置在 ${timecode(playhead, fps)}。")
                    TextButton(
                        onClick = { onCutSpan(clip) },
                        modifier = Modifier.semantics { contentDescription = "第 ${index + 1} 句：连同视频剪掉" },
                    ) {
                        Text(
                            "连同画面剪掉这一句",
                            color = ConcatColors.danger,
                            fontSize = 12.sp,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
                if (editing == clip.id) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraft,
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("取消") }
                        TextButton(onClick = { onRuns(clip) }) { Text("局部强调", fontSize = 12.sp) }
                        Button(
                            onClick = { onSave(clip) },
                            enabled = draft.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) { Text(if (link != null) "只保存" else "保存") }
                    }
                    if (link != null) {
                        Button(
                            onClick = { onSaveAndReread(clip) },
                            enabled = draft.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("保存并重读") }
                    }
                } else {
                    Text(
                        clip.text?.optString("content") ?: clip.name,
                        color = ConcatColors.fg,
                        fontSize = 13.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (link != null && link.text != (clip.text?.optString("content") ?: clip.name)) {
                        Text("朗读还是旧文字", color = ConcatColors.warn, fontSize = 11.sp)
                    }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onStep(-1) }, enabled = lines.size > 1, modifier = Modifier.weight(1f)) { Text("上一句") }
        OutlinedButton(onClick = { onStep(1) }, enabled = lines.size > 1, modifier = Modifier.weight(1f)) { Text("下一句") }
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
    var style by remember(lane.id) { mutableStateOf(JSONObject(base.toString())) }
    var offsetY by remember(lane.id) { mutableFloatStateOf(captions.optDouble("offsetY", 0.0).toFloat()) }
    var localSize by remember(lane.id) { mutableFloatStateOf(style.optDouble("fontSize", 0.05).toFloat()) }
    var localLine by remember(lane.id) { mutableFloatStateOf(style.optDouble("lineHeight", 1.2).toFloat()) }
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
        SectionLabel("模板（一次改全部字幕）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            for (name in listOf("白字黑边", "黑底白字", "黄字描边", "大字标题")) {
                StyleChip(name, false) {
                    commit { look ->
                        when (name) {
                            "白字黑边" -> {
                                look.put("color", "#ffffff")
                                look.put("strokeColor", "#000000")
                                look.put("strokeWidth", 0.005)
                                look.put("shadow", false)
                                look.put("background", "")
                            }
                            "黑底白字" -> {
                                look.put("color", "#ffffff")
                                look.put("background", "#000000aa")
                                look.put("backgroundRadius", 0.02)
                                look.put("backgroundPaddingX", 0.02)
                                look.put("backgroundPaddingY", 0.01)
                                look.put("strokeWidth", 0.0)
                                look.put("shadow", false)
                            }
                            "黄字描边" -> {
                                look.put("color", "#ffd60a")
                                look.put("strokeColor", "#000000")
                                look.put("strokeWidth", 0.005)
                                look.put("shadow", true)
                                look.put("background", "")
                            }
                            else -> {
                                look.put("fontSize", 0.1)
                                look.put("fontWeight", 900.0)
                                look.put("color", "#ffffff")
                                look.put("strokeColor", "#000000")
                                look.put("strokeWidth", 0.006)
                            }
                        }
                    }
                }
            }
        }
        SectionLabel("字体")
        OutlinedButton(onClick = { pickingFont = true }, modifier = Modifier.fillMaxWidth()) {
            Text("字体：${style.optString("fontFamily").ifBlank { "默认" }}")
        }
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
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (hex in TEXT_COLOURS) {
                val picked = hex.equals(colour, ignoreCase = true)
                Box(
                    Modifier.size(30.dp).clip(CircleShape)
                        .border(if (picked) 2.dp else 1.dp, if (picked) ConcatColors.accent else ConcatColors.lineStrong, CircleShape)
                        .clip(CircleShape)
                        .background(colourOf(hex))
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { commit { it.put("color", hex) } }
                        .semantics { contentDescription = "颜色：${colourName(hex)}${if (picked) "，已选" else ""}" },
                )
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
) {
    var from by remember(content) { mutableIntStateOf(-1) }
    var to by remember(content) { mutableIntStateOf(-1) }
    var colour by remember(content) { mutableStateOf("#ffd60a") }
    var bold by remember(content) { mutableStateOf(true) }
    val first = if (from < 0) -1 else minOf(from, if (to >= 0) to else from)
    val last = if (from < 0) -1 else maxOf(from, if (to >= 0) to else from)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("点第一个字和最后一个字，选中要强调的一段。")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    content.forEachIndexed { index, ch ->
                        val picked = first >= 0 && index in first..last
                        Box(
                            Modifier.clip(RoundedCornerShape(4.dp))
                                .background(if (picked) ConcatColors.accentSoft else ConcatColors.raised)
                                .clickable {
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
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                        ) { Text(ch.toString(), color = ConcatColors.fg, fontSize = 17.sp) }
                    }
                }
                SectionLabel("颜色")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (hex in TEXT_COLOURS) {
                        val picked = hex.equals(colour, ignoreCase = true)
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .border(if (picked) 2.dp else 1.dp, if (picked) ConcatColors.accent else ConcatColors.lineStrong, CircleShape)
                                .clip(CircleShape)
                                .background(colourOf(hex))
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { colour = hex }
                                .semantics { contentDescription = "颜色：${colourName(hex)}${if (picked) "，已选" else ""}" },
                        )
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
                        val run = JSONObject().put("start", first).put("end", last + 1).put("color", colour)
                        if (bold) run.put("fontWeight", 700.0)
                        onApply(JSONArray().put(run))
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

/** The sensitivity names, and the level each holds a pause under, in decibels. */
private val SILENCE_LEVELS = listOf("保守" to -35.0, "标准" to -30.0, "激进" to -25.0)

/** How long a pause must last to be worth cutting, in seconds. */
private val SILENCE_PAUSES = listOf(0.5, 0.8, 1.2)

/**
 * Cuts the film's own quiet stretches: the pauses found from the sound
 * itself rather than from the captions. The search reads the main lane's
 * waveforms; the panel shows what it found before anything is cut, and
 * the cut itself is one undo step.
 */
@Composable
private fun SilenceDialog(editor: EditorViewModel, onlyClip: String?, fps: Double, onDismiss: () -> Unit) {
    var whole by remember { mutableStateOf(onlyClip == null) }
    var level by remember { mutableIntStateOf(1) }
    var pause by remember { mutableStateOf(0.8) }
    var found by remember { mutableStateOf<SilenceFound?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun detect() {
        if (busy) return
        found = null
        busy = true
        scope.launch {
            val result = try {
                editor.findSilence(if (whole) null else onlyClip, SILENCE_LEVELS[level].second, pause)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                editor.say("没能读出声音：${error.message ?: "引擎没有回答"}")
                null
            }
            busy = false
            if (result != null) {
                found = result
                if (result.cuts.isEmpty()) editor.say("没有找到够长的静音。")
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("剪掉静音") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("按主轨画面自己的声音找停顿，不看字幕。")
                if (onlyClip != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StyleChip("全片", whole) {
                            whole = true
                            found = null
                        }
                        StyleChip("当前片段", !whole) {
                            whole = false
                            found = null
                        }
                    }
                }
                SectionLabel("灵敏度")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SILENCE_LEVELS.forEachIndexed { index, (name, _) ->
                        StyleChip(name, level == index) {
                            level = index
                            found = null
                        }
                    }
                }
                SectionLabel("最短停顿")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SILENCE_PAUSES.forEach { seconds ->
                        StyleChip("%.1f 秒".format(seconds), kotlin.math.abs(pause - seconds) < 1e-6) {
                            pause = seconds
                            found = null
                        }
                    }
                }
                val result = found
                when {
                    busy -> SectionLabel("正在听声音…")
                    result == null -> SectionLabel("先检测，看看找到几段再决定。")
                    result.cuts.isEmpty() -> SectionLabel("没有找到够长的静音。可以调灵敏度再试。")
                    else -> {
                        SectionLabel("找到 ${result.cuts.size} 段静音，共 ${"%.1f".format(result.saved)} 秒。")
                        result.cuts.maxByOrNull { it.to - it.from }?.let { longest ->
                            SectionLabel(
                                "最长一段 ${"%.1f".format(longest.to - longest.from)} 秒，在 ${timecode(longest.from, fps)} 附近。",
                            )
                        }
                        SectionLabel("每段两边各留 0.15 秒呼吸。")
                    }
                }
            }
        },
        confirmButton = {
            val result = found
            if (result != null && result.cuts.isNotEmpty()) {
                Button(onClick = {
                    editor.cutSilence(result)
                    onDismiss()
                }) { Text("剪掉") }
            } else {
                TextButton(onClick = { detect() }, enabled = !busy) { Text(if (busy) "检测中…" else "检测") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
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
    onRemoveFillers: () -> Unit,
    onCloseGaps: () -> Unit,
    onCutSilence: () -> Unit,
    onReplace: () -> Unit,
    staleCount: Int,
    onRereadStale: () -> Unit,
) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel("以下每一项都作用于全部字幕，不只是当前一句。")
        TidyRow("按标点断句", "一句里含多个句号时拆成多条，时间按字数分摊。", onResegment)
        TidyRow("清理标点", "全角字母数字转半角，补齐中文标点，压缩多余空格。", onTidy)
        TidyRow("删水词", "整句只有「嗯」「啊」「那个」这类语气词的，连画面一起剪掉。", onRemoveFillers)
        TidyRow("剪掉空档", "几句字幕之间的停顿一起剪掉，所有轨一起前移。", onCloseGaps)
        TidyRow("剪掉静音", "按主轨画面自己的声音找停顿，整段剪掉，所有轨一起前移。", onCutSilence)
        if (staleCount > 0) {
            TidyRow(
                "重读改过的句子（$staleCount）",
                "文字改过、已有朗读的句子按原音色重读；系统语音的句子会跳过；云端音色按字符计费。",
                onRereadStale,
            )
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
                OutlinedButton(onClick = { onReplacing(false) }, modifier = Modifier.weight(1f)) { Text("收起") }
                Button(onClick = onReplace, enabled = find.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("全部替换") }
            }
        } else {
            TidyRow("批量替换", "整条轨里所有句子的文字做查找替换。", { onReplacing(true) })
        }
    }
}

/** One whole-lane action: its name, and a line saying what it changes. */
@Composable
private fun TidyRow(title: String, hint: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ConcatColors.raised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, fontSize = 14.sp, color = ConcatColors.fg)
        Text(hint, color = Palette.muted, fontSize = 11.sp)
    }
}

@Composable
fun FontPickerDialog(families: List<String>, selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        title = { Text("字体") },
        text = {
            if (families.isEmpty()) {
                Text("正在读取字体…", color = Palette.muted, fontSize = 13.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel("共 ${families.size} 款，超出 6 款收进「更多」。")
                    OptionRow(
                        options = families,
                        selected = families.firstOrNull { it.equals(selected, ignoreCase = true) },
                        label = { it },
                        onSelect = onPick,
                    )
                }
            }
        },
    )
}
