// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.concat.editor.api.AppliedEffect
import app.concat.editor.api.AudioTrack
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ClipMarker
import app.concat.editor.api.PackageInfo
import app.concat.editor.api.ProjectView
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.ScopePicker
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.SettingSwitchRow
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.PanelLabel
import app.concat.editor.ui.components.OptionRow
import app.concat.editor.ui.components.ToggleChip
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.presets.Presets
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.spokenSeconds
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import org.json.JSONObject

/*
 * The tools' sub-panels: what opens above the toolbar when a tool has
 * options. Sliders apply when the finger lifts (one undo
 * step each), chips at once; the check closes the panel.
 */

private val SPEEDS = listOf(0.25, 0.5, 1.0, 1.5, 2.0, 3.0, 5.0)

/** Speed graphs the panel offers: `[at, speed]` pairs over the clip. */
private val SPEED_CURVES = listOf(
    "匀速" to null,
    "先慢后快" to listOf(0.0 to 0.5, 0.5 to 1.0, 1.0 to 3.0),
    "先快后慢" to listOf(0.0 to 3.0, 0.5 to 1.0, 1.0 to 0.5),
    "慢快慢" to listOf(0.0 to 0.5, 0.25 to 1.0, 0.5 to 2.0, 0.75 to 1.0, 1.0 to 0.5),
)

/** A still graph of the speed over the clip: no drag, so TalkBack's swipes stay navigation. */
@Composable
private fun SpeedCurveGraph(curve: List<Pair<Double, Double>>, speed: Double, name: String) {
    val points = if (curve.isEmpty()) listOf(0.0 to speed, 1.0 to speed) else curve.sortedBy { it.first }
    val top = max(2.0, points.maxOf { it.second })
    Canvas(
        Modifier.fillMaxWidth().height(64.dp).semantics {
            contentDescription = "速度曲线：$name"
        },
    ) {
        val left = 6.dp.toPx()
        val right = size.width - 6.dp.toPx()
        val high = 8.dp.toPx()
        val low = size.height - 8.dp.toPx()
        fun at(point: Pair<Double, Double>): Offset {
            val x = left + (point.first.coerceIn(0.0, 1.0) * (right - left)).toFloat()
            val y = low - ((point.second / top).coerceIn(0.0, 1.0) * (low - high)).toFloat()
            return Offset(x, y)
        }
        val one = low - ((1.0 / top) * (low - high)).toFloat()
        drawLine(ConcatColors.fgDim.copy(alpha = 0.4f), Offset(left, one), Offset(right, one), 1.dp.toPx())
        for (i in 0 until points.lastIndex) {
            drawLine(ConcatColors.accent, at(points[i]), at(points[i + 1]), 2.dp.toPx())
        }
        for (point in points) drawCircle(ConcatColors.accent, 2.5.dp.toPx(), at(point))
    }
}

/** Speed on a log rail from 0.1x to 10x, with the usual stops as chips and a few speed graphs. */
@Composable
fun SpeedPanel(
    clip: Clip,
    onApply: (ApplyScope, Double, Boolean?) -> Unit,
    onCurve: (ApplyScope, List<Pair<Double, Double>>?) -> Unit,
    onClose: () -> Unit,
) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    // The rail is log2 of the speed, so 1x sits in the middle.
    var rail by remember(clip.id, clip.speed) { mutableFloatStateOf(log2(clip.speed).toFloat()) }
    var keep by remember(clip.id, clip.keepPitch) { mutableStateOf(clip.keepPitch) }
    ToolPanel(
        "变速与曲线",
        onClose = onClose,
        scope = if (scope == ApplyScope.Clip) null else "作用于：${scope.spoken}",
    ) {
        ScopePicker(scope) { scope = it }
        ValueSlider(
            "速度",
            rail,
            log2(0.1).toFloat()..log2(10.0).toFloat(),
            { "%.2fx".format(2.0.pow(it.toDouble())) },
            onChange = { rail = it },
            onDone = { onApply(scope, roundSpeed(2.0.pow(rail.toDouble())), null) },
        )
        OptionRow(
            options = SPEEDS,
            selected = SPEEDS.firstOrNull { abs(clip.speed - it) < 1e-3 },
            label = { speed -> if (speed < 1) "${speed}x" else "${speed.toInt()}${if (speed % 1.0 != 0.0) ".5" else ""}x" },
            onSelect = { speed ->
                rail = log2(speed).toFloat()
                onApply(scope, speed, null)
            },
        )
        SectionLabel("曲线")
        val shown = SPEED_CURVES.indexOfFirst { (_, curve) ->
            if (curve == null) clip.speedCurve.isEmpty()
            else curve.size == clip.speedCurve.size &&
                curve.zip(clip.speedCurve).all { (a, b) -> abs(a.first - b.first) < 1e-3 && abs(a.second - b.second) < 1e-3 }
        }
        OptionRow(
            options = SPEED_CURVES,
            selected = SPEED_CURVES.getOrNull(shown),
            label = { it.first },
            onSelect = { (_, curve) -> onCurve(scope, curve) },
        )
        SpeedCurveGraph(
            curve = clip.speedCurve,
            speed = clip.speed,
            name = SPEED_CURVES.getOrNull(shown)?.first ?: if (clip.speedCurve.isEmpty()) "匀速" else "自定义",
        )
        if (clip.speedCurve.isNotEmpty()) PanelLabel("改速度会变回匀速。")
        if (clip.kind.hasSound) {
            SettingSwitchRow(
                title = "变速时保持原声调",
                subtitle = null,
                checked = keep,
                onToggle = {
                    val next = !keep
                    keep = next
                    onApply(scope, clip.speed, next)
                },
            )
        }
        PanelLabel("时长 ${"%.1f".format(clip.duration)} 秒，${"%.2f".format(clip.speed)} 倍速")
    }
}

private fun log2(value: Double) = ln(value.coerceAtLeast(1e-3)) / ln(2.0)
private fun roundSpeed(value: Double) = (value * 100).toInt() / 100.0

/** The blend modes the engine names, in the panel's words. */
private val BLEND_MODES = listOf(
    "normal" to "正常",
    "multiply" to "正片叠底",
    "screen" to "滤色",
    "add" to "相加",
    "lighten" to "变亮",
    "darken" to "变暗",
)

/** How this picture's colour meets the picture beneath it. */
@Composable
fun BlendPanel(clip: Clip, onPick: (String, String) -> Unit, onClose: () -> Unit) {
    ToolPanel("混合模式", onClose = onClose) {
        PanelLabel("这段画面和下面的画面怎么叠。")
        OptionRow(
            options = BLEND_MODES,
            selected = BLEND_MODES.firstOrNull { it.first == clip.blend } ?: BLEND_MODES.first(),
            label = { it.second },
            onSelect = { (id, label) -> onPick(id, label) },
        )
    }
}

/** The shake taken out at export. */
@Composable
fun StabilizePanel(
    clip: Clip,
    onToggle: (ApplyScope, Boolean) -> Unit,
    stabilizedForScope: (ApplyScope) -> Boolean = { clip.stabilize },
    onClose: () -> Unit,
) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    val checked = stabilizedForScope(scope)
    ToolPanel(
        "防抖",
        onClose = onClose,
        scope = if (scope == ApplyScope.Clip) null else "作用于：${scope.spoken}",
    ) {
        ScopePicker(scope) { scope = it }
        SettingSwitchRow(
            title = "画面防抖",
            subtitle = "导出时压平抖动，预览保持原画面",
            checked = checked,
            onToggle = { onToggle(scope, !checked) },
        )
    }
}

/** The frame under the playhead held for a chosen length. */
@Composable
fun FreezePanel(onApply: (Double) -> Boolean, onClose: () -> Unit) {
    var seconds by remember { mutableFloatStateOf(3.0f) }
    ToolPanel("定格画面", onClose = onClose, onCancel = onClose, onConfirm = {
        // A playhead at the clip's edge makes nothing: the panel stays up
        // with the reason said, instead of closing on a no-op.
        if (onApply(seconds.toDouble())) onClose()
    }) {
        PanelLabel("把预览这一帧做成静止画面，接在后面。")
        ValueSlider("定格时长", seconds, 0.2f..10f, { "%.1fs".format(it) }, onChange = { seconds = it })
    }
}

/** A transition clip's length: the tail moves, the cut stays where it is. */
@Composable
fun TransitionDurationPanel(clip: Clip, onDuration: (Double) -> Unit, onClose: () -> Unit) {
    var seconds by remember(clip.id, clip.duration) { mutableFloatStateOf(clip.duration.toFloat().coerceIn(0.1f, 5f)) }
    ToolPanel("转场时长", onClose = onClose, onCancel = onClose, onConfirm = {
        onDuration(seconds.toDouble())
        onClose()
    }) {
        PanelLabel("越长过渡越缓。")
        ValueSlider("时长", seconds, 0.1f..5f, { "%.1fs".format(it) }, onChange = { seconds = it })
    }
}

private val KEY_EASES = listOf(
    "线性" to listOf(0.0, 0.0, 1.0, 1.0),
    "缓出" to listOf(0.16, 1.0, 0.3, 1.0),
    "缓入缓出" to listOf(0.42, 0.0, 0.58, 1.0),
)

private val KEY_PROPERTIES = listOf(
    "scale" to "缩放",
    "offsetX" to "横向位置",
    "offsetY" to "纵向位置",
    "rotation" to "旋转",
    "opacity" to "不透明度",
)

