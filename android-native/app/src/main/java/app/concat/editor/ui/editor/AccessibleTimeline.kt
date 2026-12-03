// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ProjectView
import app.concat.editor.api.Track
import app.concat.editor.ui.shortTimecode
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing

/**
 * The timeline as a list, for a screen reader: the playhead as a slider,
 * then each track's clips as items to step through, then the operations
 * on the selected clip (move, change track, trim). The picture timeline
 * stays for sighted use; this replaces it when it is switched on.
 */
@Composable
fun AccessibleTimeline(
    view: ProjectView,
    position: Double,
    selected: String?,
    onScrub: (Double) -> Unit,
    onSelect: (String?) -> Unit,
    onMove: (clipId: String, start: Double, target: LaneTarget) -> Unit,
    onTrim: (clipId: String, edge: String, delta: Double) -> Unit,
    onAddMedia: () -> Unit,
    onCover: () -> Unit,
    onTrackVisible: (trackId: String, visible: Boolean) -> Unit,
    onTrackMuted: (trackId: String, muted: Boolean) -> Unit,
    onTransition: (clipId: String) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onVolume: () -> Unit,
    onSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = view.duration.coerceAtLeast(0.1)
    val selectedClip = view.clip(selected)
    Column(modifier.fillMaxSize().background(ConcatColors.page).padding(horizontal = Spacing.md)) {
        Row(
            Modifier.fillMaxWidth().padding(top = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            TrackToggle("添加媒体", onAddMedia)
            TrackToggle("项目封面", onCover)
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("播放位置", style = ConcatType.label, color = ConcatColors.fgMuted)
            Spacer(Modifier.width(Spacing.sm))
            Slider(
                value = position.toFloat().coerceIn(0f, total.toFloat()),
                onValueChange = { onScrub(it.toDouble()) },
                valueRange = 0f..total.toFloat(),
                modifier = Modifier.weight(1f).semantics { contentDescription = "播放位置" },
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                "${shortTimecode(position)} / ${shortTimecode(view.duration)}",
                style = ConcatType.timecode,
                color = ConcatColors.accent,
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            view.tracks.forEach { track ->
                val clips = view.clips.filter { it.trackId == track.id }
                item(key = "track-${track.id}") {
                    val hasPicture = clips.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image }
                    val hasSound = clips.any { it.kind.hasSound }
                    Row(
                        Modifier.fillMaxWidth().padding(top = Spacing.sm, bottom = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            trackTitle(track, clips),
                            style = ConcatType.title,
                            color = ConcatColors.fg,
                            modifier = Modifier.weight(1f).semantics { contentDescription = trackState(track, clips) },
                        )
                        if (hasPicture) TrackToggle(if (track.visible) "隐藏" else "显示") { onTrackVisible(track.id, !track.visible) }
                        if (hasSound) TrackToggle(if (track.muted) "取消静音" else "静音") { onTrackMuted(track.id, !track.muted) }
                    }
                }
                if (clips.isEmpty()) {
                    item(key = "empty-${track.id}") {
                        Text(
                            "空",
                            style = ConcatType.caption,
                            color = ConcatColors.fgDim,
                            modifier = Modifier.padding(start = Spacing.md, bottom = Spacing.xs),
                        )
                    }
                }
                items(clips, key = { it.id }) { clip ->
                    ClipRow(clip, clip.id == selected) { onSelect(clip.id) }
                }
            }
        }
        selectedClip?.let { clip ->
            ClipActions(clip, view, onMove, onTrim, onTransition, onDelete, onDuplicate, onVolume, onSpeed, onCover)
        }
    }
}

@Composable
private fun ClipRow(clip: Clip, isSelected: Boolean, onClick: () -> Unit) {
    val description = describe(clip)
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(Radii.sm))
            .background(if (isSelected) ConcatColors.accentSoft else ConcatColors.raised)
            .selectable(selected = isSelected, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            description,
            style = ConcatType.body,
            color = ConcatColors.fg,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ClipActions(
    clip: Clip,
    view: ProjectView,
    onMove: (clipId: String, start: Double, target: LaneTarget) -> Unit,
    onTrim: (clipId: String, edge: String, delta: Double) -> Unit,
    onTransition: (clipId: String) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onVolume: () -> Unit,
    onSpeed: () -> Unit,
    onCover: () -> Unit,
) {
    val stepOptions = listOf(0.1, 0.5, 1.0)
    var step by remember { mutableStateOf(0.5) }
    var expanded by remember { mutableStateOf(false) }
    val index = view.tracks.indexOfFirst { it.id == clip.trackId }
    val above = view.tracks.getOrNull(index + 1)
    val below = view.tracks.getOrNull(index - 1)
    fun moveTo(track: Track?) = track?.let { onMove(clip.id, clip.start, LaneTarget.Existing(it.id)) }
    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = Spacing.sm)
            .clip(RoundedCornerShape(Radii.md))
            .background(ConcatColors.launchPanel)
            .height(if (expanded) 320.dp else 220.dp)
            .verticalScroll(rememberScrollState())
            .padding(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("片段操作", style = ConcatType.caption, color = ConcatColors.fgMuted, modifier = Modifier.weight(1f))
            TrackToggle(if (expanded) "收起" else "更多") { expanded = !expanded }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("步长", style = ConcatType.caption, color = ConcatColors.fgMuted)
            for (option in stepOptions) {
                FilterChip(
                    selected = step == option,
                    onClick = { step = option },
                    label = { Text("${option} 秒") },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton("前移", Modifier.weight(1f)) {
                onMove(clip.id, clip.start + step, LaneTarget.Existing(clip.trackId))
            }
            ActionButton("后移", Modifier.weight(1f)) {
                onMove(clip.id, (clip.start - step).coerceAtLeast(0.0), LaneTarget.Existing(clip.trackId))
            }
            ActionButton("上一轨", Modifier.weight(1f), enabled = above != null) { moveTo(above) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton("下一轨", Modifier.weight(1f), enabled = below != null) { moveTo(below) }
            ActionButton("裁开头", Modifier.weight(1f)) { onTrim(clip.id, "start", step) }
            ActionButton("回补开头", Modifier.weight(1f)) { onTrim(clip.id, "start", -step) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton("裁结尾", Modifier.weight(1f)) { onTrim(clip.id, "end", -step) }
            ActionButton("回补结尾", Modifier.weight(1f)) { onTrim(clip.id, "end", step) }
            ActionButton("转场", Modifier.weight(1f)) { onTransition(clip.id) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton("删除", Modifier.weight(1f)) { onDelete() }
            ActionButton("复制", Modifier.weight(1f)) { onDuplicate() }
            ActionButton(if (expanded) "收起" else "更多", Modifier.weight(1f)) { expanded = !expanded }
        }
        if (expanded) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ActionButton("音量", Modifier.weight(1f)) { onVolume() }
                ActionButton("速度", Modifier.weight(1f)) { onSpeed() }
                ActionButton("封面", Modifier.weight(1f)) { onCover() }
            }
        }
    }
}

@Composable
private fun ActionButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Radii.sm)
    Box(
        modifier.height(36.dp).clip(shape)
            .border(1.dp, if (enabled) ConcatColors.lineStrong else ConcatColors.line, shape)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = ConcatType.caption,
            color = if (enabled) ConcatColors.fg else ConcatColors.fgDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** A track's toggle beside its title: a short label, 44dp tall. */
@Composable
private fun TrackToggle(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(36.dp).clip(RoundedCornerShape(Radii.sm))
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ConcatType.caption, color = ConcatColors.fgMuted, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

private fun trackState(track: Track, clips: List<Clip>): String {
    val parts = mutableListOf(trackTitle(track, clips))
    if (clips.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image }) parts += if (track.visible) "已显示" else "已隐藏"
    if (clips.any { it.kind.hasSound }) parts += if (track.muted) "已静音" else "未静音"
    return parts.joinToString("，")
}

private fun trackTitle(track: Track, clips: List<Clip>): String {
    val kind = clips.firstOrNull()?.kind
    return when {
        track.captions != null -> "字幕轨道"
        kind == ClipKind.Audio || kind == ClipKind.SoundLayer -> "音频轨道"
        kind == ClipKind.Video || kind == ClipKind.Image -> "视频轨道"
        kind == ClipKind.Text -> "文字轨道"
        clips.isEmpty() -> "空轨道"
        else -> "轨道"
    }
}

private fun describe(clip: Clip): String {
    val kind = when (clip.kind) {
        ClipKind.Video -> "视频片段"
        ClipKind.Audio -> "音频片段"
        ClipKind.Image -> "图片"
        ClipKind.Text -> "文字"
        ClipKind.Shape -> "图形"
        ClipKind.Transition -> "转场"
        ClipKind.Layer -> "图层"
        ClipKind.SoundLayer -> "声音图层"
        else -> "片段"
    }
    return buildString {
        append(kind)
        if (clip.name.isNotBlank()) append("，${clip.name}")
        append("，从 ${shortTimecode(clip.start)} 到 ${shortTimecode(clip.end)}")
        append("，时长 ${shortTimecode(clip.duration)}")
        if (clip.muted) append("，已静音")
    }
}
