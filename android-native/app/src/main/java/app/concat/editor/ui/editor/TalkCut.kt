// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ModelInfo
import app.concat.editor.concat
import app.concat.editor.media.PauseMark
import app.concat.editor.media.TalkCut
import app.concat.editor.media.TalkWord
import app.concat.editor.models.ModelDownload
import app.concat.editor.models.SherpaModels
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.ToggleChip
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import app.concat.editor.ui.timecode
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One transcribed sentence of the working script: the words it spans, [first] to [last] inclusive. */
data class TalkLine(val start: Double, val end: Double, val first: Int, val last: Int)

enum class TalkStep { Setup, Hearing, Ready }

data class TalkCutUi(
    /** 0: pauses from the sound itself; 1: transcript to mark and cut. */
    val mode: Int = 0,
    // -- 按声音剪停顿 --
    val soundWhole: Boolean = true,
    val soundLevel: Int = 1,
    val soundMinPause: Double = TalkCut.DEFAULT_SILENCE_PAUSE,
    val soundKeep: Double = TalkCut.DEFAULT_SILENCE_KEEP,
    val soundBusy: Boolean = false,
    /** The pauses found, earliest first; null before the first search. */
    val soundCuts: List<Pair<Double, Double>>? = null,
    val soundPicked: Set<Int> = emptySet(),
    // -- 转写后剪口播 --
    val step: TalkStep = TalkStep.Setup,
    val whole: Boolean = true,
    val model: String? = null,
    val stage: String = "",
    val fraction: Float = 0f,
    val error: String? = null,
    val words: List<TalkWord> = emptyList(),
    val lines: List<TalkLine> = emptyList(),
    val filler: Set<Int> = emptySet(),
    val repeat: Set<Int> = emptySet(),
    val marked: Set<Int> = emptySet(),
    val minPause: Double = TalkCut.DEFAULT_MIN_PAUSE,
    val keep: Double = TalkCut.DEFAULT_KEEP,
    val pauses: List<PauseMark> = emptyList(),
    val markedPauses: Set<Int> = emptySet(),
    val skippedClips: Int = 0,
    val mutedSkipped: Int = 0,
    /** Main-track clip fingerprint when sound/transcript results were computed. */
    val resultSignature: String? = null,
    val prevMarked: Set<Int>? = null,
    val prevMarkedPauses: Set<Int>? = null,
    /** False when the transcript came from a sentence-only model (e.g. Qwen3-ASR) without exact word times. */
    val wordLevel: Boolean = true,
)

private fun mainTrackSignature(view: app.concat.editor.api.ProjectView?): String {
    if (view == null) return ""
    val clean = view.withoutSoundLayers()
    val mainId = clean.tracks.getOrNull(mainTrackIndex(clean))?.id ?: return ""
    return clean.clips
        .filter { it.trackId == mainId && (it.kind == ClipKind.Video || it.kind == ClipKind.Image) }
        .sortedBy { it.start }
        .joinToString("|") {
            "%s:%.3f:%.3f:%.3f:%d".format(it.id, it.start, it.duration, it.sourceStart, if (it.muted) 1 else 0)
        }
}

/**
 * 剪口播: cutting the pauses, the breath and the stumbles out of someone
 * talking, without a caption track. Two ways in: find the pauses from the
 * main lane's own sound, or transcribe on the phone into a working script
 * where every word, pause and whole sentence can be ticked or unticked.
 */
class TalkCutViewModel(application: Application, private val path: String) : AndroidViewModel(application) {
    private val app = application.concat
    private val api = app.api
    private val _ui = MutableStateFlow(TalkCutUi())
    val ui: StateFlow<TalkCutUi> = _ui
    private var job: Job? = null
    private var previewJob: Job? = null

    fun setMode(mode: Int) = _ui.update { it.copy(mode = mode) }

    fun stopPreview(editor: EditorViewModel? = null) {
        val wasRunning = previewJob?.isActive == true
        previewJob?.cancel()
        previewJob = null
        if (wasRunning) editor?.pause()
    }

    fun previewRange(editor: EditorViewModel, from: Double, to: Double) {
        previewJob?.cancel()
        val spanMs = ((to - from).coerceAtLeast(0.15) * 1000.0).toLong().coerceAtMost(30_000L)
        editor.scrubTo(from, live = true)
        editor.setPlayingSilent(true)
        previewJob = viewModelScope.launch {
            kotlinx.coroutines.delay(spanMs)
            editor.pause()
            previewJob = null
        }
    }

