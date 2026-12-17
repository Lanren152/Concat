// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.api.ModelInfo
import app.concat.editor.models.ModelDownload
import app.concat.editor.models.sizeLabel
import app.concat.editor.ui.components.OptionRow
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType

@Composable
fun SheetTitle(text: String) = Text(text, style = ConcatType.heading, color = ConcatColors.fgHot)

@Composable
fun SectionLabel(text: String) = Text(
    text,
    style = ConcatType.sectionTitle,
    color = ConcatColors.fgMuted,
    modifier = Modifier.semantics { heading() },
)

/** One choice of a few: the same compact row every other option uses. */
@Composable
fun <T> ChoiceChips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    OptionRow(options = options, selected = selected, label = label, onSelect = onSelect)
}

/**
 * What a model row says under the model's name: what it is for, then its
 * size and whether it hears English alone, each on a line of its own.
 */
@Composable
fun ModelFacts(model: ModelInfo, modifier: Modifier = Modifier) {
    model.localBlurb.ifBlank { null }?.let { Text(it, style = ConcatType.caption, color = ConcatColors.fgMuted, modifier = modifier) }
    Text(sizeLabel(model.sizeBytes).replaceFirstChar { it.uppercase() }, style = ConcatType.caption, color = ConcatColors.fgMuted, modifier = modifier)
    if (model.englishOnly) Text("仅英文", style = ConcatType.caption, color = ConcatColors.fgMuted, modifier = modifier)
}

/**
 * The models of one kind in one row of small chips: a downloaded model is
 * picked where it stands, one not downloaded starts its download, and a
 * download's progress runs along the chip's foot.
 */
@Composable
fun ModelPicker(
    models: List<ModelInfo>,
    selected: String?,
    downloads: Map<String, ModelDownload>,
    onSelect: (ModelInfo) -> Unit,
    onDownload: (ModelInfo) -> Unit,
    /** Bundled models are never downloaded: while they unpack, say so instead of offering one. */
    preparing: Set<String> = emptySet(),
) {
    if (models.isEmpty()) {
        SectionLabel("没有可用的模型。")
        return
    }
    OptionRow(
        options = models,
        selected = models.firstOrNull { it.id == selected },
        label = { it.localLabel },
        onSelect = { model -> if (model.downloaded) onSelect(model) else onDownload(model) },
        progress = { downloads[it.id]?.fraction },
        status = { model ->
            val downloading = downloads[model.id]
            when {
                downloading != null ->
                    if (downloading.unpacking) "解压中" else "下载中 ${(downloading.fraction * 100).toInt()}%"
                model.id in preparing -> "准备中"
                model.downloaded -> "已装"
                else -> "未下载，${sizeLabel(model.sizeBytes)}，点按下载"
            }
        },
    )
}

/** A job's progress: what it is doing and how far. */
@Composable
fun JobProgress(stage: String, fraction: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (fraction > 0f) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).clearAndSetSemantics {},
                color = ConcatColors.accent,
                trackColor = ConcatColors.controlFill,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).clearAndSetSemantics {},
                color = ConcatColors.accent,
                trackColor = ConcatColors.controlFill,
            )
        }
        SectionLabel(if (fraction > 0f) "${stage.replaceFirstChar { it.uppercase() }} ${(fraction * 100).toInt()}%" else stage.replaceFirstChar { it.uppercase() })
    }
}