/** Each property keyed on its own, with the easing new points take. */
@Composable
fun KeyframePanel(
    clip: Clip,
    at: Double,
    tolerance: Double,
    onToggle: (String, org.json.JSONArray?) -> Unit,
    onClear: (String) -> Unit,
    onClose: () -> Unit,
    inRange: Boolean = true,
    onSeek: (Double) -> Unit = {},
) {
    var easeIndex by remember { mutableIntStateOf(0) }
    var confirmClearProp by remember { mutableStateOf<Pair<String, String>?>(null) }
    val allKeyPoints = remember(clip.keys) {
        KEY_PROPERTIES.flatMap { (prop, _) -> clip.keys[prop].orEmpty() }.distinct().sorted()
    }
    val prevPoint = allKeyPoints.lastOrNull { it < at - tolerance }
    val nextPoint = allKeyPoints.firstOrNull { it > at + tolerance }
    ToolPanel("属性关键帧", onClose = onClose) {
        if (!inRange) {
            Text(
                "播放位置不在当前片段内，请把播放位置移到片段里再打点。",
                style = ConcatType.label,
                color = ConcatColors.warn,
            )
        } else {
            PanelLabel("播放位置在片段的 ${(at * 100).toInt()}% 处。")
        }
        if (allKeyPoints.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                GhostButton(
                    "上一个点",
                    onClick = { prevPoint?.let { p -> onSeek(clip.start + p * clip.duration) } },
                    enabled = prevPoint != null,
                    height = 36.dp,
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    "下一个点",
                    onClick = { nextPoint?.let { p -> onSeek(clip.start + p * clip.duration) } },
                    enabled = nextPoint != null,
                    height = 36.dp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        SectionLabel("新点的缓动")
        SegmentedControl(
            options = KEY_EASES.indices.toList(),
            selected = easeIndex,
            label = { KEY_EASES[it].first },
            onSelect = { easeIndex = it },
        )
        for ((property, label) in KEY_PROPERTIES) {
            val keys = clip.keys[property].orEmpty()
            val here = inRange && keys.any { abs(it - at) <= tolerance }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(label, style = ConcatType.body, color = ConcatColors.fg, modifier = Modifier.weight(1f))
                Text("${keys.size} 点", style = ConcatType.caption, color = ConcatColors.fgMuted)
                androidx.compose.material3.TextButton(
                    onClick = {
                        val ease = org.json.JSONArray().apply { KEY_EASES[easeIndex].second.forEach { put(it) } }
                        onToggle(property, ease)
                    },
                    enabled = inRange,
                    modifier = Modifier.semantics { contentDescription = "$label ${if (here) "删这点" else "打点"}" },
                ) { Text(if (here) "删这点" else "打点", modifier = Modifier.clearAndSetSemantics {}) }
                if (keys.isNotEmpty()) {
                    androidx.compose.material3.TextButton(
                        onClick = { confirmClearProp = property to label },
                        modifier = Modifier.semantics { contentDescription = "$label 清空" },
                    ) { Text("清空", modifier = Modifier.clearAndSetSemantics {}) }
                }
            }
        }
    }
    confirmClearProp?.let { (prop, propLabel) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClearProp = null },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("清空「$propLabel」关键帧", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("删除该属性上的全部关键帧？") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmClearProp = null
                    onClear(prop)
                }) { Text("清空", color = ConcatColors.danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmClearProp = null }) { Text("保留") }
            },
        )
    }
}

/** The voice-change presets a clip's own sound offers; the first is its own voice. */
private val VOICE_PRESETS = listOf(
    null to "原声",
    "concat.chipmunk" to "花栗鼠",
    "concat.deep" to "低沉",
    "concat.robot" to "机器人",
    "concat.telephone" to "电话",
    "concat.radio" to "广播",
)

private val VOICE_FILTER_IDS = VOICE_PRESETS.mapNotNull { it.first }.toSet()

