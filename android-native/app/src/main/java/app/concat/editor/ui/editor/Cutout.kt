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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ActionRow
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.PanelAction
import app.concat.editor.ui.components.ScopePicker
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.SettingSwitchRow
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Spacing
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
    /** Batch progress held in the ViewModel so closing the panel never drops the queue (U2). */
    val queueTotal: Int = 0,
    val queueDone: Int = 0,
)

/** A clip's subject cutout: the setting, the analysis, its batch queue, and its progress. */
class CutoutViewModel(application: Application, private val path: String) : AndroidViewModel(application) {
    private val api = application.concat.api
    private val _ui = MutableStateFlow(CutoutUi())
    val ui: StateFlow<CutoutUi> = _ui
    private var queue: List<Clip> = emptyList()
    private var editorRef: EditorViewModel? = null

    init {
        viewModelScope.launch {
            api.rawEvents.collect { event ->
                val now = _ui.value
                val kind = event.optString("event")
                val mine = now.job != null && event.optString("job") == now.job
                val earlyEnd = now.job == null && now.starting &&
                    (kind == "cutout.done" || kind == "cutout.failed")
                if (!mine && !earlyEnd) return@collect
                when (kind) {
                    "cutout.progress" -> if (mine) _ui.update {
                        val file = event.optString("mediaId").substringAfterLast('/')
                        val batch = if (it.queueTotal > 1) "（${it.queueDone + 1}/${it.queueTotal}）" else ""
                        it.copy(
                            stage = buildString {
                                append(if (event.optBoolean("fetching")) "下载模型" else "抠像分析中")
                                append(batch)
                                if (file.isNotEmpty()) append(" · ").append(file)
                            },
                            fraction = event.optDouble("fraction", 0.0).toFloat(),
                        )
                    }
                    "cutout.done" -> {
                        val ed = editorRef
                        ed?.refreshPreview()
                        // P1-9: Re-resolve queued clips against latest view and skip any deleted mid-batch.
                        var next: Clip? = null
                        var skipped = 0
                        while (queue.isNotEmpty() && ed != null) {
                            val candidate = queue.first()
                            queue = queue.drop(1)
                            val live = ed.ui.value.view?.clip(candidate.id)
                            if (live != null) {
                                next = live
                                break
                            }
                            skipped += 1
                        }
                        if (next != null && ed != null) {
                            val doneCount = _ui.value.queueDone + 1 + skipped
                            _ui.update { it.copy(queueDone = doneCount) }
                            apply(ed, next, force = next.cutout != null, keepQueue = true)
                        } else {
                            val total = _ui.value.queueTotal
                            queue = emptyList()
                            _ui.update {
                                it.copy(
                                    job = null, jobClip = null, starting = false, cancelling = false,
                                    stage = "完成", fraction = 1f, finished = true,
                                    queueTotal = 0, queueDone = 0,
                                )
                            }
                            ed?.say(if (total > 1) "全部 $total 段智能抠像已完成。" else "智能抠像已完成。")
                        }
                    }
                    "cutout.failed" -> {
                        val cancelled = event.wasCancelled()
                        val msg = if (cancelled) null else event.errorMessage().cutoutError()
                        queue = emptyList()
                        _ui.update {
                            it.copy(
                                job = null,
                                jobClip = null,
                                starting = false,
                                cancelling = false,
                                stage = "",
                                fraction = 0f,
                                error = msg,
                                queueTotal = 0,
                                queueDone = 0,
                            )
                        }
                        if (msg != null) editorRef?.say("智能抠像失败：$msg")
                        else if (cancelled) editorRef?.say("已取消智能抠像。")
                    }
                }
            }
        }
    }

    /** What the clip brings with it; keep running job progress intact across clip switches (U2). */
    fun adopt(clip: Clip?) {
        val id = clip?.id ?: return
        if (id == _ui.value.clipId) return
        val cutout = clip.cutout
        _ui.update {
            val running = it.job != null || it.starting
            it.copy(
                clipId = id,
                subject = cutout?.optString("subject")?.ifBlank { "auto" } ?: "auto",
                feather = cutout?.optDouble("feather", 0.01) ?: 0.01,
                stage = if (running) it.stage else "",
                fraction = if (running) it.fraction else 0f,
                finished = false,
                error = null,
            )
        }
    }

