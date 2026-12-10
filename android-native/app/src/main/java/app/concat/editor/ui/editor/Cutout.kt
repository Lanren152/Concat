// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.errorMessage
import app.concat.editor.api.wasCancelled
import app.concat.editor.concat
import app.concat.editor.ui.components.ActionRow
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.PanelAction
import app.concat.editor.ui.components.ScopePicker
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.theme.ConcatColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

data class CutoutUi(
    val subject: String = "auto",
    val feather: Double = 0.01,
    /** The clip this panel is showing; a different one resets the choices. */
    val clipId: String? = null,
    val job: String? = null,
    /** The clip the running job is for, which may not be the one showing. */
    val jobClip: String? = null,
    val starting: Boolean = false,
    /** The cancel was sent; the engine's end has not come back yet. */
    val cancelling: Boolean = false,
    val stage: String = "",
    val fraction: Float = 0f,
    val finished: Boolean = false,
    val error: String? = null,
)

/** A clip's subject cutout: the setting, the analysis, and its progress. */
class CutoutViewModel(application: Application, private val path: String) : AndroidViewModel(application) {
    private val api = application.concat.api
    private val _ui = MutableStateFlow(CutoutUi())
    val ui: StateFlow<CutoutUi> = _ui

    init {
        viewModelScope.launch {
            api.rawEvents.collect { event ->
                val now = _ui.value
                val kind = event.optString("event")
                val mine = now.job != null && event.optString("job") == now.job
                // A job whose masks were already there can end before its
                // name reaches us; its end still belongs to this panel.
                val earlyEnd = now.job == null && now.starting &&
                    (kind == "cutout.done" || kind == "cutout.failed")
                if (!mine && !earlyEnd) return@collect
                when (kind) {
                    "cutout.progress" -> if (mine && (now.jobClip == null || now.jobClip == now.clipId)) _ui.update {
                        val file = event.optString("mediaId").substringAfterLast('/')
                        it.copy(
                            stage = buildString {
                                append(if (event.optBoolean("fetching")) "下载模型" else "分析中")
                                if (file.isNotEmpty()) append(" · ").append(file)
                            },
                            fraction = event.optDouble("fraction", 0.0).toFloat(),
                        )
                    }
                    "cutout.done" -> _ui.update {
                        it.copy(
                            job = null, jobClip = null, starting = false, cancelling = false,
                            stage = "完成", fraction = 1f, finished = true,
                        )
                    }
                    "cutout.failed" -> _ui.update {
                        it.copy(
                            job = null,
                            jobClip = null,
                            starting = false,
                            cancelling = false,
                            stage = "",
                            fraction = 0f,
                            error = if (event.wasCancelled()) null else event.errorMessage().cutoutError(),
                        )
                    }
                }
            }
        }
    }

    /** What the clip brings with it; another clip's choices go. */
    fun adopt(clip: Clip?) {
        val id = clip?.id ?: return
        if (id == _ui.value.clipId) return
        val cutout = clip.cutout
        _ui.update {
            it.copy(
                clipId = id,
                subject = cutout?.optString("subject")?.ifBlank { "auto" } ?: "auto",
                feather = cutout?.optDouble("feather", 0.01) ?: 0.01,
                stage = "",
                fraction = 0f,
                finished = false,
                error = null,
                cancelling = false,
            )
        }
    }