/** One clip's sound: gain, balance, mute, fades, voice enhancement, loudness, BGM ducking, and voice change. */
@Composable
fun ClipAudioPanel(
    clip: Clip,
    onVolume: (ApplyScope, Double) -> Unit,
    onPan: (ApplyScope, Double) -> Unit,
    onMute: (ApplyScope) -> Unit,
    onFades: (ApplyScope, Double, Double) -> Unit,
    onVoice: (ApplyScope, String?) -> Unit,
    onClose: () -> Unit,
    speech: SpeechLinks.Link? = null,
    onChangeVoice: () -> Unit = {},
    audioTracks: List<AudioTrack> = emptyList(),
    onAudioStream: (Int) -> Unit = {},
    onUpsertAudioEffect: (ApplyScope, String, String, Map<String, Double>, Boolean) -> Unit = { _, _, _, _, _ -> },
    onAutoDuck: (Double, () -> Unit) -> Unit = { _, done -> done() },
    onClearDuck: () -> Unit = {},
    mutedForScope: (ApplyScope) -> Boolean = { clip.muted },
    highRam: Boolean = false,
    denoiseActive: Boolean = false,
    isolating: Triple<String, Boolean, Float>? = null,
    onIsolateVoice: (String) -> Unit = {},
    onCancelIsolate: () -> Unit = {},
    onVoiceMix: (String?, Double, Double) -> Unit = { _, _, _ -> },
) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    var value by remember(clip.id, clip.volume) { mutableFloatStateOf(clip.volume.toFloat()) }
    var pan by remember(clip.id, clip.pan) { mutableFloatStateOf(clip.pan.toFloat()) }
    val most = (clip.duration / 2).coerceIn(0.1, 5.0).toFloat()
    var fadeIn by remember(clip.id, clip.fadeIn) { mutableFloatStateOf(clip.fadeIn.toFloat().coerceAtMost(most)) }
    var fadeOut by remember(clip.id, clip.fadeOut) { mutableFloatStateOf(clip.fadeOut.toFloat().coerceAtMost(most)) }
    val voice = clip.filters.firstOrNull { it.id in VOICE_FILTER_IDS }?.id
    val enhanceLink = clip.filters.firstOrNull { it.id == "concat.enhance-voice" }
    var enhanceAmt by remember(clip.id, enhanceLink?.raw?.toString()) {
        mutableFloatStateOf((enhanceLink?.params?.get("amount") ?: 60.0).toFloat())
    }
    val loudLink = clip.filters.firstOrNull { it.id == "concat.loudness" }
    var loudTarget by remember(clip.id, loudLink?.raw?.toString()) {
        mutableFloatStateOf((loudLink?.params?.get("target") ?: -16.0).toFloat())
    }
    var duckRatio by remember(clip.id) { mutableFloatStateOf(0.20f) }
    var duckBusy by remember(clip.id) { mutableStateOf(false) }
    val hasVolumeKeys = !clip.keys["volume"].isNullOrEmpty()
    ToolPanel(
        "片段声音",
        onClose = onClose,
        scope = if (scope == ApplyScope.Clip) null else "作用于：${scope.spoken}的声音",
    ) {
        if (speech != null) {
            SectionLabel("文字朗读")
            ChoiceChip("更换配音", selected = false, onClick = onChangeVoice, action = true)
        }
        if (audioTracks.size > 1) {
            val current = clip.audioStream ?: audioTracks.first().index
            SectionLabel("音轨（当前片段）")
            OptionRow(
                options = audioTracks,
                selected = audioTracks.firstOrNull { it.index == current },
                label = { track -> audioTrackLabel(track, audioTracks.indexOf(track)) },
                onSelect = { track -> if (track.index != current) onAudioStream(track.index) },
            )
        }
        if (highRam) {
            val activeMix = clip.voice
            var voiceGain by remember(clip.id, activeMix) { mutableFloatStateOf((activeMix?.voice ?: 1.0).toFloat()) }
            var bgGain by remember(clip.id, activeMix) { mutableFloatStateOf((activeMix?.background ?: 0.0).toFloat()) }
            val thisIsolating = isolating?.takeIf { it.first == clip.id }
            SectionLabel("人声与背景分离（当前片段）")
            if (denoiseActive) {
                Text(
                    "已开启降噪，口播分离无需叠加降噪。",
                    style = ConcatType.caption,
                    color = ConcatColors.warn,
                )
            }
            if (thisIsolating != null) {
                val frac = thisIsolating.third.coerceIn(0f, 1f)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    JobProgress(if (thisIsolating.second) "下载模型" else "分离中", frac)
                    GhostButton("取消分离", onClick = onCancelIsolate, height = 36.dp, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    ChoiceChip(
                        "口播分离",
                        selected = activeMix?.kind == "speech",
                        enabled = isolating == null,
                        onClick = { onIsolateVoice("speech") },
                    )
                    ChoiceChip(
                        "歌曲分离",
                        selected = activeMix?.kind == "vocals",
                        enabled = isolating == null,
                        onClick = { onIsolateVoice("vocals") },
                    )
                    if (activeMix != null) {
                        ChoiceChip(
                            "关闭",
                            selected = false,
                            onClick = { onVoiceMix(null, 1.0, 1.0) },
                            action = true,
                        )
                    }
                }
                if (activeMix != null) {
                    ValueSlider(
                        "人声音量",
                        voiceGain,
                        0f..2f,
                        { "${(it * 100).roundToInt()}%" },
                        onChange = { voiceGain = it },
                        onDone = { onVoiceMix(activeMix.kind, voiceGain.toDouble(), bgGain.toDouble()) },
                    )
                    ValueSlider(
                        if (activeMix.kind == "vocals") "伴奏音量" else "背景音量",
                        bgGain,
                        0f..2f,
                        { "${(it * 100).roundToInt()}%" },
                        onChange = { bgGain = it },
                        onDone = { onVoiceMix(activeMix.kind, voiceGain.toDouble(), bgGain.toDouble()) },
                    )
                }
            }
        }
        ScopePicker(scope) { scope = it }
        ValueSlider("音量", value, 0f..4f, { "${(it * 100).toInt()}%" }, onChange = { value = it }, onDone = { onVolume(scope, value.toDouble()) })
        if (hasVolumeKeys) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    if (clip.kind == ClipKind.Audio) {
                        "已开启自动闪避（音量关键帧生效中），改恒定音量需先清除闪避。"
                    } else {
                        "当前片段存在音量关键帧，恒定音量可能被覆盖。"
                    },
                    style = ConcatType.caption,
                    color = ConcatColors.warn,
                )
                GhostButton(
                    if (clip.kind == ClipKind.Audio) "清除闪避" else "清除音量关键帧",
                    onClick = onClearDuck,
                    height = 36.dp,
                )
            }
        }
        OptionRow(
            options = listOf(0.0, 0.5, 1.0, 2.0, 3.0, 4.0),
            selected = listOf(0.0, 0.5, 1.0, 2.0, 3.0, 4.0).firstOrNull { abs(clip.volume - it) < 1e-3 },
            label = { "${(it * 100).toInt()}%" },
            onSelect = { preset ->
                value = preset.toFloat()
                onVolume(scope, preset)
            },
        )
        ValueSlider(
            "左右平衡",
            pan,
            -1f..1f,
            { panSpoken(it.toDouble()) },
            onChange = { pan = it },
            onDone = { onPan(scope, pan.toDouble()) },
            stepSize = 0.05f,
        )
        ChoiceChip(
            "居中",
            selected = false,
            onClick = {
                if (abs(pan) >= 0.01f) {
                    pan = 0f
                    onPan(scope, 0.0)
                }
            },
            action = true,
            speak = "回到居中",
        )
        SettingSwitchRow(
            title = when (scope) {
                ApplyScope.Clip -> "静音此片段"
                ApplyScope.Track -> "静音本轨全部片段"
                ApplyScope.Film -> "静音全片所有片段"
            },
            checked = mutedForScope(scope),
            onToggle = { onMute(scope) },
        )
        ValueSlider("淡入", fadeIn, 0f..most, { "%.1fs".format(it) }, onChange = { fadeIn = it }, onDone = { onFades(scope, fadeIn.toDouble(), fadeOut.toDouble()) })
        ValueSlider("淡出", fadeOut, 0f..most, { "%.1fs".format(it) }, onChange = { fadeOut = it }, onDone = { onFades(scope, fadeIn.toDouble(), fadeOut.toDouble()) })
        SectionLabel("人声美化与响度")
        SettingSwitchRow(
            title = "人声增强",
            subtitle = null,
            checked = enhanceLink != null,
            onToggle = {
                if (enhanceLink != null) {
                    onUpsertAudioEffect(scope, "concat.enhance-voice", "人声增强", emptyMap(), true)
                } else {
                    onUpsertAudioEffect(scope, "concat.enhance-voice", "人声增强", mapOf("amount" to enhanceAmt.toDouble()), false)
                }
            },
        )
        if (enhanceLink != null) {
            ValueSlider(
                "人声增强强度",
                enhanceAmt,
                0f..100f,
                { "${it.roundToInt()}%" },
                onChange = { enhanceAmt = it },
                onDone = {
                    onUpsertAudioEffect(scope, "concat.enhance-voice", "人声增强", mapOf("amount" to enhanceAmt.toDouble()), false)
                },
            )
        }
        SettingSwitchRow(
            title = "响度统一",
            subtitle = null,
            checked = loudLink != null,
            onToggle = {
                if (loudLink != null) {
                    onUpsertAudioEffect(scope, "concat.loudness", "响度统一", emptyMap(), true)
                } else {
                    onUpsertAudioEffect(scope, "concat.loudness", "响度统一", mapOf("target" to loudTarget.toDouble()), false)
                }
            },
        )
        if (loudLink != null) {
            ValueSlider(
                "目标响度",
                loudTarget,
                -30f..-12f,
                { "${it.roundToInt()} dB" },
                onChange = { loudTarget = it },
                stepSize = 1f,
                onDone = {
                    onUpsertAudioEffect(scope, "concat.loudness", "响度统一", mapOf("target" to loudTarget.toDouble()), false)
                },
            )
        }
        if (clip.kind == ClipKind.Audio) {
            SectionLabel("背景音乐自动闪避人声（当前片段）")
            SegmentedControl(
                options = listOf(0.20f, 0.35f, 0.50f),
                selected = duckRatio,
                label = { "人声时压到 ${(it * 100).roundToInt()}%" },
                onSelect = { duckRatio = it },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                AccentButton(
                    if (duckBusy) "正在分析人声…" else if (hasVolumeKeys) "重算自动闪避" else "自动闪避人声",
                    onClick = {
                        duckBusy = true
                        onAutoDuck(duckRatio.toDouble()) { duckBusy = false }
                    },
                    enabled = !duckBusy,
                    height = 38.dp,
                    modifier = Modifier.weight(1.3f),
                )
                if (hasVolumeKeys) {
                    GhostButton(
                        "清除闪避",
                        onClick = onClearDuck,
                        height = 38.dp,
                        modifier = Modifier.weight(0.9f),
                    )
                }
            }
        }
        SectionLabel("变声（音色）")
        OptionRow(
            options = VOICE_PRESETS,
            selected = VOICE_PRESETS.firstOrNull { (id, _) -> id == voice },
            label = { it.second },
            onSelect = { (id, _) -> onVoice(scope, id) },
        )
    }
}

@Composable
fun EnhancePanel(
    clip: Clip,
    enhancing: Triple<String, Boolean, Float>?,
    onStart: (Double, Double) -> Unit,
    onCancel: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var scale by remember(clip.id) { mutableStateOf(0.0) }
    var strength by remember(clip.id) { mutableFloatStateOf(0.75f) }
    val thisJob = enhancing?.takeIf { it.first == clip.id }
    val enhanced = clip.enhanced
    ToolPanel(
        "画质增强",
        onClose = onClose,
        footer = {
            if (thisJob != null) {
                GhostButton("取消增强", onClick = onCancel, modifier = Modifier.fillMaxWidth())
            } else {
                AccentButton(
                    if (enhanced != null) "重新增强" else "开始增强",
                    onClick = { onStart(scale, strength.toDouble()) },
                    enabled = enhancing == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        if (enhanced != null) {
            SettingSwitchRow(
                title = "使用增强画质",
                subtitle = null,
                checked = enhanced.on,
                onToggle = { onToggle(!enhanced.on) },
            )
        }
        SectionLabel("清晰度倍率")
        SegmentedControl(
            options = listOf(0.0, 1.5, 2.0),
            selected = scale,
            label = { when (it) { 0.0 -> "自动"; 1.5 -> "1.5×"; else -> "2×" } },
            onSelect = { scale = it },
        )
        ValueSlider(
            "自然度",
            strength,
            0.2f..1.0f,
            { "${(it * 100).roundToInt()}%" },
            onChange = { strength = it },
            stepSize = 0.05f,
        )
        if (thisJob != null) {
            JobProgress(if (thisJob.second) "下载模型" else "处理中", thisJob.third.coerceIn(0f, 1f))
        } else if (clip.kind == ClipKind.Video && clip.duration > 20.0) {
            Text(
                "片段较长，处理耗时较久。",
                style = ConcatType.caption,
                color = ConcatColors.fgMuted,
            )
        }
    }
}

/** A sound stream named the way the file names it, with its position and channel count. */
fun audioTrackLabel(track: AudioTrack, position: Int): String {
    val name = track.title.ifBlank {
        track.language.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) } ?: "未命名"
    }
    val channels = when {
        track.channels == 1 -> "单声道"
        track.channels == 2 -> "立体声"
        track.channels > 2 -> "${track.channels} 声道"
        else -> ""
    }
    return buildString {
        append("音轨 ").append(position + 1).append("，").append(name)
        if (channels.isNotEmpty()) append("，").append(channels)
    }
}

/** A balance as a person hears it: centred, or a share to one side. */
fun panSpoken(pan: Double): String {
    val share = (abs(pan).coerceIn(0.0, 1.0) * 100).roundToInt()
    return when {
        share == 0 -> "居中"
        pan < 0 -> "偏左 $share%"
        else -> "偏右 $share%"
    }
}

/** Marks on a clip's own time: add manually, auto-detect beats (F-W8), jump, or clear. */
@Composable
fun MarkersPanel(
    clip: Clip,
    playhead: () -> Double,
    onSeek: (Double) -> Unit,
    onAdd: (Double, String) -> Unit,
    onRemove: (ClipMarker) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    onAutoBeats: (Int, (Double?) -> Unit) -> Unit = { _, done -> done(null) },
) {
    var sensitivity by remember(clip.id) { mutableIntStateOf(1) }
    var beatBusy by remember(clip.id) { mutableStateOf(false) }
    var tempoBpm by remember(clip.id) { mutableStateOf<Double?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val sortedMarkers = remember(clip.markers) { clip.markers.sortedBy { it.at } }
    ToolPanel("标记与卡点", onClose = onClose, scroll = false) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    val bpmNote = tempoBpm?.let { " · 约 ${it.roundToInt()} BPM" }.orEmpty()
                    Text(
                        if (sortedMarkers.isEmpty()) "还没有标记。" else "共 ${sortedMarkers.size} 个标记$bpmNote。",
                        style = ConcatType.body,
                        color = ConcatColors.fg,
                    )
                    ChoiceChip(
                        "在当前位置加标记",
                        selected = false,
                        onClick = {
                            val at = playhead() - clip.start
                            val next = (clip.markers.mapNotNull { it.name.removePrefix("标记 ").toIntOrNull() }.maxOrNull() ?: 0) + 1
                            onAdd(at, "标记 $next")
                        },
                        action = true,
                    )
                    if (clip.kind.hasSound) {
                        SectionLabel("音乐自动卡点")
                        SegmentedControl(
                            options = listOf(0, 1, 2),
                            selected = sensitivity,
                            label = { when (it) { 0 -> "小节重拍"; 2 -> "全部鼓点"; else -> "标准节拍" } },
                            onSelect = { sensitivity = it },
                        )
                        AccentButton(
                            if (beatBusy) "正在分析节拍…" else "一键自动卡点打标记",
                            onClick = {
                                beatBusy = true
                                onAutoBeats(sensitivity) { bpm ->
                                    if (bpm != null) tempoBpm = bpm
                                    beatBusy = false
                                }
                            },
                            enabled = !beatBusy,
                            height = 44.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            items(sortedMarkers, key = { it.id }) { marker ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f)
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { onSeek(clip.start + marker.at) }
                            .semantics { contentDescription = "跳到${marker.name}，${spokenSeconds(marker.at)}" }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(
                            "${marker.name}，${spokenSeconds(marker.at)}",
                            style = ConcatType.body,
                            color = ConcatColors.fg,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                    ChoiceChip("删除", selected = false, onClick = { onRemove(marker) }, action = true, speak = "删除${marker.name}")
                }
            }
            if (sortedMarkers.isNotEmpty()) {
                item(key = "clear-all") {
                    ChoiceChip("清除全部标记", selected = false, onClick = { confirmClear = true }, action = true)
                }
            }
        }
    }
    if (confirmClear) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("清除全部标记", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("删掉这个片段上的全部 ${sortedMarkers.size} 个标记？") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text("清除", color = ConcatColors.danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmClear = false }) { Text("保留") }
            },
        )
    }
}