    fun chooseSubject(value: String) = _ui.update { it.copy(subject = value, finished = false) }
    fun chooseFeather(value: Double) = _ui.update { it.copy(feather = value, finished = false) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    fun applyAll(editor: EditorViewModel, targets: List<Clip>) {
        val first = targets.firstOrNull() ?: return
        editorRef = editor
        queue = targets.drop(1)
        _ui.update { it.copy(queueTotal = targets.size, queueDone = 0) }
        apply(editor, first, force = first.cutout != null, keepQueue = true)
    }

    fun apply(editor: EditorViewModel, clip: Clip, force: Boolean = false, keepQueue: Boolean = false) {
        editorRef = editor
        if (!keepQueue) {
            queue = emptyList()
            _ui.update { it.copy(queueTotal = 1, queueDone = 0) }
        }
        val now = _ui.value
        val previous = clip.cutout
        val cutout = JSONObject()
            .put("mode", previous?.optString("mode")?.ifBlank { "auto" } ?: "auto")
            .put("subject", now.subject)
            .put("feather", now.feather)
            .put("strokes", previous?.optJSONArray("strokes") ?: JSONArray())
        val batch = if (now.queueTotal > 1) "（${now.queueDone + 1}/${now.queueTotal}）" else ""
        _ui.update {
            it.copy(
                stage = "准备模型$batch",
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
                    queue = emptyList()
                    val msg = (error.message ?: "抠像没有启动。").cutoutError()
                    _ui.update {
                        it.copy(
                            job = null, jobClip = null, starting = false, cancelling = false,
                            stage = "", error = msg, queueTotal = 0, queueDone = 0,
                        )
                    }
                    editor.say("智能抠像失败：$msg")
                },
            )
        }
    }

    fun remove(editor: EditorViewModel, clipIds: List<String>) {
        if (clipIds.isEmpty()) return
        val idSet = clipIds.toSet()
        val running = _ui.value
        if (running.job != null && running.jobClip in idSet) {
            queue = emptyList()
            viewModelScope.launch { runCatching { api.cutoutCancel(running.job) } }
        }
        editor.clearCutouts(clipIds) { editor.refreshPreview() }
        _ui.update {
            it.copy(
                job = null, jobClip = null, starting = false, cancelling = false,
                stage = "", fraction = 0f, finished = false, queueTotal = 0, queueDone = 0,
            )
        }
    }

    fun cancel() {
        queue = emptyList()
        val job = _ui.value.job ?: run {
            _ui.update { it.copy(starting = false, cancelling = false, stage = "", queueTotal = 0, queueDone = 0) }
            return
        }
        _ui.update { it.copy(cancelling = true, stage = "正在取消…") }
        viewModelScope.launch {
            try {
                api.cutoutCancel(job)
            } catch (error: Exception) {
                _ui.update {
                    it.copy(job = null, jobClip = null, cancelling = false, stage = "", error = error.message, queueTotal = 0, queueDone = 0)
                }
            }
        }
    }

