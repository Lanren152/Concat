// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import app.concat.editor.ui.Palette
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.ToggleChip
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.theme.ConcatColors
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
)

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

    fun setMode(mode: Int) = _ui.update { it.copy(mode = mode) }

    // -- sound pauses --

    fun setSoundWhole(whole: Boolean) = _ui.update { it.copy(soundWhole = whole, soundCuts = null, soundPicked = emptySet()) }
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
            _ui.update { it.copy(soundBusy = false, soundCuts = cuts, soundPicked = cuts.indices.toSet()) }
            if (cuts.isEmpty()) editor.say("没有找到够长的停顿。")
        }
    }

    // -- transcript --

    fun setWhole(whole: Boolean) = _ui.update { it.copy(whole = whole) }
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
        val clips = view.clips
            .filter { it.trackId == mainId && it.kind == ClipKind.Video && !it.muted && it.duration > 0 }
            .filter { now.whole || onlyClip == null || it.id == onlyClip }
            .sortedBy { it.start }
        if (clips.isEmpty()) {
            _ui.update { it.copy(error = "主轨上没有可以转写的画面片段。") }
            return
        }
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
                val filler = TalkCut.fillers(words)
                val repeat = TalkCut.repeats(words)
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
                        markedPauses = pauses.indices.toSet(),
                        skippedClips = skipped,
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

    fun clearMarks() = _ui.update { it.copy(marked = emptySet(), markedPauses = emptySet()) }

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
        )
    }
}