/**
 * F-W2: Dedicated GPU colour-grading dock backed by the built-in `concat.adjust`
 * package (exposure, brightness, contrast, highlights, shadows, saturation,
 * temperature, tint, sharpen, fade, vignette), with clip/track/film scope.
 */
@Composable
fun ColorAdjustPanel(
    clip: Clip,
    editor: EditorViewModel,
    onClose: () -> Unit,
) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    var tab by remember { mutableIntStateOf(0) }
    val link = clip.videoEffects.firstOrNull { it.id == "concat.adjust" }
    val snap = link?.raw?.toString().orEmpty()
    fun init(key: String, def: Double): Float = (link?.params?.get(key) ?: def).toFloat()

    var exposure by remember(clip.id, snap) { mutableFloatStateOf(init("exposure", 0.0)) }
    var brightness by remember(clip.id, snap) { mutableFloatStateOf(init("brightness", 0.0)) }
    var contrast by remember(clip.id, snap) { mutableFloatStateOf(init("contrast", 0.0)) }
    var highlights by remember(clip.id, snap) { mutableFloatStateOf(init("highlights", 0.0)) }
    var shadows by remember(clip.id, snap) { mutableFloatStateOf(init("shadows", 0.0)) }
    var whites by remember(clip.id, snap) { mutableFloatStateOf(init("whites", 0.0)) }
    var blacks by remember(clip.id, snap) { mutableFloatStateOf(init("blacks", 0.0)) }
    var saturation by remember(clip.id, snap) { mutableFloatStateOf(init("saturation", 0.0)) }
    var temperature by remember(clip.id, snap) { mutableFloatStateOf(init("temperature", 6500.0)) }
    var tint by remember(clip.id, snap) { mutableFloatStateOf(init("tint", 0.0)) }
    var sharpen by remember(clip.id, snap) { mutableFloatStateOf(init("sharpen", 0.0)) }
    var fade by remember(clip.id, snap) { mutableFloatStateOf(init("fade", 0.0)) }
    var vignette by remember(clip.id, snap) { mutableFloatStateOf(init("vignette", 0.0)) }

    fun commit() {
        editor.upsertEffectPackage(
            scope = scope,
            packageId = "concat.adjust",
            label = "调色",
            params = mapOf(
                "exposure" to exposure.toDouble(),
                "brightness" to brightness.toDouble(),
                "contrast" to contrast.toDouble(),
                "highlights" to highlights.toDouble(),
                "shadows" to shadows.toDouble(),
                "whites" to whites.toDouble(),
                "blacks" to blacks.toDouble(),
                "saturation" to saturation.toDouble(),
                "temperature" to temperature.toDouble(),
                "tint" to tint.toDouble(),
                "sharpen" to sharpen.toDouble(),
                "fade" to fade.toDouble(),
                "vignette" to vignette.toDouble(),
            ),
        )
    }

    fun reset() {
        exposure = 0f
        brightness = 0f
        contrast = 0f
        highlights = 0f
        shadows = 0f
        whites = 0f
        blacks = 0f
        saturation = 0f
        temperature = 6500f
        tint = 0f
        sharpen = 0f
        fade = 0f
        vignette = 0f
        editor.upsertEffectPackage(scope, "concat.adjust", "调色", remove = true)
    }

    ToolPanel(
        "调色",
        onClose = onClose,
        scope = "作用于：${scope.spoken}的画面色彩",
        footer = if (link != null) ({
            GhostButton("重置全部调色", onClick = ::reset, modifier = Modifier.fillMaxWidth())
        }) else null,
    ) {
        ScopePicker(scope) { scope = it }
        SegmentedControl(
            options = listOf(0, 1),
            selected = tab,
            label = { if (it == 0) "光影明暗" else "色彩与质感" },
            onSelect = { tab = it },
        )
        if (tab == 0) {
            ValueSlider("曝光", exposure, -3f..3f, { "%+.2f EV".format(it) }, onChange = { exposure = it }, stepSize = 0.05f, onDone = ::commit)
            ValueSlider("亮度", brightness, -100f..100f, { "%+.0f%%".format(it) }, onChange = { brightness = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("对比度", contrast, -100f..100f, { "%+.0f%%".format(it) }, onChange = { contrast = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("高光", highlights, -100f..100f, { "%+.0f%%".format(it) }, onChange = { highlights = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("阴影", shadows, -100f..100f, { "%+.0f%%".format(it) }, onChange = { shadows = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("白色色阶", whites, -100f..100f, { "%+.0f%%".format(it) }, onChange = { whites = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("黑色色阶", blacks, -100f..100f, { "%+.0f%%".format(it) }, onChange = { blacks = it }, stepSize = 5f, onDone = ::commit)
        } else {
            ValueSlider("饱和度", saturation, -100f..100f, { "%+.0f%%".format(it) }, onChange = { saturation = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("色温", temperature, 2000f..11000f, { "${it.roundToInt()} K" }, onChange = { temperature = it }, stepSize = 100f, onDone = ::commit)
            ValueSlider("色调", tint, -100f..100f, { "%+.0f%%".format(it) }, onChange = { tint = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("锐化", sharpen, 0f..100f, { "${it.roundToInt()}%" }, onChange = { sharpen = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("褪色", fade, 0f..100f, { "${it.roundToInt()}%" }, onChange = { fade = it }, stepSize = 5f, onDone = ::commit)
            ValueSlider("暗角", vignette, 0f..100f, { "${it.roundToInt()}%" }, onChange = { vignette = it }, stepSize = 5f, onDone = ::commit)
        }
    }
}

/** Real-time GPU portrait beauty panel backed by `concat.beauty` (smooth, whiten, rosy). */
@Composable
fun BeautyPanel(
    clip: Clip,
    editor: EditorViewModel,
    onClose: () -> Unit,
) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    val link = clip.videoEffects.firstOrNull { it.id == "concat.beauty" }
    val snap = link?.raw?.toString().orEmpty()
    fun init(key: String): Float = (link?.params?.get(key) ?: 0.0).toFloat()

    var smooth by remember(clip.id, snap) { mutableFloatStateOf(init("smoothing")) }
    var whiten by remember(clip.id, snap) { mutableFloatStateOf(init("whiten")) }
    var rosy by remember(clip.id, snap) { mutableFloatStateOf(init("rosy")) }

    fun commit() {
        if (smooth <= 0.5f && whiten <= 0.5f && rosy <= 0.5f) {
            editor.upsertEffectPackage(scope, "concat.beauty", "美颜", remove = true)
        } else {
            editor.upsertEffectPackage(
                scope = scope,
                packageId = "concat.beauty",
                label = "美颜",
                params = mapOf(
                    "smoothing" to smooth.toDouble(),
                    "whiten" to whiten.toDouble(),
                    "rosy" to rosy.toDouble(),
                ),
            )
        }
    }

    fun reset() {
        smooth = 0f
        whiten = 0f
        rosy = 0f
        editor.upsertEffectPackage(scope, "concat.beauty", "美颜", remove = true)
    }

    ToolPanel(
        "美颜",
        onClose = onClose,
        scope = "作用于：${scope.spoken}的画面",
        footer = if (link != null) ({
            GhostButton("重置美颜", onClick = ::reset, modifier = Modifier.fillMaxWidth())
        }) else null,
    ) {
        ScopePicker(scope) { scope = it }
        ValueSlider("磨皮", smooth, 0f..100f, { "${it.roundToInt()}%" }, onChange = { smooth = it }, stepSize = 5f, onDone = ::commit)
        ValueSlider("美白", whiten, 0f..100f, { "${it.roundToInt()}%" }, onChange = { whiten = it }, stepSize = 5f, onDone = ::commit)
        ValueSlider("红润", rosy, 0f..100f, { "${it.roundToInt()}%" }, onChange = { rosy = it }, stepSize = 5f, onDone = ::commit)
    }
}

/** Where the picture sits in the frame, how big and which way round. */
private data class LayoutPreset(
    val label: String,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val rotation: Float = 0f,
)

private val LAYOUT_PRESETS = listOf(
    LayoutPreset("铺满", 1.0f, 0.0f, 0.0f),
    LayoutPreset("居中画中画", 0.55f, 0.0f, 0.0f),
    LayoutPreset("右上角", 0.38f, 0.28f, -0.28f),
    LayoutPreset("左上角", 0.38f, -0.28f, -0.28f),
    LayoutPreset("右下角", 0.38f, 0.28f, 0.28f),
    LayoutPreset("左半屏", 0.5f, -0.25f, 0.0f),
    LayoutPreset("右半屏", 0.5f, 0.25f, 0.0f),
    LayoutPreset("上半屏", 0.5f, 0.0f, -0.25f),
    LayoutPreset("下半屏", 0.5f, 0.0f, 0.25f),
)

@Composable
fun TransformPanel(
    clip: Clip,
    onTransform: (ApplyScope, Double, Double, Double, Double) -> Unit,
    onOpacity: (ApplyScope, Double) -> Unit,
    onFlip: (ApplyScope) -> Unit,
    onReset: (ApplyScope) -> Unit,
    onClose: () -> Unit,
) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    var scale by remember(clip.id, clip.scale) { mutableFloatStateOf(clip.scale.toFloat()) }
    var x by remember(clip.id, clip.offsetX) { mutableFloatStateOf(clip.offsetX.toFloat()) }
    var y by remember(clip.id, clip.offsetY) { mutableFloatStateOf(clip.offsetY.toFloat()) }
    var turn by remember(clip.id, clip.rotation) { mutableFloatStateOf(clip.rotation.toFloat()) }
    fun send() = onTransform(scope, scale.toDouble(), x.toDouble(), y.toDouble(), turn.toDouble())
    val modified = abs(scale - 1f) > 0.01f || abs(x) > 0.005f || abs(y) > 0.005f ||
        abs(turn) > 0.5f || abs(clip.opacity - 1.0) > 0.01 || clip.flipH
    ToolPanel(
        "画面变换",
        onClose = onClose,
        scope = "作用于：${scope.spoken}的画面",
        footer = if (modified || scope != ApplyScope.Clip) ({
            GhostButton("重置画面变换", onClick = { onReset(scope) }, modifier = Modifier.fillMaxWidth())
        }) else null,
    ) {
        ScopePicker(scope) { scope = it }
        SectionLabel("快捷排版")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            for (preset in LAYOUT_PRESETS) {
                val active = abs(scale - preset.scale) < 0.02f &&
                    abs(x - preset.offsetX) < 0.02f &&
                    abs(y - preset.offsetY) < 0.02f &&
                    abs(turn - preset.rotation) < 0.5f
                ChoiceChip(preset.label, selected = active, onClick = {
                    scale = preset.scale
                    x = preset.offsetX
                    y = preset.offsetY
                    turn = preset.rotation
                    send()
                })
            }
        }
        ValueSlider("缩放", scale, 0.2f..3f, { "${(it * 100).toInt()}%" }, onChange = { scale = it }, onDone = { send() })
        ValueSlider("横向位置", x, -1f..1f, { "${(it * 100).toInt()}%" }, onChange = { x = it }, onDone = { send() })
        ValueSlider("纵向位置", y, -1f..1f, { "${(it * 100).toInt()}%" }, onChange = { y = it }, onDone = { send() })
        ValueSlider("旋转", turn, -180f..180f, { "${it.toInt()}°" }, onChange = { turn = it }, onDone = { send() })
        var opacity by remember(clip.id, clip.opacity) { mutableFloatStateOf(clip.opacity.toFloat()) }
        ValueSlider("不透明度", opacity, 0f..1f, { "${(it * 100).toInt()}%" }, onChange = { opacity = it }, onDone = { onOpacity(scope, opacity.toDouble()) })
        if (clip.kind == ClipKind.Video || clip.kind == ClipKind.Image) {
            ChoiceChip(if (clip.flipH) "取消水平翻转" else "水平翻转", selected = clip.flipH, onClick = { onFlip(scope) }, action = true)
        }
    }
}

/** Noise reduction over a chosen scope: an explicit switch, then strength. */
@Composable
fun DenoisePanel(
    covers: Map<ApplyScope, Boolean>,
    strengths: Map<ApplyScope, Int>,
    working: Boolean,
    onApply: (ApplyScope, Int) -> Unit,
    onToggle: (ApplyScope) -> Unit,
    onClose: () -> Unit,
    defaultScope: ApplyScope = ApplyScope.Film,
) {
    var scope by remember { mutableStateOf(defaultScope) }
    var value by remember(scope, strengths[scope]) { mutableFloatStateOf((strengths[scope] ?: 50).toFloat()) }
    val enabled = covers[scope] == true
    val coveredByFilm = scope != ApplyScope.Film && covers[ApplyScope.Film] == true && enabled
    ToolPanel(
        "降噪",
        onClose = onClose,
        scope = "作用于：${scope.spoken}的声音",
    ) {
        ScopePicker(scope) { scope = it }
        SettingSwitchRow(
            title = "语音降噪",
            subtitle = when {
                working -> "后台处理中…"
                coveredByFilm -> "受全片降噪覆盖"
                else -> null
            },
            checked = enabled,
            onToggle = { onToggle(scope) },
        )
        if (enabled) {
            ValueSlider("降噪强度", value, 0f..100f, { "${it.toInt()}%" }, onChange = { value = it }, steps = 19, onDone = { onApply(scope, value.toInt()) })
        }
    }
}

/** F-W6: Shared high-frequency Chinese short-video text & caption style presets. */
internal data class TextStylePreset(
    val name: String,
    val color: String,
    val fontWeight: Double = 700.0,
    val strokeWidth: Double = 0.0,
    val strokeColor: String = "#000000",
    val background: String = "",
    val shadow: Boolean = false,
    val fontSize: Double? = null,
)

internal val TEXT_STYLE_PRESETS = listOf(
    TextStylePreset("白字黑边", color = "#ffffff", fontWeight = 700.0, strokeWidth = 0.005, strokeColor = "#000000"),
    TextStylePreset("综艺黄字", color = "#ffd60a", fontWeight = 900.0, strokeWidth = 0.007, strokeColor = "#000000", shadow = true),
    TextStylePreset("黑底胶囊", color = "#ffffff", fontWeight = 700.0, background = "#000000bb"),
    TextStylePreset("荧光强调", color = "#cbf53f", fontWeight = 900.0, strokeWidth = 0.006, strokeColor = "#000000", shadow = true),
    TextStylePreset("新闻红条", color = "#ffffff", fontWeight = 900.0, background = "#d92d20ee"),
    TextStylePreset("暖橙爆款", color = "#ff9f0a", fontWeight = 900.0, strokeWidth = 0.007, strokeColor = "#000000", shadow = true),
    TextStylePreset("蓝底白字", color = "#ffffff", fontWeight = 700.0, background = "#0a84ffee"),
    TextStylePreset("浅底黑字", color = "#111114", fontWeight = 900.0, background = "#ffffffea"),
    TextStylePreset("极简投影", color = "#ffffff", fontWeight = 700.0, shadow = true),
    TextStylePreset("大字标题", color = "#ffffff", fontWeight = 900.0, strokeWidth = 0.008, strokeColor = "#000000", shadow = true, fontSize = 0.095),
    TextStylePreset("粉紫潮流", color = "#ff375f", fontWeight = 900.0, strokeWidth = 0.006, strokeColor = "#ffffff", shadow = true),
    TextStylePreset("电影淡灰", color = "#e5e5ea", fontWeight = 600.0, background = "#141418aa", shadow = true),
)

internal fun applyTextStylePreset(target: JSONObject, preset: TextStylePreset) {
    target.put("color", preset.color)
    target.put("fontWeight", preset.fontWeight)
    target.put("strokeWidth", preset.strokeWidth)
    target.put("strokeColor", preset.strokeColor)
    target.put("shadow", preset.shadow)
    target.put("background", preset.background)
    if (preset.background.isNotBlank()) {
        target.put("backgroundRadius", 0.02)
        target.put("backgroundPaddingX", 0.022)
        target.put("backgroundPaddingY", 0.01)
    }
    preset.fontSize?.let { target.put("fontSize", it) }
}

@Composable
internal fun TextPresetRow(current: JSONObject, onPick: (TextStylePreset) -> Unit) {
    val curColor = current.optString("color", "#ffffff")
    val curBg = current.optString("background", "")
    val curStroke = current.optDouble("strokeWidth", 0.0)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        for (preset in TEXT_STYLE_PRESETS) {
            val matched = curColor.equals(preset.color, ignoreCase = true) &&
                curBg.equals(preset.background, ignoreCase = true) &&
                abs(curStroke - preset.strokeWidth) < 0.002 &&
                (preset.fontSize == null || abs(current.optDouble("fontSize", 0.07) - preset.fontSize) < 0.01)
            val cardShape = RoundedCornerShape(Radii.md)
            val previewBg = if (preset.background.isNotBlank()) colourOf(preset.background) else ConcatColors.controlWell
            Column(
                Modifier
                    .width(74.dp)
                    .clip(cardShape)
                    .background(ConcatColors.controlWell)
                    .border(
                        width = if (matched) 1.5.dp else 1.dp,
                        color = if (matched) ConcatColors.accent else ConcatColors.line,
                        shape = cardShape,
                    )
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) { onPick(preset) }
                    .semantics {
                        contentDescription = "花字预设：${preset.name}"
                        if (matched) stateDescription = "已选"
                    }
                    .padding(vertical = 6.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .clip(RoundedCornerShape(Radii.sm))
                        .background(previewBg)
                        .border(
                            width = if (preset.strokeWidth > 0.0005) 1.dp else 0.dp,
                            color = if (preset.strokeWidth > 0.0005) Color.Black else Color.Transparent,
                            shape = RoundedCornerShape(Radii.sm),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "花字",
                        color = colourOf(preset.color),
                        fontSize = 13.sp,
                        fontWeight = if (preset.fontWeight >= 800) FontWeight.Black else FontWeight.Bold,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
                Text(
                    preset.name,
                    style = ConcatType.caption.copy(fontSize = 10.sp),
                    color = if (matched) ConcatColors.fgHot else ConcatColors.fgMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

val TEXT_COLOURS = listOf("#ffffff", "#000000", "#cbf53f", "#ffd60a", "#ff9f0a", "#ff375f", "#bf5af2", "#0a84ff", "#30d158")

/** What a reader calls each colour, so a swatch is never an unnamed button. */
val COLOUR_NAMES = mapOf(
    "#ffffff" to "白色",
    "#000000" to "黑色",
    "#cbf53f" to "荧光黄绿",
    "#ffd60a" to "亮黄",
    "#ff9f0a" to "橙色",
    "#ff375f" to "玫红",
    "#bf5af2" to "紫色",
    "#0a84ff" to "蓝色",
    "#30d158" to "绿色",
    "#1e1e22" to "深灰",
)

fun colourName(hex: String): String = COLOUR_NAMES[hex.lowercase()] ?: hex

fun colourOf(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (_: Exception) {
    Color.White
}

/**
 * A title's words and look: a new one (at the playhead) or [existing]
 * restyled. The words in a field that takes the keyboard at once.
 * Everything in the style is put together here and written on 保存.
 */
@Composable
fun TextPanel(
    existing: Clip?,
    onSave: (JSONObject) -> Unit,
    onClose: () -> Unit,
    loadFamilies: suspend () -> List<String> = { emptyList() },
    onPreview: ((JSONObject) -> Unit)? = null,
    onCancelPreview: (() -> Unit)? = null,
) {
    val base = existing?.text
    val originalJson = remember(existing?.id) { base?.toString()?.let { JSONObject(it) } }
    var committed by remember(existing?.id) { mutableStateOf(false) }
    var previewed by remember(existing?.id) { mutableStateOf(false) }
    var style by remember(existing?.id) { mutableStateOf(JSONObject(base?.toString() ?: "{}")) }
    var content by remember(existing?.id) { mutableStateOf(base?.optString("content") ?: "") }
    // The document's size is a fraction of the frame's height.
    var size by remember(existing?.id) { mutableFloatStateOf((base?.optDouble("fontSize", 0.07) ?: 0.07).toFloat()) }
    var line by remember(existing?.id) { mutableFloatStateOf((base?.optDouble("lineHeight", 1.2) ?: 1.2).toFloat()) }
    var pickingFont by remember { mutableStateOf(false) }
    var runsOpen by remember { mutableStateOf(false) }
    var emptyError by remember { mutableStateOf(false) }
    var families by remember { mutableStateOf<List<String>>(emptyList()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(existing?.id) { if (existing == null) focus.requestFocus() }
    LaunchedEffect(Unit) { families = runCatching { loadFamilies() }.getOrDefault(emptyList()) }
    androidx.compose.runtime.DisposableEffect(existing?.id) {
        onDispose {
            if (!committed && previewed) {
                if (onCancelPreview != null) {
                    onCancelPreview()
                } else if (originalJson != null && onPreview != null) {
                    onPreview(originalJson)
                }
            }
        }
    }
    fun pushPreview(nextStyle: JSONObject, nextSize: Float, nextLine: Float) {
        if (existing != null && onPreview != null && content.isNotBlank()) {
            val preview = JSONObject(nextStyle.toString())
                .put("content", content.trim())
                .put("fontSize", nextSize.toDouble())
                .put("lineHeight", nextLine.toDouble())
            previewed = true
            onPreview(preview)
        }
    }
    fun put(block: (JSONObject) -> Unit) {
        val next = JSONObject(style.toString())
        block(next)
        val nextSize = next.optDouble("fontSize", size.toDouble()).toFloat()
        val nextLine = next.optDouble("lineHeight", line.toDouble()).toFloat()
        style = next
        size = nextSize
        line = nextLine
        pushPreview(next, nextSize, nextLine)
    }
    fun save() {
        if (content.isBlank()) {
            emptyError = true
            return
        }
        val next = JSONObject(style.toString())
            .put("content", content.trim())
            .put("fontSize", size.toDouble())
            .put("lineHeight", line.toDouble())
        committed = true
        onSave(next)
        onClose()
    }
    val weight = style.optDouble("fontWeight", 700.0)
    val colour = style.optString("color", "#ffffff")
    val align = style.optString("align", "center")
    val strokeWidth = style.optDouble("strokeWidth", 0.0).toFloat()
    val italic = style.optBoolean("italic")

    ToolPanel(
        if (existing == null) "新建文字" else "改字与样式",
        onClose = onClose,
        onConfirm = ::save,
        onCancel = onClose,
        modifier = Modifier.imePadding(),
        scope = if (existing == null) "作用于：新建文字片段（放在当前位置）" else "作用于：当前文字片段「${existing.name.take(16)}」",
    ) {
        BasicTextField(
            value = content,
            onValueChange = { content = it; emptyError = false },
            textStyle = ConcatType.title.copy(color = ConcatColors.fg),
            cursorBrush = SolidColor(ConcatColors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            decorationBox = { field ->
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.md)).background(ConcatColors.controlWell)
                        .border(1.dp, if (emptyError) ConcatColors.danger else ConcatColors.lineStrong, RoundedCornerShape(Radii.md))
                        .padding(horizontal = Spacing.md, vertical = 10.dp),
                ) {
                    if (content.isEmpty()) Text("输入文字", style = ConcatType.title, color = ConcatColors.fgDim)
                    field()
                }
            },
        )
        if (emptyError) {
            Text(
                "请输入文字内容后再保存。",
                style = ConcatType.caption,
                color = ConcatColors.danger,
                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
        }
        SectionLabel("花字预设")
        TextPresetRow(style) { preset ->
            put { applyTextStylePreset(it, preset) }
        }
        SectionLabel("字体")
        GhostButton("字体：${style.optString("fontFamily").ifBlank { "默认" }}", onClick = { pickingFont = true }, modifier = Modifier.fillMaxWidth())
        if (pickingFont) {
            FontPickerDialog(
                families = families,
                selected = style.optString("fontFamily"),
                onPick = { family ->
                    pickingFont = false
                    put { it.put("fontFamily", family) }
                },
                onDismiss = { pickingFont = false },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ChoiceChip("常规", selected = weight < 600, onClick = { put { it.put("fontWeight", 400.0) } })
            ChoiceChip("粗体", selected = weight >= 600 && weight < 800, onClick = { put { it.put("fontWeight", 700.0) } })
            ChoiceChip("特粗", selected = weight >= 800, onClick = { put { it.put("fontWeight", 900.0) } })
            ChoiceChip("斜体", selected = italic, onClick = { put { it.put("italic", !italic) } })
        }
        ValueSlider("大小", size, 0.03f..0.2f, { "${(it * 100).toInt()}%" }, onChange = { size = it }, onDone = { pushPreview(style, size, line) })
        SectionLabel("颜色")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (hex in TEXT_COLOURS) {
                val picked = hex.equals(colour, ignoreCase = true)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { put { it.put("color", hex) } }
                        .semantics {
                            contentDescription = colourName(hex)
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
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ChoiceChip("无", selected = strokeWidth <= 0.0005f, onClick = { put { it.put("strokeWidth", 0.0) } })
            ChoiceChip("细", selected = strokeWidth in 0.0006f..0.006f, onClick = {
                put {
                    it.put("strokeWidth", 0.004)
                    it.put("strokeColor", "#000000")
                }
            })
            ChoiceChip("粗", selected = strokeWidth > 0.006f, onClick = {
                put {
                    it.put("strokeWidth", 0.008)
                    it.put("strokeColor", "#000000")
                }
            })
        }
        SectionLabel("阴影与底板")
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ChoiceChip("阴影", selected = style.optBoolean("shadow"), onClick = { put { it.put("shadow", !it.optBoolean("shadow")) } })
            ChoiceChip("无底板", selected = style.optString("background").isBlank(), onClick = { put { it.put("background", "") } })
            ChoiceChip("黑底", selected = style.optString("background").startsWith("#000000"), onClick = {
                put {
                    it.put("background", "#000000aa")
                    it.put("backgroundRadius", 0.02)
                    it.put("backgroundPaddingX", 0.02)
                    it.put("backgroundPaddingY", 0.01)
                }
            })
        }
        SectionLabel("对齐")
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ChoiceChip("左", selected = align == "left", onClick = { put { it.put("align", "left") } })
            ChoiceChip("中", selected = align == "center", onClick = { put { it.put("align", "center") } })
            ChoiceChip("右", selected = align == "right", onClick = { put { it.put("align", "right") } })
        }
        ValueSlider("行距", line, 0.8f..2.0f, { "%.1f".format(it) }, onChange = { line = it }, onDone = { pushPreview(style, size, line) })
        if (existing != null) {
            GhostButton("局部样式", onClick = { runsOpen = true }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (runsOpen && existing != null) {
        CaptionRunDialog(
            content = content,
            existingRuns = style.optJSONArray("runs"),
            title = "局部样式",
            onApply = { runs ->
                put { it.put("runs", runs) }
                runsOpen = false
            },
            onDismiss = { runsOpen = false },
        )
    }
}

/**
 * Effects, filters or transitions as a row of tiles over the clip:
 * "无" first, a tap applies, and the newest of this shelf's links
 * gets its strength slider beneath. "全部" opens the full catalogue sheet
 * with search, categories and every knob.
 */
@Composable
fun PackagePanel(
    shelf: Shelf,
    catalogue: CatalogueViewModel,
    editor: EditorViewModel,
    onMore: () -> Unit,
    onClose: () -> Unit,
    title: String = shelf.title,
    /** The panel shows the clip's applied links, each with its knobs and a remove. */
    showApplied: Boolean = false,
    /** How far a tap on a tile reaches; null keeps it to the one clip. */
    scope: ApplyScope? = null,
    leading: @Composable ColumnScope.() -> Unit = {},
) {
    val state by catalogue.ui.collectAsStateWithLifecycle()
    val editorUi by editor.ui.collectAsStateWithLifecycle()
    val clip = editorUi.view?.clip(editorUi.selected)
    val kinds = shelf.kinds(clip)
    LaunchedEffect(Unit) { catalogue.load() }
    val filterIds = remember(state.packages) {
        state.packages.filter { it.kind == "filter" && it.id !in DEDICATED_PANEL_PACKAGE_IDS }.map { it.id }.toSet()
    }
    val offered = state.packages.filter { it.kind in kinds && it.id !in DEDICATED_PANEL_PACKAGE_IDS }
    // The chain's links this shelf owns, as (field, index, link).
    val links = clip?.let { c ->
        buildList {
            if ("audio" in kinds) c.filters.forEachIndexed { i, link -> add(Triple("filters", i, link)) }
            c.videoEffects.forEachIndexed { i, link ->
                val kind = catalogue.find(link.id)?.kind
                if (c.kind == ClipKind.Transition || kind in kinds || (kind == null && "effect" in kinds)) add(Triple("videoEffects", i, link))
            }
        }
    }.orEmpty()
    val applied = links.map { it.third.id }.toSet()

    var category by remember(shelf) { mutableStateOf<String?>(null) }
    val categories = remember(offered) { offered.map { it.category }.distinct().sorted() }
    val shownOffered = remember(offered, category) {
        if (category == null) offered else offered.filter { it.category == category }
    }
    LaunchedEffect(shelf, categories) {
        if (category != null && category !in categories) category = null
    }
    ToolPanel(
        title,
        onClose = onClose,
        actions = { GhostButton("全部", onMore, icon = ConcatIcons.Search, height = 32.dp, modifier = Modifier.padding(end = Spacing.sm)) },
        padding = androidx.compose.foundation.layout.PaddingValues(vertical = Spacing.xs),
        // The applied chain is a list of its own: one scroll, not one inside another.
        scroll = !showApplied,
    ) {
        leading()
        if (showApplied) {
            AdjustChain(clip, listOf("effect", "filter", "audio", "transition"), catalogue, editor, fill = true)
            return@ToolPanel
        }
        if (categories.size > 1) {
            Box(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                ChoiceChips(listOf<String?>(null) + categories, category, { it?.let(::zhCategory) ?: "全部" }) { category = it }
            }
        }
        when {
            !state.loaded -> PanelLabel("加载中…", Modifier.padding(horizontal = Spacing.lg))
            state.error != null -> PanelLabel(state.error ?: "", Modifier.padding(horizontal = Spacing.lg))
            clip == null && shelf != Shelf.Transitions -> PanelLabel("先选中一个片段再应用。", Modifier.padding(horizontal = Spacing.lg))
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Spacing.lg),
        ) {
            if (shelf != Shelf.Transitions) {
                val activeScope = scope ?: ApplyScope.Clip
                val removableLinks = links.filter { it.third.id !in DEDICATED_PANEL_PACKAGE_IDS }
                val removableIds = (offered.map { it.id } + removableLinks.map { it.third.id }).toSet()
                item(key = "none") {
                    PackageTileSmall(
                        name = "无",
                        tint = null,
                        selected = removableLinks.isEmpty(),
                        enabled = clip != null && (removableLinks.isNotEmpty() || activeScope != ApplyScope.Clip),
                    ) {
                        clip?.let { c ->
                            editor.removeLinksScoped(activeScope, c.id, kinds, removableIds, shelf.title)
                        }
                    }
                }
            }
            items(shownOffered, key = { it.id }) { pkg ->
                PackageTileSmall(
                    name = zhPackageName(pkg.id, pkg.name),
                    packageId = pkg.id,
                    tint = tileColour(pkg),
                    selected = pkg.id in applied,
                    enabled = clip != null || shelf == Shelf.Transitions,
                ) {
                    editor.applyPackage(
                        pkg.kind,
                        pkg.id,
                        zhPackageName(pkg.id, pkg.name),
                        scope ?: ApplyScope.Clip,
                        replaceFilterIds = if (pkg.kind == "filter") filterIds else emptySet(),
                    )
                }
            }
        }
        // The newest link's strength, live as the finger moves.
        val newest = links.maxByOrNull { if (it.first == "videoEffects") 1000 + it.second else it.second }
        val pkg = newest?.let { catalogue.find(it.third.id) }
        val knob = pkg?.params?.firstOrNull { it.key == pkg.intensity } ?: pkg?.params?.firstOrNull { it.type == "float" || it.type == "int" }
        if (clip != null && newest != null && pkg != null && knob != null) {
            LinkStrength(clip, newest.first, newest.second, newest.third, pkg, knob, editor, scope ?: ApplyScope.Clip)
        }
    }
}

/**
 * The one effects entry: filters and effects share a panel, chosen by a row
 * of two chips. The thin shelves stay one tap deep; the full catalogue is a
 * deliberate 全部 that leaves the dock rather than stacking over it.
 */
@Composable
fun EffectsPanel(
    catalogue: CatalogueViewModel,
    editor: EditorViewModel,
    onMore: (Shelf, ApplyScope) -> Unit,
    onClose: () -> Unit,
) {
    var tab by remember { mutableStateOf(EffectsTab.Effects) }
    var scope by remember { mutableStateOf(ApplyScope.Clip) }
    val editorUi by editor.ui.collectAsStateWithLifecycle()
    val clip = editorUi.view?.clip(editorUi.selected)
    // Sound has no picture to filter: no cost in showing an empty tab.
    val tabs = if (clip?.kind == ClipKind.Audio) {
        listOf(EffectsTab.Effects, EffectsTab.Applied)
    } else {
        EffectsTab.entries.toList()
    }
    if (tab !in tabs) tab = EffectsTab.Effects
    val count = clip?.let { it.filters.size + it.videoEffects.size } ?: 0
    val shelf = if (tab == EffectsTab.Filters) Shelf.Filters else Shelf.Effects
    PackagePanel(
        shelf,
        catalogue,
        editor,
        onMore = { onMore(shelf, scope) },
        onClose = onClose,
        title = "效果与滤镜",
        showApplied = tab == EffectsTab.Applied,
        scope = if (tab == EffectsTab.Applied) null else scope,
        leading = {
            Box(Modifier.padding(horizontal = Spacing.lg)) {
                SegmentedControl(
                    options = tabs,
                    selected = tab,
                    label = {
                        when (it) {
                            EffectsTab.Effects -> "特效"
                            EffectsTab.Filters -> "滤镜"
                            EffectsTab.Applied -> "已加效果（$count）"
                        }
                    },
                    onSelect = { tab = it },
                )
            }
            if (tab != EffectsTab.Applied && clip != null) {
                Box(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                    ScopePicker(scope) { scope = it }
                }
            }
        },
    )
}

private enum class EffectsTab { Effects, Filters, Applied }

@Composable
private fun LinkStrength(
    clip: Clip,
    field: String,
    index: Int,
    link: AppliedEffect,
    pkg: PackageInfo,
    knob: app.concat.editor.api.ParamInfo,
    editor: EditorViewModel,
    scope: ApplyScope = ApplyScope.Clip,
) {
    var value by remember(clip.id, field, index, link.id, link.params[knob.key]) { mutableFloatStateOf((link.params[knob.key] ?: knob.default).toFloat()) }
    val low = knob.min.toFloat()
    val high = knob.max.toFloat().coerceAtLeast(low + 1e-3f)
    fun commit() {
        val next = value.toDouble()
        if (clip.kind == ClipKind.Transition) {
            val params = JSONObject()
            link.params.forEach { (key, was) -> params.put(key, was) }
            params.put(knob.key, next)
            editor.setTransitionParams(clip.id, params)
        } else if (scope != ApplyScope.Clip) {
            editor.setLinkParamScoped(scope, clip.id, field, link.id, knob.key, next)
        } else {
            editor.setLink(clip.id, field, index, link.withParam(knob.key, next))
        }
    }
    Column(Modifier.padding(horizontal = Spacing.lg)) {
        ValueSlider(
            // The effect's name says what its strength is; another knob is named after it.
            if (knob.key == pkg.intensity) zhPackageName(pkg.id, pkg.name) else "${zhPackageName(pkg.id, pkg.name)} ${zhLabel(knob.label)}",
            value,
            low..high,
            { if (knob.type == "int" || knob.step >= 1) "%.0f%s".format(it, knob.unit) else "%.2f%s".format(it, knob.unit) },
            onChange = { value = it },
            onDone = ::commit,
        )
    }
}

private fun tileColour(pkg: PackageInfo): Brush {
    val hue = (pkg.id.hashCode() and 0xff) * 360f / 256f
    return Brush.linearGradient(listOf(Color.hsv(hue, 0.5f, 0.7f), Color.hsv((hue + 40f) % 360f, 0.65f, 0.3f)))
}

@Composable
private fun PackageTileSmall(
    name: String,
    tint: Brush?,
    selected: Boolean,
    enabled: Boolean,
    packageId: String? = null,
    onClick: () -> Unit,
) {
    val card = rememberPackageCard(packageId)
    Column(
        Modifier.width(64.dp)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics {
                contentDescription = name
                if (selected) stateDescription = "已选"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val shape = RoundedCornerShape(Radii.md)
        Box(
            Modifier.size(64.dp).clip(shape)
                .then(if (tint != null) Modifier.background(tint) else Modifier.background(ConcatColors.raised))
                .border(if (selected) 2.dp else 0.dp, if (selected) ConcatColors.accent else Color.Transparent, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (card != null) {
                Image(
                    bitmap = card,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(if (enabled) 1f else 0.45f),
                )
            }
            if (tint == null) {
                ConcatIcon(ConcatIcons.EyeOff, tint = ConcatColors.fgMuted, size = 22.dp)
            } else if (selected) {
                Box(
                    Modifier
                        .align(if (card != null) Alignment.TopEnd else Alignment.Center)
                        .padding(if (card != null) 4.dp else 0.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(ConcatColors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    ConcatIcon(ConcatIcons.Check, tint = ConcatColors.onAccent, size = 13.dp)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            name,
            style = ConcatType.caption,
            color = if (selected) ConcatColors.accent else if (enabled) ConcatColors.fg else ConcatColors.fgDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** The frame's shapes. */
enum class AspectChoice(val label: String, val width: Int, val height: Int) {
    Portrait("9:16", 1080, 1920),
    Landscape("16:9", 1920, 1080),
    Square("1:1", 1080, 1080),
    Feed("4:5", 1080, 1350),
    Classic("3:4", 1080, 1440),
    Cinema("21:9", 2520, 1080),
}

@Composable
fun AspectPanel(view: ProjectView, onPick: (AspectChoice) -> Unit, onClose: () -> Unit) {
    ToolPanel("画布比例", onClose = onClose, scope = "作用于：全片画布（当前 ${view.width}×${view.height}）") {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            for (choice in AspectChoice.entries) {
                val picked = view.width * choice.height == view.height * choice.width
                Column(
                    Modifier.clip(RoundedCornerShape(Radii.md))
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { onPick(choice) }
                        .semantics {
                            contentDescription = "${choice.label}，${choice.width}×${choice.height}"
                            if (picked) stateDescription = "已选"
                        }
                        .padding(Spacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val tall = 44.dp
                    val ratio = choice.width.toFloat() / choice.height
                    val w = if (ratio >= 1) tall else tall * ratio
                    val h = if (ratio >= 1) tall / ratio else tall
                    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(w, h).clip(RoundedCornerShape(4.dp))
                                .border(2.dp, if (picked) ConcatColors.accent else ConcatColors.fgMuted, RoundedCornerShape(4.dp)),
                        )
                    }
                    Text(choice.label, style = ConcatType.caption, color = if (picked) ConcatColors.accent else ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {})
                }
            }
        }
    }
}

private val BACKGROUNDS = listOf("#000000", "#ffffff", "#1e1e22", "#cbf53f", "#ff375f", "#0a84ff", "#ffd60a", "#bf5af2")

@Composable
fun BackgroundPanel(current: JSONObject?, onPick: (JSONObject) -> Unit, onPicture: (android.net.Uri?) -> Unit, onClose: () -> Unit) {
    val kind = current?.optString("kind").orEmpty()
    var blur by remember(current?.toString()) { mutableFloatStateOf((current?.optDouble("amount", 0.6) ?: 0.6).toFloat()) }
    var customOpen by remember { mutableStateOf(false) }
    val pickPicture = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onPicture(uri) }
    ToolPanel("画布背景", onClose = onClose, scope = "全片最底层") {
        PanelLabel("画面没铺满时露出它。")
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ChoiceChip("无", selected = kind == "none" || kind.isBlank(), onClick = { onPick(JSONObject().put("kind", "none")) })
            ChoiceChip("模糊", selected = kind == "blur", onClick = {
                onPick(JSONObject().put("kind", "blur").put("amount", blur.toDouble()))
            })
            ChoiceChip("图片", selected = kind == "image", onClick = {
                pickPicture.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
        }
        if (kind == "blur") {
            ValueSlider("模糊强度", blur, 0f..1f, { "${(it * 100).toInt()}%" }, onChange = { blur = it }, onDone = {
                onPick(JSONObject().put("kind", "blur").put("amount", blur.toDouble()))
            })
        }
        SectionLabel("颜色")
        val pickedColour = current?.optString("color").orEmpty()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (colour in BACKGROUNDS) {
                val picked = kind == "color" && colour.equals(pickedColour, ignoreCase = true)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(Radii.sm))
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { onPick(JSONObject().put("kind", "color").put("color", colour)) }
                        .semantics {
                            contentDescription = "背景色：${colourName(colour)}"
                            if (picked) stateDescription = "已选"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(Radii.sm))
                            .background(colourOf(colour))
                            .border(if (picked) 2.dp else 1.dp, if (picked) ConcatColors.accent else ConcatColors.lineStrong, RoundedCornerShape(Radii.sm)),
                    )
                }
            }
        }
        GhostButton(
            if (kind == "color" && pickedColour.isNotBlank() && BACKGROUNDS.none { it.equals(pickedColour, ignoreCase = true) }) {
                "自定义颜色（当前 $pickedColour）"
            } else {
                "自定义颜色 #RRGGBB"
            },
            onClick = { customOpen = true },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (customOpen) {
        CustomColorDialog(
            title = "自定义画布背景色",
            confirmLabel = "应用颜色",
            initial = if (kind == "color") current?.optString("color").orEmpty() else "",
            onConfirm = { value ->
                customOpen = false
                onPick(JSONObject().put("kind", "color").put("color", value))
            },
            onDismiss = { customOpen = false },
        )
    }
}

/** Shared single-field hex colour dialog complying with UI_CONSTITUTION P1-7 & S-07. */
@Composable
internal fun CustomColorDialog(
    title: String,
    confirmLabel: String,
    initial: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var hex by remember { mutableStateOf(initial) }
    var submittedInvalid by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val normalized = remember(hex) {
        val raw = Presets.normalizeHex(hex)
        if (raw.isNotEmpty() && !raw.startsWith('#')) "#$raw" else raw
    }
    val valid = Regex("^#[0-9a-fA-F]{6}$").matches(normalized)
    fun submitHex() {
        if (valid) onConfirm(normalized) else submittedInvalid = true
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.dialogSurface,
        title = { Text(title, style = ConcatType.title, color = ConcatColors.fgHot) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                androidx.compose.material3.OutlinedTextField(
                    value = hex,
                    onValueChange = {
                        hex = Presets.normalizeHex(it)
                        submittedInvalid = false
                    },
                    singleLine = true,
                    isError = (hex.isNotEmpty() && !valid) || submittedInvalid,
                    label = { Text("6 位十六进制色值，如 #1A2B3C") },
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submitHex() }),
                    modifier = Modifier.focusRequester(focus),
                )
                if ((hex.isNotEmpty() && !valid) || submittedInvalid) {
                    Text(
                        "请输入 6 位十六进制色值，如 #1A2B3C（可省略 #）。",
                        style = ConcatType.caption,
                        color = ConcatColors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                if (valid) onConfirm(normalized) else submittedInvalid = true
            }) { Text(confirmLabel) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