    /** Clears stale detection/transcript timestamps if the main track changed outside the panel. */
    fun invalidateIfStale(currentSig: String, editor: EditorViewModel? = null): Boolean {
        val saved = _ui.value.resultSignature ?: return false
        if (saved == currentSig) return false
        stopPreview(editor)
        clearAfterCut()
        editor?.say("时间轴已改动，请重新检测或转写。")
        return true
    }

    override fun onCleared() {
        previewJob?.cancel()
        job?.cancel()
    }

    // -- sound pauses --

    fun setSoundWhole(whole: Boolean) = _ui.update { it.copy(soundWhole = whole, whole = whole, soundCuts = null, soundPicked = emptySet(), resultSignature = if (it.step == TalkStep.Ready) it.resultSignature else null) }
    fun setSoundLevel(level: Int) = _ui.update { it.copy(soundLevel = level, soundCuts = null, soundPicked = emptySet()) }
    fun setSoundMinPause(seconds: Double) = _ui.update { it.copy(soundMinPause = seconds, soundCuts = null, soundPicked = emptySet()) }
    fun setSoundKeep(seconds: Double) = _ui.update { it.copy(soundKeep = seconds, soundCuts = null, soundPicked = emptySet()) }

    fun toggleSoundCut(index: Int) = _ui.update {
        it.copy(soundPicked = if (index in it.soundPicked) it.soundPicked - index else it.soundPicked + index)
    }

    fun pickAllSound(on: Boolean) = _ui.update { state ->
        state.copy(soundPicked = if (on) state.soundCuts?.indices?.toSet() ?: emptySet() else emptySet())
    }