    /** Shows the smart brush job the edit lock has just started. */
    fun adoptJob(editor: EditorViewModel, clip: Clip, job: String) {
        editorRef = editor
        queue = emptyList()
        _ui.update {
            it.copy(
                clipId = clip.id,
                job = job,
                jobClip = clip.id,
                starting = false,
                cancelling = false,
                stage = "智能笔刷跟帧",
                fraction = 0f,
                finished = false,
                error = null,
                queueTotal = 1,
                queueDone = 0,
            )
        }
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
    val chromaLink = clip.videoEffects.firstOrNull { it.id == "concat.chroma-key" }
    val blackLink = clip.videoEffects.firstOrNull { it.id == "concat.remove-black" }
    var tab by remember(clip.id) {
        mutableStateOf(
            when {
                chromaLink != null -> "chroma"
                blackLink != null -> "black"
                else -> "ai"
            },
        )
    }
    val elsewhere = running && ui.jobClip != null && ui.jobClip != clip.id
    val context = LocalContext.current
    val highPrecision = remember {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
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

    // Local slider state for GPU chroma key (commits on release).
    val chromaKey = chromaLink?.raw?.toString().orEmpty()
    var chromaStrength by remember(clip.id, chromaKey) { mutableFloatStateOf((chromaLink?.params?.get("strength") ?: 100.0).toFloat()) }
    var chromaShadows by remember(clip.id, chromaKey) { mutableFloatStateOf((chromaLink?.params?.get("shadows") ?: 50.0).toFloat()) }
    var chromaSpill by remember(clip.id, chromaKey) { mutableFloatStateOf((chromaLink?.params?.get("spill") ?: 100.0).toFloat()) }
    var chromaFeather by remember(clip.id, chromaKey) { mutableFloatStateOf((chromaLink?.params?.get("feather") ?: 0.0).toFloat()) }
    var chromaView by remember(clip.id, chromaKey) { mutableIntStateOf((chromaLink?.params?.get("view") ?: 0.0).roundToInt().coerceIn(0, 2)) }

    // Local slider state for GPU remove black (commits on release).
    val blackKey = blackLink?.raw?.toString().orEmpty()
    var blackLevel by remember(clip.id, blackKey) { mutableFloatStateOf((blackLink?.params?.get("threshold") ?: 4.0).toFloat()) }
    var blackStrength by remember(clip.id, blackKey) { mutableFloatStateOf((blackLink?.params?.get("strength") ?: 100.0).toFloat()) }

    fun commitChroma() {
        editor.upsertEffectPackage(
            scope = scope,
            packageId = "concat.chroma-key",
            label = "绿幕抠像",
            params = mapOf(
                "strength" to chromaStrength.toDouble(),
                "shadows" to chromaShadows.toDouble(),
                "spill" to chromaSpill.toDouble(),
                "feather" to chromaFeather.toDouble(),
                "view" to chromaView.toDouble(),
            ),
        )
    }

    fun commitBlack() {
        editor.upsertEffectPackage(
            scope = scope,
            packageId = "concat.remove-black",
            label = "去黑底",
            params = mapOf(
                "threshold" to blackLevel.toDouble(),
                "strength" to blackStrength.toDouble(),
            ),
        )
    }

    ToolPanel(
        "抠像",
        onClose = onDismiss,
        padding = PaddingValues(0.dp),
        scope = when {
            tab == "ai" && scope != ApplyScope.Clip -> "作用于：${scope.spoken}的抠像，后台逐个分析"
            tab != "ai" && scope != ApplyScope.Clip -> "作用于：${scope.spoken}的实时 GPU 抠像"
            else -> null
        },
        footer = {
            when (tab) {
                "ai" -> if (running) {
                    ActionRow(
                        listOf(
                            PanelAction(
                                label = when {
                                    ui.cancelling -> "正在取消…"
                                    elsewhere -> "取消后台抠像任务"
                                    else -> "取消抠像"
                                },
                                enabled = !ui.cancelling,
                                onClick = cutout::cancel,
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
                                    onClick = { cutout.applyAll(editor, targets) },
                                ),
                            )
                            if (targets.any { it.cutout != null }) {
                                add(PanelAction("移除抠像", onClick = { cutout.remove(editor, targets.map { it.id }) }))
                            }
                        },
                    )
                }
                "chroma" -> if (chromaLink != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        GhostButton(
                            "恢复默认",
                            onClick = {
                                chromaStrength = 100f
                                chromaShadows = 50f
                                chromaSpill = 100f
                                chromaFeather = 0f
                                chromaView = 0
                                commitChroma()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        GhostButton(
                            "移除绿幕",
                            onClick = { editor.upsertEffectPackage(scope, "concat.chroma-key", "绿幕抠像", remove = true) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    AccentButton(
                        "一键开启绿幕抠像",
                        onClick = ::commitChroma,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> if (blackLink != null) {
                    GhostButton(
                        "移除去黑底",
                        onClick = { editor.upsertEffectPackage(scope, "concat.remove-black", "去黑底", remove = true) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    AccentButton(
                        "一键去黑底",
                        onClick = ::commitBlack,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SegmentedControl(
                options = listOf("ai", "chroma", "black"),
                selected = tab,
                label = {
                    when (it) {
                        "chroma" -> if (chromaLink != null) "绿幕 ✓" else "绿幕抠像"
                        "black" -> if (blackLink != null) "去黑底 ✓" else "去黑底"
                        else -> if (clip.cutout != null) "AI 抠像 ✓" else "AI 抠像"
                    }
                },
                speak = {
                    when (it) {
                        "chroma" -> "绿幕抠像"
                        "black" -> "去黑底"
                        else -> "AI 智能抠像"
                    }
                },
                onSelect = { tab = it },
            )
            ScopePicker(scope) { scope = it }
            when (tab) {
                "ai" -> {
                    ui.error?.let {
                        Text(it, color = ConcatColors.warn, style = ConcatType.label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    SectionLabel("主体")
                    SegmentedControl(
                        options = listOf("auto", "person", "object"),
                        selected = ui.subject,
                        label = {
                            when (it) {
                                "person" -> "人像"
                                "object" -> if (clip.kind == ClipKind.Image && highPrecision) "物体·高精度" else "物体"
                                else -> "自动"
                            }
                        },
                        onSelect = cutout::chooseSubject,
                    )
                    if (clip.cutout != null && (clip.cutout.optString("subject").ifBlank { "auto" }) != ui.subject) {
                        SectionLabel("主体改了，点「重新分析」才会按新主体重算。")
                    }
                    ValueSlider(
                        "边缘羽化",
                        ui.feather.toFloat(),
                        0f..0.1f,
                        { "${(it * 100).roundToInt()}%" },
                        onChange = { cutout.chooseFeather(it.toDouble()) },
                        onDone = {
                            editor.setCutoutFeather(targets.map { it.id }, cutout.ui.value.feather)
                        },
                    )
                    if (running) {
                        if (elsewhere) SectionLabel("另一个片段的抠像正在后台分析。")
                        JobProgress(ui.stage, ui.fraction)
                        SectionLabel("关闭面板后会在顶部进度条继续显示进度。")
                    } else if (scope != ApplyScope.Clip && targets.size > 1) {
                        SectionLabel("会逐个分析 ${targets.size} 个片段，关闭面板后继续并在顶栏显示进度。")
                    }
                    SectionLabel(
                        when {
                            clip.kind != ClipKind.Image && highPrecision ->
                                "视频用跟帧模型；人像走 RVM ResNet50，物体走 IS-Net。"
                            clip.kind != ClipKind.Image ->
                                "视频用跟帧模型；人像走 RVM MobileNetV3，物体走 IS-Net。"
                            highPrecision -> "照片用 BiRefNet（INT8，模型按需下载约 42MB），单张分析要几分钟（视芯片）。"
                            else -> "这台设备内存偏小，照片改用快速模型（IS-Net）。"
                        },
                    )
                }
                "chroma" -> {
                    SettingSwitchRow(
                        title = "GPU 实时绿幕 / 蓝幕抠像",
                        subtitle = "自动识别背景幕布颜色并实时清除溢色，无需等待模型分析",
                        checked = chromaLink != null,
                        onToggle = {
                            if (chromaLink != null) {
                                editor.upsertEffectPackage(scope, "concat.chroma-key", "绿幕抠像", remove = true)
                            } else {
                                commitChroma()
                            }
                        },
                    )
                    if (chromaLink != null) {
                        ValueSlider("抠图强度", chromaStrength, 50f..200f, { "${it.roundToInt()}%" }, onChange = { chromaStrength = it }, onDone = ::commitChroma)
                        ValueSlider("暗部阴影容差", chromaShadows, 0f..90f, { "${it.roundToInt()}%" }, onChange = { chromaShadows = it }, onDone = ::commitChroma)
                        ValueSlider("去除绿边溢色", chromaSpill, 0f..100f, { "${it.roundToInt()}%" }, onChange = { chromaSpill = it }, onDone = ::commitChroma)
                        ValueSlider("边缘柔和", chromaFeather, 0f..8f, { "%.1f px".format(it) }, onChange = { chromaFeather = it }, stepSize = 0.5f, onDone = ::commitChroma)
                        SectionLabel("查看模式")
                        SegmentedControl(
                            options = listOf(0, 1, 2),
                            selected = chromaView,
                            label = { when (it) { 1 -> "黑白遮罩"; 2 -> "边缘检查"; else -> "合成结果" } },
                            onSelect = {
                                chromaView = it
                                commitChroma()
                            },
                        )
                    }
                }
                else -> {
                    SettingSwitchRow(
                        title = "一键去除纯黑背景",
                        subtitle = "适合火焰、粒子、光斑、烟雾、黑底转场素材叠加，保留发光通透感",
                        checked = blackLink != null,
                        onToggle = {
                            if (blackLink != null) {
                                editor.upsertEffectPackage(scope, "concat.remove-black", "去黑底", remove = true)
                            } else {
                                commitBlack()
                            }
                        },
                    )
                    if (blackLink != null) {
                        ValueSlider("黑底阈值", blackLevel, 0f..50f, { "${it.roundToInt()}%" }, onChange = { blackLevel = it }, onDone = ::commitBlack)
                        ValueSlider("高光实体强度", blackStrength, 50f..400f, { "${it.roundToInt()}%" }, onChange = { blackStrength = it }, stepSize = 5f, onDone = ::commitBlack)
                    }
                }
            }
        }
    }
}

/** The brush entry: how many corrections the clip already carries. */
private fun brushLabel(cutout: JSONObject): String {
    val count = cutout.optJSONArray("strokes")?.length() ?: 0
    return if (count > 0) "画笔修正（已有 $count 笔）" else "画笔修正"
}
