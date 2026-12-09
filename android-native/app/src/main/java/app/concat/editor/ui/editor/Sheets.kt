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
import app.concat.editor.ui.Palette

/** Presets, then progress and Cancel, then Share: the export from start to end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(model: EditorViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state by model.exports.state.collectAsStateWithLifecycle()
    var preset by remember { mutableStateOf(EXPORT_PRESETS[1]) }
    var codec by remember { mutableStateOf("h264") }
    var fps by remember { mutableStateOf<Int?>(null) }
    var tenBit by remember { mutableStateOf(false) }
    var fullRange by remember { mutableStateOf(false) }
    val options = ExportOptions(
        codec = codec,
        fps = fps,
        // H.264 on phones means 8-bit; ten bits need HEVC or AV1.
        tenBit = tenBit && codec != "h264",
        colorRange = if (fullRange) "full" else "limited",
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
    val close = {
        model.exports.dismiss()
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = { if (state !is ExportState.Running) close() else onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val now = state) {
                ExportState.Idle -> {
                    Text("导出", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in EXPORT_PRESETS) {
                            FilterChip(selected = option == preset, onClick = { preset = option }, label = { Text(option.label) })
                        }
                    }
                    SectionLabel("编码")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((id, label) in listOf("h264" to "H.264", "hevc" to "HEVC", "av1" to "AV1")) {
                            FilterChip(selected = codec == id, onClick = {
                                codec = id
                                if (id == "h264") tenBit = false
                            }, label = { Text(label) })
                        }
                    }
                    SectionLabel("帧率")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((value, label) in listOf<Pair<Int?, String>>(null to "保持", 30 to "30", 60 to "60")) {
                            FilterChip(selected = fps == value, onClick = { fps = value }, label = { Text(label) })
                        }
                        FilterChip(
                            selected = tenBit,
                            enabled = codec != "h264",
                            onClick = { tenBit = !tenBit },
                            label = { Text(if (codec == "h264") "10 位（选 HEVC/AV1）" else "10 位") },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !fullRange, onClick = { fullRange = false }, label = { Text("限制范围 16-235") })
                        FilterChip(selected = fullRange, onClick = { fullRange = true }, label = { Text("全范围 0-255") })
                    }
                    Text(
                        "${codec.uppercase()}，质量 ${preset.crf}，${preset.preset}" +
                            (fps?.let { "，${it} 帧" } ?: "") +
                            (if (tenBit) "，10 位" else ""),
                        color = Palette.muted,
                        fontSize = 12.sp,
                    )
                    Button(onClick = ::start, modifier = Modifier.fillMaxWidth()) { Text("导出") }
                }
                is ExportState.Running -> {
                    Text("正在导出 ${now.title}", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    LinearProgressIndicator(progress = { now.fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${(now.fraction * 100).toInt()}% - ${now.stage}", color = Palette.muted, fontSize = 12.sp)
                    Text("离开应用后仍会继续。", color = Palette.muted, fontSize = 12.sp)
                    OutlinedButton(onClick = model.exports::cancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
                }
                is ExportState.Done -> {
                    Text("已导出", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(now.note ?: "已保存到 Movies/Concat", color = Palette.muted, fontSize = 12.sp)
                    Button(
                        onClick = { context.startActivity(model.exports.shareIntent(now)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("分享") }
                    OutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("完成") }
                }
                is ExportState.Failed -> {
                    Text(if (now.cancelled) "导出已取消" else "导出失败", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    if (!now.cancelled) Text(now.message, color = Palette.muted, fontSize = 12.sp)
                    Button(onClick = { model.exports.dismiss() }, modifier = Modifier.fillMaxWidth()) { Text("返回预设") }
                }
            }
            Spacer(Modifier.height(8.dp).navigationBarsPadding())
        }
    }
}