    fun chooseSubject(value: String) = _ui.update { it.copy(subject = value, finished = false) }
    fun chooseFeather(value: Double) = _ui.update { it.copy(feather = value, finished = false) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    fun apply(editor: EditorViewModel, clip: Clip, force: Boolean = false) {
        val now = _ui.value
        // What the clip already carries stays: a custom mask's strokes and
        // the mode they imply are not the panel's to throw away.
        val previous = clip.cutout
        val cutout = JSONObject()
            .put("mode", previous?.optString("mode")?.ifBlank { "auto" } ?: "auto")
            .put("subject", now.subject)
            .put("feather", now.feather)
            .put("strokes", previous?.optJSONArray("strokes") ?: JSONArray())
        _ui.update {
            it.copy(
                stage = "准备模型",
                fraction = 0f,
                starting = true,
                cancelling = false,
                finished = false,
                error = null,
                clipId = clip.id,
                jobClip = clip.id,
            )
        }
        editor.setCutout(clip.id, cutout, force) { result ->
            result.fold(
                onSuccess = { job ->
                    _ui.update { it.copy(job = job, starting = false) }
                },
                onFailure = { error ->
                    _ui.update {
                        it.copy(
                            job = null, jobClip = null, starting = false, cancelling = false,
                            stage = "", error = (error.message ?: "抠像没有启动。").cutoutError(),
                        )
                    }
                },
            )
        }
    }

    fun remove(editor: EditorViewModel, clipId: String) {
        // A job for the clip being stripped has nothing left to find; stop
        // it so it neither burns the chip nor holds the one-job gate.
        val running = _ui.value
        if (running.job != null && running.jobClip == clipId) {
            viewModelScope.launch { runCatching { api.cutoutCancel(running.job) } }
        }
        editor.setCutout(clipId, null) { editor.refreshPreview() }
        _ui.update {
            it.copy(
                job = null, jobClip = null, starting = false, cancelling = false,
                stage = "", fraction = 0f, finished = false,
            )
        }
    }

    fun cancel() {
        val job = _ui.value.job ?: return
        _ui.update { it.copy(cancelling = true, stage = "正在取消…") }
        viewModelScope.launch {
            try {
                api.cutoutCancel(job)
            } catch (error: Exception) {
                _ui.update {
                    it.copy(job = null, jobClip = null, cancelling = false, stage = "", error = error.message)
                }
            }
        }
    }

    /** Shows the smart brush job the edit lock has just started. */
    fun adoptJob(clip: Clip, job: String) = _ui.update {
        it.copy(
            clipId = clip.id,
            job = job,
            jobClip = clip.id,
            starting = false,
            cancelling = false,
            stage = "智能笔刷",
            fraction = 0f,
            finished = false,
            error = null,
        )
    }
}

/** The engine's failure as one line; the details stay in the log. */
private fun String.cutoutError(): String = when {
    contains("could not download") || contains("network") -> "模型没有下载成功，检查网络后再试。"
    contains("out of memory") || contains("memory allocation") -> "内存不足，关掉别的应用后再试。"
    contains("already running") -> "已经有一个抠像任务在跑，等它结束，或先取消那个任务。"
    contains("no cutout") || contains("nothing to analyse") -> "这个片段没有可分析的画面。"
    else -> this
}

@Composable
fun CutoutSheet(
    cutout: CutoutViewModel,
    editor: EditorViewModel,
    clip: Clip,
    onDismiss: () -> Unit,
    onBrush: () -> Unit,
) {
    val ui by cutout.ui.collectAsStateWithLifecycle()
    val running = ui.job != null || ui.starting
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    // Cuts waiting behind the running one: a scope run's rest.
    var queue by remember(clip.id) { mutableStateOf(listOf<Clip>()) }
    // One analysis at a time: a job started here may belong to a clip the
    // person has since clicked away from.
    val elsewhere = running && ui.jobClip != null && ui.jobClip != clip.id
    val context = LocalContext.current
    val highPrecision = remember {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        // The engine's own line, in /proc/meminfo's kilobytes (cutout.rs).
        info.totalMem >= 7_000_000L * 1024
    }
    LaunchedEffect(clip.id) { cutout.adopt(clip) }
    val view by editor.ui.collectAsStateWithLifecycle()
    val targets = remember(scope, clip.id, view.view) {
        val pictures = view.view?.clips?.filter { it.kind == ClipKind.Video || it.kind == ClipKind.Image }.orEmpty()
        when (scope) {
            ApplyScope.Clip -> listOf(clip)
            ApplyScope.Track -> pictures.filter { it.trackId == clip.trackId }
            ApplyScope.Film -> pictures
        }
    }
    LaunchedEffect(ui.finished) {
        if (ui.finished) {
            editor.refreshPreview()
            // A scope run is one analysis after another: the gate allows
            // one job, so the queue waits for the last one to finish.
            val next = queue.firstOrNull()
            if (next != null) {
                queue = queue.drop(1)
                cutout.apply(editor, next, force = next.cutout != null)
            }
        }
    }
    LaunchedEffect(ui.error) {
        if (ui.error != null) queue = emptyList()
    }
    ToolPanel(
        "智能抠像",
        onClose = onDismiss,
        padding = PaddingValues(0.dp),
        scope = if (scope == ApplyScope.Clip) null else "作用于：${scope.spoken}的抠像，逐个分析",
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ui.error?.let {
                Text(it, color = ConcatColors.warn, fontSize = 12.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            ScopePicker(scope) { queue = emptyList(); scope = it }
            SectionLabel("主体")
            ChoiceChips(listOf("auto", "person", "object"), ui.subject, {
                when (it) {
                    "person" -> "人像"
                    "object" -> if (clip.kind == ClipKind.Image && highPrecision) "物体·高精度" else "物体"
                    else -> "自动"
                }
            }, cutout::chooseSubject)
            if (clip.cutout != null && (clip.cutout.optString("subject").ifBlank { "auto" }) != ui.subject) {
                SectionLabel("主体改了，按「重新分析」才会按新主体重算。")
            }
            ValueSlider(
                "边缘羽化",
                ui.feather.toFloat(),
                0f..0.1f,
                { "${(it * 100).roundToInt()}%" },
                onChange = { cutout.chooseFeather(it.toDouble()) },
                onDone = {
                    // Softness is drawn, not heard: the masks stay as they are.
                    editor.setCutoutFeather(targets.map { it.id }, cutout.ui.value.feather)
                },
            )
            if (running) {
                if (elsewhere) SectionLabel("另一个片段的抠像还在分析。")
                JobProgress(ui.stage, ui.fraction)
                SectionLabel("关闭面板后仍会继续。")
                ActionRow(
                    listOf(
                        PanelAction(
                            label = when {
                                ui.cancelling -> "正在取消…"
                                elsewhere -> "取消那个任务"
                                else -> "取消"
                            },
                            enabled = !ui.cancelling,
                            onClick = { queue = emptyList(); cutout.cancel() },
                        ),
                    ),
                )
            } else {
                ActionRow(
                    buildList {
                        if (clip.cutout != null) add(PanelAction(brushLabel(clip.cutout), onClick = onBrush))
                        val start = if (clip.cutout == null) "开始抠像" else "重新分析"
                        add(
                            PanelAction(
                                label = start,
                                primary = true,
                                speak = if (targets.size > 1) "对${scope.spoken}里 ${targets.size} 段开始抠像" else start,
                                enabled = targets.isNotEmpty(),
                                onClick = {
                                    val first = targets.firstOrNull() ?: return@PanelAction
                                    queue = targets.drop(1)
                                    cutout.apply(editor, first, force = first.cutout != null)
                                },
                            ),
                        )
                        if (clip.cutout != null) {
                            add(PanelAction("移除抠像", onClick = { cutout.remove(editor, clip.id) }))
                        }
                    },
                )
                if (scope != ApplyScope.Clip && targets.size > 1) {
                    SectionLabel("会逐个分析 ${targets.size} 个片段，排在后台，费时也费电。")
                }
            }
            SectionLabel(
                when {
                    clip.kind != ClipKind.Image -> "视频用跟帧模型；人像走 RVM，物体走 IS-Net。"
                    highPrecision -> "照片用 RMBG-2.0，模型按需下载（约 365MB），单张分析要几分钟（视芯片）。"
                    else -> "这台设备内存偏小，照片改用快速模型（IS-Net）。"
                }
            )
        }
    }
}

/** The brush entry: how many corrections the clip already carries. */
private fun brushLabel(cutout: JSONObject): String {
    val count = cutout.optJSONArray("strokes")?.length() ?: 0
    return if (count > 0) "画笔修正（已有 $count 笔）" else "画笔修正"
}