    fun detect(editor: EditorViewModel, onlyClip: String?) {
        val now = _ui.value
        if (now.soundBusy) return
        _ui.update { it.copy(soundBusy = true, soundCuts = null, soundPicked = emptySet()) }
        viewModelScope.launch {
            val result = try {
                editor.findSilence(
                    if (now.soundWhole) null else onlyClip,
                    TalkCut.SILENCE_LEVELS[now.soundLevel].second,
                    now.soundMinPause,
                    now.soundKeep,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                editor.say("没能读出声音：${error.message ?: "引擎没有回答"}")
                null
            }
            if (result == null) {
                _ui.update { it.copy(soundBusy = false) }
                return@launch
            }
            val cuts = result.cuts.sortedBy { it.from }.map { it.from to it.to }
            val sig = mainTrackSignature(editor.ui.value.view)
            _ui.update { it.copy(soundBusy = false, soundCuts = cuts, soundPicked = cuts.indices.toSet(), resultSignature = sig) }
            if (cuts.isEmpty()) editor.say("没有找到够长的停顿。")
        }
    }

    // -- transcript --

    fun setWhole(whole: Boolean) = _ui.update { it.copy(whole = whole, soundWhole = whole, soundCuts = null, soundPicked = emptySet()) }
    fun setModel(id: String) = _ui.update { it.copy(model = id, error = null) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    fun transcribe(editor: EditorViewModel) {
        val now = _ui.value
        val model = now.model?.let { SherpaModels.find(it) } ?: return
        if (!SherpaModels.installed(app, model)) return
        val view = editor.ui.value.view?.withoutSoundLayers() ?: return
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return
        val picked = view.clip(editor.ui.value.selected)
        val onlyClip = picked?.takeIf { it.kind == ClipKind.Video && it.trackId == mainId && it.duration > 0 }?.id
        val scopedVideos = view.clips
            .filter { it.trackId == mainId && it.kind == ClipKind.Video && it.duration > 0 }
            .filter { now.whole || onlyClip == null || it.id == onlyClip }
            .sortedBy { it.start }
        val mutedCount = scopedVideos.count { it.muted }
        val clips = scopedVideos.filter { !it.muted }
        if (clips.isEmpty()) {
            _ui.update {
                it.copy(
                    error = if (mutedCount > 0) "主轨上的画面都已静音，请先取消静音再转写。" else "主轨上没有可以转写的画面片段。",
                )
            }
            return
        }
        val sig = mainTrackSignature(editor.ui.value.view)
        job?.cancel()
        _ui.update {
            it.copy(
                step = TalkStep.Hearing,
                stage = "准备音频",
                fraction = 0f,
                error = null,
                words = emptyList(),
                lines = emptyList(),
                filler = emptySet(),
                repeat = emptySet(),
                marked = emptySet(),
                pauses = emptyList(),
                markedPauses = emptySet(),
                skippedClips = 0,
                mutedSkipped = mutedCount,
                resultSignature = null,
            )
        }
        job = viewModelScope.launch(Dispatchers.IO) {
            val words = mutableListOf<TalkWord>()
            val lines = mutableListOf<TalkLine>()
            var skipped = 0
            var failed = 0
            try {
                for ((index, clip) in clips.withIndex()) {
                    if (!isActive) throw CancellationException()
                    if (clip.speedCurve.isNotEmpty() || clip.speed <= 0.0) {
                        skipped++
                        continue
                    }
                    val speed = clip.speed.takeIf { it > 0.0 } ?: 1.0
                    val wav = File(app.cacheDir, "talkcut-${clip.id}-${System.currentTimeMillis()}.wav")
                    try {
                        api.captionsAudio(path, clip.id, wav.absolutePath)
                        if (!isActive) throw CancellationException()
                        val base = index.toFloat() / clips.size
                        val heard = app.asr.transcribe(wav, model.id, null) { stage, fraction ->
                            _ui.update {
                                it.copy(stage = stage, fraction = (base + fraction / clips.size).coerceIn(0f, 1f))
                            }
                            isActive
                        }
                        if (!isActive) throw CancellationException()
                        fun map(time: Double): Double = (clip.start + time / speed).coerceIn(clip.start, clip.end)
                        for (segment in heard) {
                            val lineFirst = words.size
                            if (segment.words.isNotEmpty()) {
                                for (word in segment.words) {
                                    if (word.text.isBlank()) continue
                                    val from = map(word.start)
                                    val to = map(word.end).coerceAtLeast(from)
                                    words += TalkWord(from, to, word.text)
                                }
                            } else if (segment.text.isNotBlank()) {
                                val from = map(segment.start)
                                val to = map(segment.end).coerceAtLeast(from)
                                words += TalkWord(from, to, segment.text)
                            }
                            if (words.size > lineFirst) {
                                lines += TalkLine(words[lineFirst].start, words[words.size - 1].end, lineFirst, words.size - 1)
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        failed++
                    } finally {
                        wav.delete()
                    }
                }
                if (words.isEmpty()) {
                    val message = when {
                        skipped > 0 && failed == 0 -> "转写的片段带变速曲线，暂时跳过了。"
                        failed > 0 -> "没能读出这段的声音。"
                        else -> "没有听到说话。"
                    }
                    _ui.update { it.copy(step = TalkStep.Setup, stage = "", fraction = 0f, error = message) }
                    return@launch
                }
                val wordLevel = model.hasWordTimestamps
                val filler = if (wordLevel) TalkCut.fillers(words) else emptySet()
                val repeat = if (wordLevel) TalkCut.repeats(words) else emptySet()
                val pauses = TalkCut.pauses(words, now.minPause, now.keep)
                _ui.update {
                    it.copy(
                        step = TalkStep.Ready,
                        stage = "",
                        fraction = 0f,
                        error = null,
                        words = words,
                        lines = lines,
                        filler = filler,
                        repeat = repeat,
                        marked = filler + repeat,
                        pauses = pauses,
                        wordLevel = wordLevel,
                        markedPauses = pauses.indices.toSet(),
                        skippedClips = skipped,
                        resultSignature = sig,
                    )
                }
            } catch (error: CancellationException) {
                _ui.update { it.copy(step = TalkStep.Setup, stage = "", fraction = 0f) }
                throw error
            } catch (error: Exception) {
                _ui.update {
                    it.copy(step = TalkStep.Setup, stage = "", fraction = 0f, error = error.message ?: "识别失败。")
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _ui.update { it.copy(step = TalkStep.Setup, stage = "", fraction = 0f) }
    }

    fun toggleWord(index: Int) = _ui.update {
        it.copy(marked = if (index in it.marked) it.marked - index else it.marked + index)
    }

    fun toggleLine(line: TalkLine) = _ui.update { state ->
        val range = (line.first..line.last).toSet()
        val all = range.isNotEmpty() && range.all { it in state.marked }
        state.copy(marked = if (all) state.marked - range else state.marked + range)
    }

    fun togglePause(index: Int) = _ui.update {
        val next = if (index in it.markedPauses) it.markedPauses - index else it.markedPauses + index
        it.copy(markedPauses = next)
    }

    fun toggleFiller() = _ui.update { state ->
        val all = state.filler.isNotEmpty() && state.filler.all { it in state.marked }
        state.copy(marked = if (all) state.marked - state.filler else state.marked + state.filler)
    }

    fun toggleRepeat() = _ui.update { state ->
        val all = state.repeat.isNotEmpty() && state.repeat.all { it in state.marked }
        state.copy(marked = if (all) state.marked - state.repeat else state.marked + state.repeat)
    }

    fun togglePauses() = _ui.update { state ->
        val all = state.pauses.isNotEmpty() && state.pauses.indices.all { it in state.markedPauses }
        state.copy(markedPauses = if (all) emptySet() else state.pauses.indices.toSet())
    }

    fun clearMarks() = _ui.update {
        if (it.marked.isEmpty() && it.markedPauses.isEmpty()) it
        else it.copy(prevMarked = it.marked, prevMarkedPauses = it.markedPauses, marked = emptySet(), markedPauses = emptySet())
    }

    fun restoreMarks() = _ui.update {
        val m = it.prevMarked
        val p = it.prevMarkedPauses
        if (m == null && p == null) it
        else it.copy(marked = m ?: emptySet(), markedPauses = p ?: emptySet(), prevMarked = null, prevMarkedPauses = null)
    }

    fun setMinPause(seconds: Double) = _ui.update { state ->
        if (state.words.isEmpty()) {
            state.copy(minPause = seconds)
        } else {
            val pauses = TalkCut.pauses(state.words, seconds, state.keep)
            state.copy(minPause = seconds, pauses = pauses, markedPauses = pauses.indices.toSet())
        }
    }

    fun setKeep(seconds: Double) = _ui.update { state ->
        if (state.words.isEmpty()) {
            state.copy(keep = seconds)
        } else {
            val pauses = TalkCut.pauses(state.words, state.minPause, seconds)
            state.copy(keep = seconds, pauses = pauses, markedPauses = pauses.indices.toSet())
        }
    }

    /** Back to the start after a cut or a closed sheet: the transcript's times no longer fit the film. */
    fun clearAfterCut() = _ui.update {
        it.copy(
            soundCuts = null,
            soundPicked = emptySet(),
            step = TalkStep.Setup,
            stage = "",
            fraction = 0f,
            error = null,
            words = emptyList(),
            lines = emptyList(),
            filler = emptySet(),
            repeat = emptySet(),
            marked = emptySet(),
            pauses = emptyList(),
            markedPauses = emptySet(),
            skippedClips = 0,
            mutedSkipped = 0,
            resultSignature = null,
            prevMarked = null,
            prevMarkedPauses = null,
        )
    }
}

@Composable
fun TalkCutSheet(
    talk: TalkCutViewModel,
    editor: EditorViewModel,
    onDismiss: () -> Unit,
    onExpand: () -> Unit = {},
    fromClip: Boolean = false,
) {
    val ui by talk.ui.collectAsStateWithLifecycle()
    val editorUi by editor.ui.collectAsStateWithLifecycle()
    val store = editor.models
    val models by store.state.collectAsStateWithLifecycle()
    val hasResults = (ui.mode == 0 && !ui.soundCuts.isNullOrEmpty()) || (ui.mode == 1 && ui.step == TalkStep.Ready)
    val currentSig = remember(editorUi.view) { mainTrackSignature(editorUi.view) }
    LaunchedEffect(currentSig, ui.resultSignature) {
        if (ui.resultSignature != null && currentSig.isNotEmpty() && ui.resultSignature != currentSig) {
            talk.invalidateIfStale(currentSig, editor)
        }
    }
    LaunchedEffect(hasResults) { if (hasResults) onExpand() }
    val view = editorUi.view?.withoutSoundLayers()
    val fps = view?.fps ?: 30.0
    val mainId = view?.let { v -> v.tracks.getOrNull(mainTrackIndex(v))?.id }
    val picked = view?.clip(editorUi.selected)
    val onlyClip = picked?.takeIf { it.kind == ClipKind.Video && it.trackId == mainId && it.duration > 0 }?.id
    // Default scope follows entry point (F-07): clip menu -> current clip, project bar -> whole track.
    LaunchedEffect(fromClip, onlyClip) {
        if (ui.soundCuts == null && ui.step == TalkStep.Setup) {
            val whole = !(fromClip && onlyClip != null)
            talk.setSoundWhole(whole)
            talk.setWhole(whole)
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val orderedTranscribers = remember(models.info.transcribers) {
        models.info.transcribers.sortedByDescending { it.hasWordTimestamps }
    }
    LaunchedEffect(Unit) { store.refresh() }
    LaunchedEffect(Unit, models.info.transcribers) {
        val wanted = ui.model?.takeIf { id -> models.info.transcribers.any { it.id == id && it.downloaded } }
        if (wanted == null) {
            SherpaModels.preferredInstalled(context, models.info.transcribers, requireWordTimestamps = true)
                ?.let { talk.setModel(it.id) }
        }
    }
    val transcriptSpans = remember(ui.words, ui.marked, ui.pauses, ui.markedPauses) {
        if (ui.step == TalkStep.Ready) TalkCut.spans(ui.words, ui.marked, ui.pauses, ui.markedPauses) else emptyList()
    }
    val transcriptSaved = remember(transcriptSpans) { transcriptSpans.sumOf { it.second - it.first } }
    var cutting by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalPanelScope provides "剪掉停顿、水词和重复词；不生成字幕轨，一步撤销") {
        ToolPanel(
            "剪口播",
            onClose = onDismiss,
            scroll = false,
            padding = PaddingValues(0.dp),
            footer = {
                when (ui.mode) {
                    0 -> {
                        val cuts = ui.soundCuts
                        if (cuts != null && cuts.isNotEmpty()) {
                            val pickedCuts = cuts.filterIndexed { index, _ -> index in ui.soundPicked }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                GhostButton(
                                    if (ui.soundBusy) "听声音中…" else "重新检测",
                                    onClick = { talk.detect(editor, onlyClip) },
                                    enabled = !ui.soundBusy && !cutting,
                                    modifier = Modifier.weight(0.9f),
                                )
                                AccentButton(
                                    if (cutting) "正在剪辑…" else "剪掉 ${pickedCuts.size} 段",
                                    onClick = {
                                        if (talk.invalidateIfStale(currentSig, editor)) return@AccentButton
                                        talk.stopPreview(editor)
                                        cutting = true
                                        val saved = pickedCuts.sumOf { it.second - it.first }
                                        editor.cutRanges(
                                            "剪掉停顿",
                                            pickedCuts,
                                            "剪掉 ${pickedCuts.size} 段停顿，片子短了 %.1f 秒。".format(saved),
                                        ) { ok ->
                                            cutting = false
                                            if (ok) {
                                                talk.clearAfterCut()
                                                onDismiss()
                                            }
                                        }
                                    },
                                    enabled = pickedCuts.isNotEmpty() && !cutting,
                                    modifier = Modifier.weight(1.3f),
                                )
                            }
                        } else {
                            AccentButton(
                                if (ui.soundBusy) "正在听声音…" else if (cuts == null) "检测停顿" else "重新检测",
                                onClick = { talk.detect(editor, onlyClip) },
                                enabled = !ui.soundBusy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    else -> when (ui.step) {
                        TalkStep.Setup -> AccentButton(
                            "开始转写",
                            onClick = { talk.transcribe(editor) },
                            enabled = ui.model != null && models.info.transcribers.any { it.id == ui.model && it.downloaded },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TalkStep.Hearing -> GhostButton(
                            "取消转写",
                            onClick = talk::cancel,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TalkStep.Ready -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            GhostButton(
                                "试听第一处",
                                onClick = {
                                    transcriptSpans.firstOrNull()?.let { first ->
                                        talk.previewRange(editor, first.first, first.second)
                                    }
                                },
                                enabled = transcriptSpans.isNotEmpty() && !cutting,
                                modifier = Modifier.weight(1f),
                            )
                            AccentButton(
                                if (cutting) "正在剪辑…" else "剪掉 ${transcriptSpans.size} 段",
                                onClick = {
                                    if (talk.invalidateIfStale(currentSig, editor)) return@AccentButton
                                    talk.stopPreview(editor)
                                    cutting = true
                                    editor.cutRanges(
                                        "剪口播",
                                        transcriptSpans,
                                        "剪掉 ${transcriptSpans.size} 段，片子短了 %.1f 秒。".format(transcriptSaved),
                                    ) { ok ->
                                        cutting = false
                                        if (ok) {
                                            talk.clearAfterCut()
                                            onDismiss()
                                        }
                                    }
                                },
                                enabled = transcriptSpans.isNotEmpty() && !cutting,
                                modifier = Modifier.weight(1.2f),
                            )
                        }
                    }
                }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SegmentedControl(
                    options = listOf(0, 1),
                    selected = ui.mode,
                    label = { if (it == 0) "按声音剪停顿" else "转写后剪口播" },
                    onSelect = talk::setMode,
                )
                when (ui.mode) {
                    0 -> SoundPauses(talk, editor, ui, onlyClip, fps)
                    else -> TranscriptMode(
                        talk, editor, ui, onlyClip, fps,
                        orderedTranscribers, models.downloads, store::download,
                        transcriptSpans, transcriptSaved,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SoundPauses(
    talk: TalkCutViewModel,
    editor: EditorViewModel,
    ui: TalkCutUi,
    onlyClip: String?,
    fps: Double,
) {
    var showParams by remember { mutableStateOf(false) }
    val levelName = TalkCut.SILENCE_LEVELS.getOrNull(ui.soundLevel)?.first ?: "标准"
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onlyClip != null) {
            SegmentedControl(
                options = listOf(true, false),
                selected = ui.soundWhole,
                label = { if (it) "整个主轨" else "当前片段" },
                onSelect = talk::setSoundWhole,
            )
        }
        ParamSummaryBar(
            summary = "灵敏度：$levelName · 最短 %.1fs · 留 ${ui.soundKeep}s".format(ui.soundMinPause),
            expanded = showParams,
            onToggle = { showParams = !showParams },
        )
        if (showParams) {
            PickRow("灵敏度") {
                ChoiceChips(
                    TalkCut.SILENCE_LEVELS.indices.toList(),
                    ui.soundLevel,
                    { TalkCut.SILENCE_LEVELS[it].first },
                    talk::setSoundLevel,
                )
            }
            PickRow("最短停顿") {
                ChoiceChips(TalkCut.MIN_PAUSES, ui.soundMinPause, { "%.1f 秒".format(it) }, talk::setSoundMinPause)
            }
            PickRow("两边各留") {
                ChoiceChips(TalkCut.KEEPS, ui.soundKeep, { "$it 秒" }, talk::setSoundKeep)
            }
        }
        val cuts = ui.soundCuts
        if (cuts != null && cuts.isEmpty()) {
            SectionLabel("没有找到够长的停顿，可调整上方参数再试。")
        } else if (cuts != null) {
            val pickedCuts = cuts.filterIndexed { index, _ -> index in ui.soundPicked }
            val saved = pickedCuts.sumOf { it.second - it.first }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "共 ${cuts.size} 段 · 已勾 ${pickedCuts.size} 段（省 %.1fs）".format(saved),
                    style = ConcatType.label,
                    color = ConcatColors.fg,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { talk.pickAllSound(true) },
                    modifier = Modifier.semantics { contentDescription = "全选全部停顿" },
                ) { Text("全选", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                TextButton(
                    onClick = { talk.pickAllSound(false) },
                    modifier = Modifier.semantics { contentDescription = "取消全选停顿" },
                ) { Text("全不选", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
            }
            for ((index, cut) in cuts.withIndex()) {
                CutRow(
                    index, cut, index in ui.soundPicked, fps,
                    onToggle = { talk.toggleSoundCut(index) },
                    onPreview = { talk.previewRange(editor, cut.first, cut.second) },
                )
            }
        }
    }
}

@Composable
private fun ParamSummaryBar(summary: String, expanded: Boolean, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(Radii.md)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(ConcatColors.controlWell)
            .border(1.dp, ConcatColors.line, shape)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                contentDescription = "检测参数，$summary"
                stateDescription = if (expanded) "已展开" else "已收起"
            }
            .padding(horizontal = Spacing.md, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(summary, style = ConcatType.caption, color = ConcatColors.fgMuted, modifier = Modifier.weight(1f).clearAndSetSemantics {})
        Text(if (expanded) "收起" else "调整", style = ConcatType.caption, color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {})
        ConcatIcon(if (expanded) ConcatIcons.ChevronUp else ConcatIcons.ChevronDown, tint = ConcatColors.fgMuted, size = 16.dp)
    }
}

@Composable
private fun PickRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = ConcatColors.fgMuted, style = ConcatType.caption, modifier = Modifier.width(60.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun CutRow(
    index: Int,
    cut: Pair<Double, Double>,
    on: Boolean,
    fps: Double,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val length = cut.second - cut.first
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (on) ConcatColors.dangerSoft else ConcatColors.controlWell)
            .border(1.dp, if (on) ConcatColors.danger.copy(alpha = 0.35f) else ConcatColors.line, shape)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.weight(1f)
                .heightIn(min = 40.dp)
                .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle() })
                .semantics(mergeDescendants = true) {
                    contentDescription = "第 ${index + 1} 段停顿，${timecode(cut.first, fps)} 起，长 %.1f 秒".format(length)
                    stateDescription = if (on) "已勾选剪掉" else "保留"
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CheckMark(on)
            Text(
                "第 ${index + 1} 段 · ${timecode(cut.first, fps)} 起 · %.1f 秒".format(length),
                color = ConcatColors.fg,
                style = ConcatType.bodySmall,
                modifier = Modifier.weight(1f).clearAndSetSemantics {},
            )
        }
        TextButton(
            onClick = onPreview,
            modifier = Modifier.semantics { contentDescription = "试听第 ${index + 1} 段停顿" },
        ) {
            Text("试听", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

@Composable
private fun CheckMark(on: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier.width(20.dp).height(20.dp).clip(shape)
            .background(if (on) ConcatColors.accent else Color.Transparent)
            .border(1.5.dp, if (on) ConcatColors.accent else ConcatColors.lineStrong, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) {
            Text("✓", color = ConcatColors.onAccent, fontSize = 12.sp, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.TranscriptMode(
    talk: TalkCutViewModel,
    editor: EditorViewModel,
    ui: TalkCutUi,
    onlyClip: String?,
    fps: Double,
    transcribers: List<ModelInfo>,
    downloads: Map<String, ModelDownload>,
    onDownload: (ModelInfo) -> Unit,
    spans: List<Pair<Double, Double>>,
    saved: Double,
) {
    var showPauseParams by remember { mutableStateOf(false) }
    when (ui.step) {
        TalkStep.Setup -> {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onlyClip != null) {
                    SegmentedControl(
                        options = listOf(true, false),
                        selected = ui.whole,
                        label = { if (it) "整个主轨" else "当前片段" },
                        onSelect = talk::setWhole,
                    )
                }
                SectionLabel("语音模型")
                ModelPicker(transcribers, ui.model, downloads, { talk.setModel(it.id) }, onDownload)
                val pickedModel = transcribers.firstOrNull { it.id == ui.model }
                if (pickedModel != null && !pickedModel.hasWordTimestamps) {
                    Text(
                        "该模型无逐字时间，仅支持整句与停顿剪除；删单个水词建议选 FireRed v2 或 SenseVoice。",
                        style = ConcatType.caption,
                        color = ConcatColors.warn,
                    )
                }
                Text(
                    "把主轨说话转成文稿，只用于勾选水词、重复与停顿；不生成字幕轨。",
                    style = ConcatType.caption,
                    color = ConcatColors.fgMuted,
                )
                ui.error?.let {
                    Text(it, color = ConcatColors.warn, style = ConcatType.label)
                }
            }
        }
        TalkStep.Hearing -> {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                JobProgress(ui.stage, ui.fraction)
                SectionLabel("关闭面板后转写仍会在后台继续。")
            }
        }
        TalkStep.Ready -> {
            val pausesAfter = remember(ui.pauses) {
                ui.pauses.withIndex().associate { (index, pause) -> pause.after to index }
            }
            val fillerOn = ui.filler.isNotEmpty() && ui.filler.all { it in ui.marked }
            val repeatOn = ui.repeat.isNotEmpty() && ui.repeat.all { it in ui.marked }
            val pausesOn = ui.pauses.isNotEmpty() && ui.pauses.indices.all { it in ui.markedPauses }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (spans.isEmpty()) "点词、点停顿或点整句勾选要剪的地方"
                    else "已勾 ${spans.size} 段 · 将省 %.1f 秒".format(saved),
                    color = if (spans.isEmpty()) ConcatColors.fgMuted else ConcatColors.fgHot,
                    style = ConcatType.label,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showPauseParams = !showPauseParams }) {
                    Text(if (showPauseParams) "收起参数" else "停顿参数", style = ConcatType.caption)
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (ui.wordLevel) {
                    ToggleChip("水词 ${ui.filler.size}", fillerOn, talk::toggleFiller)
                    ToggleChip("重复 ${ui.repeat.size}", repeatOn, talk::toggleRepeat)
                }
                ToggleChip("停顿 ${ui.pauses.size}", pausesOn, talk::togglePauses)
                val canRestore = ui.marked.isEmpty() && ui.markedPauses.isEmpty() && (ui.prevMarked != null || ui.prevMarkedPauses != null)
                Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
                    if (canRestore) {
                        TextButton(onClick = talk::restoreMarks) { Text("恢复勾选", style = ConcatType.caption) }
                    } else {
                        TextButton(onClick = talk::clearMarks) { Text("全不选", style = ConcatType.caption) }
                    }
                }
            }
            if (!ui.wordLevel) {
                Text(
                    "当前模型无逐字时间，已锁定为整句与停顿剪除，避免切偏相邻字。",
                    color = ConcatColors.warn,
                    style = ConcatType.caption,
                )
            }
            if (showPauseParams) {
                PickRow("最短停顿") {
                    ChoiceChips(TalkCut.MIN_PAUSES, ui.minPause, { "%.1f 秒".format(it) }, talk::setMinPause)
                }
                PickRow("两边各留") {
                    ChoiceChips(TalkCut.KEEPS, ui.keep, { "$it 秒" }, talk::setKeep)
                }
            }
            if (ui.mutedSkipped > 0) SectionLabel("有 ${ui.mutedSkipped} 段静音画面已跳过，不参与转写。")
            if (ui.skippedClips > 0) SectionLabel("有 ${ui.skippedClips} 段带变速曲线的画面没有转写，已跳过。")
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(ui.lines, key = { index, _ -> index }) { lineIndex, line ->
                    val allMarked = (line.first..line.last).all { it in ui.marked }
                    val sentence = remember(ui.words, line) { TalkCut.lineText(ui.words, line.first, line.last) }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(ConcatColors.controlWell)
                            .border(1.dp, ConcatColors.line, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .toggleable(value = allMarked, role = Role.Checkbox) { talk.toggleLine(line) }
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "第 ${lineIndex + 1} 句：$sentence"
                                    stateDescription = if (allMarked) "已勾选剪掉" else "保留"
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "${lineIndex + 1}",
                                color = ConcatColors.fgMuted,
                                style = ConcatType.caption,
                                modifier = Modifier.width(20.dp).clearAndSetSemantics {},
                            )
                            Text(
                                timecode(line.start, fps),
                                color = ConcatColors.fgMuted,
                                style = ConcatType.timecode,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { talk.previewRange(editor, line.start, line.end) },
                                modifier = Modifier.semantics { contentDescription = "试听第 ${lineIndex + 1} 句" },
                            ) { Text("试听", style = ConcatType.caption, modifier = Modifier.clearAndSetSemantics {}) }
                            LineToggle(allMarked)
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                            for (wordIndex in line.first..line.last) {
                                if (ui.wordLevel) {
                                    WordPiece(
                                        ui.words[wordIndex],
                                        wordIndex in ui.marked,
                                    ) { talk.toggleWord(wordIndex) }
                                } else {
                                    Text(
                                        ui.words[wordIndex].text,
                                        color = if (wordIndex in ui.marked) ConcatColors.danger else ConcatColors.fg,
                                        style = ConcatType.body,
                                        textDecoration = if (wordIndex in ui.marked) TextDecoration.LineThrough else null,
                                        modifier = Modifier.padding(vertical = 6.dp).clearAndSetSemantics {},
                                    )
                                }
                                pausesAfter[wordIndex]?.let { pauseIndex ->
                                    PauseChip(
                                        ui.pauses[pauseIndex],
                                        pauseIndex in ui.markedPauses,
                                    ) { talk.togglePause(pauseIndex) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The visual pill of the sentence row; the whole row carries the focus and the toggle. */
@Composable
private fun LineToggle(all: Boolean) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.height(28.dp).clip(shape)
            .background(if (all) ConcatColors.dangerSoft else ConcatColors.controlFill)
            .border(1.dp, if (all) ConcatColors.danger.copy(alpha = 0.6f) else ConcatColors.line, shape)
            .clearAndSetSemantics {}
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (all) "已删整句" else "整句",
            color = if (all) ConcatColors.danger else ConcatColors.fg,
            style = ConcatType.caption,
        )
    }
}

@Composable
private fun WordPiece(word: TalkWord, marked: Boolean, onToggle: () -> Unit) {
    if (TalkCut.isPunctuation(word.text)) {
        Text(
            word.text,
            color = if (marked) ConcatColors.danger else ConcatColors.fgMuted,
            style = ConcatType.body,
            textDecoration = if (marked) TextDecoration.LineThrough else null,
            modifier = Modifier.padding(vertical = 8.dp).clearAndSetSemantics {},
        )
        return
    }
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier.padding(1.dp).clip(shape)
            .background(if (marked) ConcatColors.dangerSoft else Color.Transparent)
            .toggleable(value = marked, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) {
                contentDescription = word.text.trim()
                stateDescription = if (marked) "已勾选剪掉" else "保留"
            }
            .padding(horizontal = 6.dp, vertical = 10.dp),
    ) {
        Text(
            word.text,
            color = if (marked) ConcatColors.danger else ConcatColors.fg,
            style = ConcatType.body,
            textDecoration = if (marked) TextDecoration.LineThrough else null,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun PauseChip(pause: PauseMark, selected: Boolean, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.padding(horizontal = 2.dp, vertical = 4.dp).clip(shape)
            .background(if (selected) ConcatColors.dangerSoft else ConcatColors.controlFill)
            .border(1.dp, if (selected) ConcatColors.danger.copy(alpha = 0.6f) else ConcatColors.lineStrong, shape)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) {
                contentDescription = "停顿 %.1f 秒".format(pause.gap)
                stateDescription = if (selected) "已勾选剪掉" else "保留"
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "停顿 %.1f 秒".format(pause.gap),
            color = if (selected) ConcatColors.danger else ConcatColors.fgMuted,
            style = ConcatType.caption,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