@Composable
fun TalkCutSheet(talk: TalkCutViewModel, editor: EditorViewModel, onDismiss: () -> Unit, onExpand: () -> Unit = {}) {
    val ui by talk.ui.collectAsStateWithLifecycle()
    val editorUi by editor.ui.collectAsStateWithLifecycle()
    val store = editor.models
    val models by store.state.collectAsStateWithLifecycle()
    // Results landing (a transcript or the detected pauses) take the tall panel on their own:
    // picking words and pauses is what this sheet is for.
    val hasResults = (ui.mode == 0 && !ui.soundCuts.isNullOrEmpty()) || (ui.mode == 1 && ui.step == TalkStep.Ready)
    LaunchedEffect(hasResults) { if (hasResults) onExpand() }
    val view = editorUi.view?.withoutSoundLayers()
    val fps = view?.fps ?: 30.0
    val mainId = view?.let { v -> v.tracks.getOrNull(mainTrackIndex(v))?.id }
    val picked = view?.clip(editorUi.selected)
    val onlyClip = picked?.takeIf { it.kind == ClipKind.Video && it.trackId == mainId && it.duration > 0 }?.id
    // Opening the panel refreshes the model list once; a downloaded model is picked as soon as there is one.
    LaunchedEffect(Unit) { store.refresh() }
    LaunchedEffect(Unit, models.info.transcribers) {
        val wanted = ui.model?.takeIf { id -> models.info.transcribers.any { it.id == id && it.downloaded } }
        if (wanted == null) models.info.transcribers.firstOrNull { it.downloaded }?.let { talk.setModel(it.id) }
    }
    CompositionLocalProvider(LocalPanelScope provides "剪掉停顿、水词和重复词；不生成字幕轨，一步撤销") {
        ToolPanel("剪口播", onClose = onDismiss, scroll = false, padding = PaddingValues(0.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChoiceChips(
                    listOf(0, 1),
                    ui.mode,
                    { if (it == 0) "按声音剪停顿" else "转写后剪口播" },
                    talk::setMode,
                )
                when (ui.mode) {
                    0 -> SoundPauses(talk, ui, editor, onlyClip, fps, onDismiss)
                    else -> TranscriptMode(talk, ui, editor, onlyClip, fps, models.info.transcribers, models.downloads, store::download, onDismiss)
                }
                Spacer(Modifier.navigationBarsPadding().padding(bottom = 8.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.SoundPauses(
    talk: TalkCutViewModel,
    ui: TalkCutUi,
    editor: EditorViewModel,
    onlyClip: String?,
    fps: Double,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel("按主轨画面自己的声音找停顿，不看字幕、不用识别。")
        if (onlyClip != null) {
            PickRow("范围") {
                ChoiceChips(listOf(true, false), ui.soundWhole, { if (it) "整个主轨" else "当前片段" }, talk::setSoundWhole)
            }
        }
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
        OutlinedButton(
            onClick = { talk.detect(editor, onlyClip) },
            enabled = !ui.soundBusy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (ui.soundBusy) "正在听声音…" else if (ui.soundCuts == null) "检测停顿" else "重新检测") }
        val cuts = ui.soundCuts
        if (cuts != null) {
            if (cuts.isEmpty()) {
                SectionLabel("没有找到够长的停顿。可以调灵敏度或最短停顿再试。")
            } else {
                val pickedCuts = cuts.filterIndexed { index, _ -> index in ui.soundPicked }
                val saved = pickedCuts.sumOf { it.second - it.first }
                SectionLabel(
                    "找到 ${cuts.size} 段停顿，共 %.1f 秒；已勾选 ${pickedCuts.size} 段，将剪掉 %.1f 秒。".format(
                        cuts.sumOf { it.second - it.first },
                        saved,
                    ),
                )
                for ((index, cut) in cuts.withIndex()) {
                    CutRow(index, cut, index in ui.soundPicked, fps) { talk.toggleSoundCut(index) }
                }
            }
        }
    }
    val cuts = ui.soundCuts
    if (cuts != null && cuts.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { talk.pickAllSound(true) }) { Text("全选", fontSize = 13.sp) }
            TextButton(onClick = { talk.pickAllSound(false) }) { Text("全不选", fontSize = 13.sp) }
        }
        val pickedCuts = cuts.filterIndexed { index, _ -> index in ui.soundPicked }
        Button(
            onClick = {
                val saved = pickedCuts.sumOf { it.second - it.first }
                editor.cutRanges("剪掉停顿", pickedCuts, "剪掉 ${pickedCuts.size} 段停顿，片子短了 %.1f 秒。".format(saved))
                talk.clearAfterCut()
                onDismiss()
            },
            enabled = pickedCuts.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("剪掉勾选的 ${pickedCuts.size} 段") }
    }
}

@Composable
private fun PickRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.muted, fontSize = 12.sp, modifier = Modifier.width(60.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun CutRow(index: Int, cut: Pair<Double, Double>, on: Boolean, fps: Double, onToggle: () -> Unit) {
    val length = cut.second - cut.first
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (on) ConcatColors.danger.copy(alpha = 0.16f) else ConcatColors.raised)
            .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) {
                contentDescription = "第 ${index + 1} 段停顿，${timecode(cut.first, fps)} 起，长 %.1f 秒".format(length)
                stateDescription = if (on) "已勾选剪掉" else "保留"
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CheckMark(on)
        Text(
            "第 ${index + 1} 段 · ${timecode(cut.first, fps)} 起 · %.1f 秒".format(length),
            color = ConcatColors.fg,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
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
    ui: TalkCutUi,
    editor: EditorViewModel,
    onlyClip: String?,
    fps: Double,
    transcribers: List<ModelInfo>,
    downloads: Map<String, ModelDownload>,
    onDownload: (ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    when (ui.step) {
        TalkStep.Setup -> {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SectionLabel("把主轨的说话转成文字，只用来勾选要剪的词、重复和停顿；不会生成字幕轨。")
                if (onlyClip != null) {
                    PickRow("范围") {
                        ChoiceChips(listOf(true, false), ui.whole, { if (it) "整个主轨" else "当前片段" }, talk::setWhole)
                    }
                }
                SectionLabel("语音模型")
                ModelPicker(transcribers, ui.model, downloads, { talk.setModel(it.id) }, onDownload)
                ui.error?.let {
                    Text(it, color = ConcatColors.warn, fontSize = 12.sp)
                }
                Button(
                    onClick = { talk.transcribe(editor) },
                    enabled = ui.model != null && transcribers.any { it.id == ui.model && it.downloaded },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("开始转写") }
            }
        }
        TalkStep.Hearing -> {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                JobProgress(ui.stage, ui.fraction)
                SectionLabel("关闭面板后会继续。")
                OutlinedButton(onClick = talk::cancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            }
        }
        TalkStep.Ready -> {
            val spans = remember(ui.words, ui.marked, ui.pauses, ui.markedPauses) {
                TalkCut.spans(ui.words, ui.marked, ui.pauses, ui.markedPauses)
            }
            val saved = spans.sumOf { it.second - it.first }
            val pausesAfter = remember(ui.pauses) {
                ui.pauses.withIndex().associate { (index, pause) -> pause.after to index }
            }
            val fillerOn = ui.filler.isNotEmpty() && ui.filler.all { it in ui.marked }
            val repeatOn = ui.repeat.isNotEmpty() && ui.repeat.all { it in ui.marked }
            val pausesOn = ui.pauses.isNotEmpty() && ui.pauses.indices.all { it in ui.markedPauses }
            Text(
                if (spans.isEmpty()) "还没有勾选要剪的地方：点词、点停顿、或点整句切换。"
                else "已勾选 ${spans.size} 段，将剪掉 %.1f 秒。".format(saved),
                color = if (spans.isEmpty()) Palette.muted else ConcatColors.fg,
                fontSize = 13.sp,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ToggleChip("水词 ${ui.filler.size}", fillerOn, talk::toggleFiller)
                ToggleChip("重复 ${ui.repeat.size}", repeatOn, talk::toggleRepeat)
                ToggleChip("停顿 ${ui.pauses.size}", pausesOn, talk::togglePauses)
                Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    TextButton(onClick = talk::clearMarks) { Text("全不选", fontSize = 13.sp) }
                }
            }
            PickRow("最短停顿") {
                ChoiceChips(TalkCut.MIN_PAUSES, ui.minPause, { "%.1f 秒".format(it) }, talk::setMinPause)
            }
            PickRow("两边各留") {
                ChoiceChips(TalkCut.KEEPS, ui.keep, { "$it 秒" }, talk::setKeep)
            }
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
                            .background(ConcatColors.raised.copy(alpha = 0.55f))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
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
                                color = Palette.muted,
                                fontSize = 11.sp,
                                modifier = Modifier.width(20.dp).clearAndSetSemantics {},
                            )
                            Text(
                                timecode(line.start, fps),
                                color = Palette.muted,
                                fontSize = 11.sp,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Spacer(Modifier.weight(1f))
                            LineToggle(allMarked)
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                            for (wordIndex in line.first..line.last) {
                                WordPiece(
                                    ui.words[wordIndex],
                                    wordIndex in ui.marked,
                                ) { talk.toggleWord(wordIndex) }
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        spans.firstOrNull()?.let { first ->
                            editor.scrubTo(first.first)
                            if (!editor.ui.value.playing) editor.togglePlay()
                        }
                    },
                    enabled = spans.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("试听第一处") }
                Button(
                    onClick = {
                        editor.cutRanges("剪口播", spans, "剪掉 ${spans.size} 段，片子短了 %.1f 秒。".format(saved))
                        talk.clearAfterCut()
                        onDismiss()
                    },
                    enabled = spans.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("剪掉 ${spans.size} 段") }
            }
        }
    }
}

