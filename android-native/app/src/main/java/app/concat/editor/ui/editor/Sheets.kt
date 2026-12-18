// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.concat.editor.api.Clip
import app.concat.editor.export.EXPORT_PRESETS
import app.concat.editor.export.ExportOptions
import app.concat.editor.export.ExportState
import app.concat.editor.export.PLATFORM_EXPORT_SCENES
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.ConcatBottomSheet
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.SettingSwitchRow
import app.concat.editor.ui.shortTimecode
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

/** Presets, then progress and Cancel, then Share: the export from start to end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(model: EditorViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state by model.exports.state.collectAsStateWithLifecycle()
    val editorUi by model.ui.collectAsStateWithLifecycle()
    val view = editorUi.view
    var preset by remember {
        mutableStateOf(EXPORT_PRESETS.getOrElse(app.concat.editor.EditorPrefs.exportPresetIndex(context)) { EXPORT_PRESETS[2] })
    }
    var audioOnly by remember { mutableStateOf(app.concat.editor.EditorPrefs.exportAudioOnly(context)) }
    var codec by remember { mutableStateOf(app.concat.editor.EditorPrefs.exportCodec(context)) }
    var fps by remember { mutableStateOf(app.concat.editor.EditorPrefs.exportFps(context)) }
    var tenBit by remember { mutableStateOf(false) }
    var fullRange by remember { mutableStateOf(false) }
    var hdr by remember { mutableStateOf(true) }
    val hdrProject = view?.hdr == true
    val outSize = remember(view?.width, view?.height, preset.shortSide) {
        val w = view?.width ?: 1080
        val h = view?.height ?: 1920
        val scale = preset.shortSide.toDouble() / minOf(w, h).coerceAtLeast(1)
        val ow = (Math.round(w * scale / 2) * 2).toInt().coerceAtLeast(2)
        val oh = (Math.round(h * scale / 2) * 2).toInt().coerceAtLeast(2)
        "${ow}×${oh}"
    }
    val summaryLine = if (audioOnly) {
        val dur = view?.duration ?: 0.0
        buildString {
            append("M4A 音频（AAC）")
            if (dur > 0.05) append(" · 时长 ").append(shortTimecode(dur))
        }
    } else {
        buildString {
            append(outSize)
            append(" · ")
            append(if (fps != null) "${fps} fps" else "原帧率")
            append(" · ")
            append(codec.uppercase())
            val dur = view?.duration ?: 0.0
            if (dur > 0.05) append(" · 时长 ").append(shortTimecode(dur))
        }
    }
    val options = ExportOptions(
        codec = codec,
        fps = fps,
        // H.264 on phones means 8-bit; ten bits need HEVC or AV1.
        tenBit = tenBit && codec != "h264",
        colorRange = if (fullRange) "full" else "limited",
        // Only an HDR timeline has anything to keep or tone-map.
        hdr = hdrProject && hdr && codec != "h264",
        audioOnly = audioOnly,
    )
    // The permission reply arrives later; read the sheet as it stands then.
    val nowPreset = rememberUpdatedState(preset)
    val nowOptions = rememberUpdatedState(options)
    // The progress notification needs the permission from API 33; the
    // export runs either way.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.export(nowPreset.value, nowOptions.value)
    }
    fun start() {
        val needs = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needs) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else model.export(preset, options)
    }
    var confirmCancel by remember { mutableStateOf(false) }
    val close = {
        model.exports.dismiss()
        onDismiss()
    }

    val hasNotifyPermission = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    ConcatBottomSheet(
        title = if (audioOnly) "导出音频" else "导出视频",
        scope = if (audioOnly) {
            "作用于：当前项目「${model.ui.value.view?.name.orEmpty()}」，导出到 Music/Concat"
        } else {
            "作用于：当前项目「${model.ui.value.view?.name.orEmpty()}」，导出到 Movies/Concat"
        },
        onDismiss = { if (state !is ExportState.Running) close() else onDismiss() },
        footer = {
            when (val now = state) {
                ExportState.Idle -> {
                    AccentButton(
                        if (audioOnly) "开始导出音频" else "开始导出",
                        onClick = ::start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is ExportState.Running -> {
                    if (!now.finalizing) {
                        GhostButton("取消导出", onClick = { confirmCancel = true }, modifier = Modifier.fillMaxWidth())
                    }
                }
                is ExportState.Done -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        GhostButton("完成", onClick = close, modifier = Modifier.weight(1f))
                        AccentButton(
                            if (now.audioOnly) "分享音频" else "分享",
                            onClick = { context.startActivity(model.exports.shareIntent(now)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is ExportState.Failed -> {
                    AccentButton("返回预设", onClick = { model.exports.dismiss() }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
    ) {
        when (val now = state) {
            ExportState.Idle -> {
                SegmentedControl(
                    options = listOf(false, true),
                    selected = audioOnly,
                    label = { if (it) "仅导出音频 (M4A)" else "导出视频 (MP4)" },
                    onSelect = {
                        audioOnly = it
                        app.concat.editor.EditorPrefs.setExportAudioOnly(context, it)
                    },
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radii.md))
                        .background(ConcatColors.controlWell)
                        .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.md))
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                ) {
                    Text(
                        "输出规格：$summaryLine",
                        style = ConcatType.caption,
                        color = ConcatColors.fgHot,
                    )
                }
                if (!audioOnly) {
                    SectionLabel("常用平台快捷档")
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        for (scene in PLATFORM_EXPORT_SCENES) {
                            val targetPreset = EXPORT_PRESETS[scene.presetIndex]
                            val matched = preset == targetPreset && codec == scene.codec && fps == scene.fps
                            ChoiceChip(
                                text = scene.label,
                                selected = matched,
                                speak = "${scene.label}，${scene.detail}",
                                onClick = {
                                    preset = targetPreset
                                    codec = scene.codec
                                    fps = scene.fps
                                    if (scene.codec == "h264") tenBit = false
                                    app.concat.editor.EditorPrefs.setExportPresetIndex(context, scene.presetIndex)
                                    app.concat.editor.EditorPrefs.setExportCodec(context, scene.codec)
                                    app.concat.editor.EditorPrefs.setExportFps(context, scene.fps)
                                },
                            )
                        }
                    }
                    SectionLabel("分辨率预设")
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        for ((idx, p) in EXPORT_PRESETS.withIndex()) {
                            ChoiceChip(p.label, selected = preset == p, onClick = {
                                preset = p
                                app.concat.editor.EditorPrefs.setExportPresetIndex(context, idx)
                            })
                        }
                    }
                    SectionLabel("视频编码")
                    val codecOptions = listOf("h264" to "H.264", "hevc" to "HEVC", "av1" to "AV1")
                    SegmentedControl(
                        options = codecOptions,
                        selected = codecOptions.firstOrNull { it.first == codec } ?: codecOptions.first(),
                        label = { it.second },
                        onSelect = { (id, _) ->
                            codec = id
                            if (id == "h264") tenBit = false
                            app.concat.editor.EditorPrefs.setExportCodec(context, id)
                        },
                    )
                    SectionLabel("帧率")
                    val fpsOptions = listOf<Pair<Int?, String>>(null to "保持原帧率", 30 to "30 fps", 60 to "60 fps")
                    SegmentedControl(
                        options = fpsOptions,
                        selected = fpsOptions.firstOrNull { it.first == fps } ?: fpsOptions.first(),
                        label = { it.second },
                        onSelect = { (value, _) ->
                            fps = value
                            app.concat.editor.EditorPrefs.setExportFps(context, value)
                        },
                    )
                    SettingSwitchRow(
                        title = "10 位色深",
                        subtitle = if (codec == "h264") "需选 HEVC 或 AV1" else null,
                        checked = tenBit && codec != "h264",
                        enabled = codec != "h264",
                        onToggle = { tenBit = !tenBit },
                    )
                    if (hdrProject) {
                        SettingSwitchRow(
                            title = "HDR 输出",
                            subtitle = when {
                                codec == "h264" -> "需选 HEVC 或 AV1"
                                !hdr -> "按普通画面导出"
                                else -> null
                            },
                            checked = hdr && codec != "h264",
                            enabled = codec != "h264",
                            onToggle = { hdr = !hdr },
                        )
                    }
                    SectionLabel("色彩范围")
                    SegmentedControl(
                        options = listOf(false, true),
                        selected = fullRange,
                        label = { if (it) "全范围 0-255" else "限制范围 16-235" },
                        onSelect = { fullRange = it },
                    )
                }
            }
            is ExportState.Running -> {
                Text("正在导出 ${now.title}", style = ConcatType.heading, color = ConcatColors.fgHot)
                LinearProgressIndicator(
                    progress = { now.fraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).clearAndSetSemantics {},
                    color = ConcatColors.accent,
                    trackColor = ConcatColors.controlFill,
                )
                val tenth = ((now.fraction * 100).toInt() / 10) * 10
                Text(
                    "${(now.fraction * 100).toInt()}% · ${now.stage}",
                    style = ConcatType.timecode,
                    color = ConcatColors.fg,
                    modifier = Modifier.clearAndSetSemantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "已完成 $tenth%，${now.stage}"
                    },
                )
                Text(
                    if (hasNotifyPermission) "离开应用后仍会在后台继续，可在通知栏查看进度。"
                    else "未开启通知权限，离开此弹层后可重新点顶栏「导出」查看进度。",
                    style = ConcatType.caption,
                    color = ConcatColors.fgMuted,
                )
            }
            is ExportState.Done -> {
                Text("已导出完成", style = ConcatType.heading, color = ConcatColors.green)
                Text(now.note ?: "已保存到 Movies/Concat", style = ConcatType.bodySmall, color = ConcatColors.fgMuted)
            }
            is ExportState.Failed -> {
                Text(
                    if (now.cancelled) "导出已取消" else "导出失败",
                    style = ConcatType.heading,
                    color = if (now.cancelled) ConcatColors.fg else ConcatColors.danger,
                )
                if (!now.cancelled) Text(now.message, style = ConcatType.bodySmall, color = ConcatColors.warn)
            }
        }
    }
    if (confirmCancel) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmCancel = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("取消导出", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("当前导出正在进行中，确定要取消吗？") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmCancel = false
                    model.exports.cancel()
                }) { Text("取消导出", color = ConcatColors.danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmCancel = false }) { Text("继续导出") }
            },
        )
    }
}
