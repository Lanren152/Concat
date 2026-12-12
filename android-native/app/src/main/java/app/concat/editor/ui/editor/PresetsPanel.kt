// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.concat.editor.presets.Preset
import app.concat.editor.presets.Presets
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.PanelLabel
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing

/**
 * The built-in materials: plain colours, the television test cards with
 * their sounds, and the sounds on their own. Picking one puts it in the
 * timeline at the playhead; the panel stays open for the next one.
 */
@Composable
fun PresetsPanel(
    onPicture: (Preset) -> Unit,
    onSolid: (String) -> Unit,
    onSound: (Preset) -> Unit,
    onClose: () -> Unit,
) {
    var hex by remember { mutableStateOf("") }
    val hexOk = Regex("^#?[0-9a-fA-F]{6}$").matches(hex)
    ToolPanel(
        "内置素材",
        onClose = onClose,
        scope = "作用于：画面接在当前位置，后面的片段顺延；声音放在当前位置的音频轨",
    ) {
        SectionLabel("纯色画面")
        PanelLabel("按工程画布尺寸生成一张图，时长 5 秒起，可拉长。")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            for (solid in Presets.solids) {
                ChoiceChip(solid.title, selected = false, onClick = { onSolid(solid.hex) })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = hex,
                onValueChange = { hex = Presets.normalizeHex(it) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("任意颜色 #RRGGBB") },
            )
            ChoiceChip("放入", selected = false, enabled = hexOk, onClick = { onSolid(hex) }, action = true)
        }
        SectionLabel("电视")
        for (preset in Presets.televisions) PresetRow(preset) { onPicture(preset) }
        SectionLabel("音效")
        for (preset in Presets.sounds) PresetRow(preset) { onSound(preset) }
        PanelLabel("测试卡与雪花是 6 秒循环，要更长就复制片段接着铺。")
    }
}

/** One material: its name and what it is, the whole row one button. */
@Composable
private fun PresetRow(preset: Preset, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radii.sm)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(shape)
            .background(ConcatColors.raised)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${preset.title}。${preset.note}" }
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(preset.title, style = ConcatType.label, color = ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {})
            Text(
                preset.note,
                style = ConcatType.caption,
                color = ConcatColors.fgMuted,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}