/** The visual pill of the sentence row; the whole row carries the focus and the toggle. */
@Composable
private fun LineToggle(all: Boolean) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.height(30.dp).clip(shape)
            .background(if (all) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (all) ConcatColors.accent else Color.Transparent, shape)
            .clearAndSetSemantics {}
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "整句",
            color = if (all) ConcatColors.accent else ConcatColors.fg,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun WordPiece(word: TalkWord, marked: Boolean, onToggle: () -> Unit) {
    if (TalkCut.isPunctuation(word.text)) {
        Text(
            word.text,
            color = if (marked) ConcatColors.danger else Palette.muted,
            fontSize = 14.sp,
            textDecoration = if (marked) TextDecoration.LineThrough else null,
            modifier = Modifier.padding(vertical = 8.dp).clearAndSetSemantics {},
        )
        return
    }
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier.padding(1.dp).clip(shape)
            .background(if (marked) ConcatColors.danger.copy(alpha = 0.18f) else Color.Transparent)
            .toggleable(value = marked, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) {
                contentDescription = word.text.trim()
                stateDescription = if (marked) "已勾选剪掉" else "保留"
            }
            .padding(horizontal = 3.dp, vertical = 8.dp),
    ) {
        Text(
            word.text,
            color = if (marked) ConcatColors.danger else ConcatColors.fg,
            fontSize = 14.sp,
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
            .background(if (selected) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (selected) ConcatColors.accent else ConcatColors.lineStrong, shape)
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
            color = if (selected) ConcatColors.accent else Palette.muted,
            fontSize = 11.sp,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
