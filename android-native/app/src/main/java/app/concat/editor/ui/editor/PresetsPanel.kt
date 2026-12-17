// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.concat.editor.ui.components.GhostButton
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresetsPanel(
    onPicture: (Preset) -> Unit,
    onSolid: (String) -> Unit,
    onSound: (Preset) -> Unit,
    onClose: () -> Unit,
) {
    var customOpen by remember { mutableStateOf(false) }
    ToolPanel(
        "内置素材",
        onClose = onClose,
        scope = "作用于：画面接在当前位置，后面的片段顺延；声音放在当前位置的音频轨",
    ) {
        SectionLabel("纯色画面")
        PanelLabel("时长 5 秒起，放进后可拉长。")
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            for (solid in Presets.solids) {
                ChoiceChip(solid.title, selected = false, onClick = { onSolid(solid.hex) })
            }
        }
        GhostButton(
            "自定义纯色画面 #RRGGBB",
            onClick = { customOpen = true },
            modifier = Modifier.fillMaxWidth(),
        )
        SectionLabel("电视")
        for (preset in Presets.televisions) PresetRow(preset) { onPicture(preset) }
        SectionLabel("音效")
        for (preset in Presets.sounds) PresetRow(preset) { onSound(preset) }
        PanelLabel("6 秒循环，可复制接长。")
    }
    if (customOpen) {
        CustomColorDialog(
            title = "自定义纯色画面",
            confirmLabel = "放入时间轴",
            onConfirm = { hex ->
                customOpen = false
                onSolid(hex)
            },
            onDismiss = { customOpen = false },
        )
    }
}

/** One material: its name and what it is, the whole row one button. */
@Composable
private fun PresetRow(preset: Preset, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radii.md)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(vertical = 2.dp)
            .clip(shape)
            .background(ConcatColors.controlWell)
            .border(1.dp, ConcatColors.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${preset.title}。${preset.note}" }
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(preset.title, style = ConcatType.label, color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {})
            Text(
                preset.note,
                style = ConcatType.caption,
                color = ConcatColors.fgMuted,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}
