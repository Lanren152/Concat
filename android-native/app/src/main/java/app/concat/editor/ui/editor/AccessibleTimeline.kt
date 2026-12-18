// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.MediaItem
import app.concat.editor.api.ProjectView
import app.concat.editor.api.Track
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.icons.ConcatIcons
import kotlin.math.abs
import kotlin.math.roundToInt
import app.concat.editor.ui.shortTimecode
import app.concat.editor.ui.spokenSeconds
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
    projectPath: String,
    playhead: State<Double>,
    selected: String?,
    onScrub: (Double) -> Unit,
    onSelect: (String?) -> Unit,
    onAddMedia: () -> Unit,
    onAddToMain: () -> Unit,
    onTrackVisible: (trackId: String, visible: Boolean) -> Unit,
    onTrackMuted: (trackId: String, muted: Boolean) -> Unit,
    onSelectAtPlayhead: () -> Unit,
    onSplitClip: (String) -> Unit = {},
    onDeleteClip: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val position by remember(playhead) { derivedStateOf { (playhead.value * 5.0).toInt() / 5.0 } }
    val total = view.duration.coerceAtLeast(0.1)
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("track-names", android.content.Context.MODE_PRIVATE) }
    val aliases = remember {
        mutableStateMapOf<String, String>().apply {
            prefs.all.forEach { (key, value) -> if (key.startsWith("$projectPath=") && value is String) put(key.substringAfter('='), value) }
        }
    }
    var renamingTrack by remember { mutableStateOf<String?>(null) }
    // Which lanes the person has folded shut; the main lane never folds.
    // Kept per project and lane, so reopening the editor shows them again.
    val collapsed = remember(projectPath) {
        mutableStateMapOf<String, Boolean>().apply {
            val prefix = "$projectPath=collapse:"
            prefs.all.forEach { (key, value) ->
                if (key.startsWith(prefix) && value == true) put(key.removePrefix(prefix), true)
            }
        }
    }
    // dp of lane per second: what a clip's width is cut from.
    val pxPerSecond = 8f
    val density = LocalDensity.current
    // Where every lane's strip of the timeline is scrolled to, in
    // pixels from the start of time, so the lanes stay aligned in time.
    val master = remember { MasterStrip() }
    val viewportPx = with(density) {
        (LocalConfiguration.current.screenWidthDp - 48).coerceAtLeast(200).dp.toPx()
    }
    LaunchedEffect(position, pxPerSecond) {
        val at = with(density) { (position * pxPerSecond).toFloat().dp.toPx() }
        if (at < master.px || at > master.px + viewportPx * 0.8f) {
            master.writer = null
            master.px = (at - viewportPx * 0.3f).coerceAtLeast(0f)
        }
    }
    Column(modifier.fillMaxSize().background(ConcatColors.page).padding(horizontal = Spacing.md)) {
        Row(
            Modifier.fillMaxWidth().padding(top = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackToggle("添加素材", onAddMedia)
            TrackToggle("选中预览片段", onSelectAtPlayhead, speak = "选中预览里正在显示的片段")
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ValueSlider(
                "播放位置",
                position.toFloat().coerceIn(0f, total.toFloat()),
                0f..total.toFloat(),
                { "${spokenSeconds(it.toDouble())}，全长 ${spokenSeconds(view.duration)}" },
                onChange = { onScrub(it.toDouble()) },
                stepSize = 0.5f,
                modifier = Modifier.weight(1f),
            )
        }
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
        val ordered = remember(view) {
            val all = view.tracks.map { track -> track to view.clips.filter { it.trackId == track.id }.sortedBy { it.start } }
            // Same order as the canvas: main first, then the others in
            // stored order (bottom first), so a lower row is further in front.
            val screenOrder = all.filter { it.first.id == mainId } + all.filter { it.first.id != mainId }.sortedBy { view.tracks.indexOf(it.first) }
            // Numbers count every lane, shown or not, so a lane keeps its
            // name when the empty ones come and go.
            val counters = mutableMapOf<LaneKind, Int>()
            screenOrder.map { (track, clips) ->
                val kind = laneKindOf(view, track, clips)
                val number = if (kind == LaneKind.Main) 0 else (counters[kind] ?: 0) + 1
                if (kind != LaneKind.Main) counters[kind] = number
                Triple(track, clips, kind to number)
            }
        }
        // The main track always; the others once they hold something.
        val shown = ordered.filter { (track, clips, _) -> track.id == mainId || clips.isNotEmpty() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            for ((track, clips, kindNumber) in shown) {
                val (kind, number) = kindNumber
                val label = aliases[track.id] ?: if (kind == LaneKind.Main) kind.label else "${kind.label} $number"
                val isCollapsed = track.id != mainId && collapsed[track.id] == true
                item(key = "head-${track.id}") {
                    TrackHeader(
                        label = label,
                        state = trackState(label, track, clips),
                        hasPicture = clips.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image },
                        hasSound = clips.any { it.kind.hasSound },
                        visible = track.visible,
                        muted = track.muted,
                        collapsible = track.id != mainId,
                        collapsed = isCollapsed,
                        onCollapse = {
                            val key = "$projectPath=collapse:${track.id}"
                            if (isCollapsed) {
                                collapsed.remove(track.id)
                                prefs.edit().remove(key).apply()
                            } else {
                                // A hidden clip cannot stay picked; let its panels close with it.
                                if (clips.any { it.id == selected }) onSelect(null)
                                collapsed[track.id] = true
                                prefs.edit().putBoolean(key, true).apply()
                            }
                        },
                        onRename = { renamingTrack = track.id },
                        onVisible = { onTrackVisible(track.id, !track.visible) },
                        onMuted = { onTrackMuted(track.id, !track.muted) },
                    )
                }
                // One row a clip, laid across the lane in time in a lazy
                // row: the clips past the screen are what a reader walks
                // to next, and the row scrolls them into view itself.
                if (!isCollapsed) item(key = "strip-${track.id}") {
                    val lane = remember(track.id, clips, pxPerSecond, density) {
                        stripLayout(clips, pxPerSecond, density, track.id == mainId)
                    }
                    val state = rememberLazyListState()
                    // Every lane shows the same stretch of time.
                    LaunchedEffect(master.px, lane) {
                        if (master.writer == track.id) return@LaunchedEffect
                        val current = lane.starts.getOrElse(state.firstVisibleItemIndex) { 0f } +
                            state.firstVisibleItemScrollOffset
                        if (abs(current - master.px) > 1f) {
                            val index = lane.indexFor(master.px)
                            state.scrollToItem(index, (master.px - lane.starts[index]).roundToInt().coerceAtLeast(0))
                        }
                    }
                    LaunchedEffect(state, lane, track.id) {
                        snapshotFlow {
                            Triple(state.isScrollInProgress, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
                        }.collect { (moving, index, offset) ->
                            if (!moving) return@collect
                            val px = lane.starts.getOrElse(index) { 0f } + offset
                            if (abs(px - master.px) > 1f) {
                                master.writer = track.id
                                master.px = px
                            }
                        }
                    }
                    LazyRow(
                        state = state,
                        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(lane.items.size) { index ->
                            when (val item = lane.items[index]) {
                                is LaneItem.Gap -> Spacer(Modifier.width(with(density) { item.px.toDp() }))
                                is LaneItem.Chip -> ClipChip(
                                    view = view,
                                    clip = item.clip,
                                    isSelected = item.clip.id == selected,
                                    atPlayhead = position >= item.clip.start - 0.05 && position < item.clip.end - 0.05,
                                    pxPerSecond = pxPerSecond,
                                    onClick = { onSelect(item.clip.id) },
                                    onJumpToStart = { onScrub(item.clip.start) },
                                    onSplit = { onSplitClip(item.clip.id) },
                                    onDelete = { onDeleteClip(item.clip.id) },
                                )
                                LaneItem.Add -> AddMainTile(onAddToMain)
                            }
                        }
                    }
                }
            }
        }
    }
    renamingTrack?.let { id ->
        var text by remember(id) { mutableStateOf(aliases[id] ?: "") }
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(id) { runCatching { focus.requestFocus() } }
        fun commit() {
            val name = text.trim()
            if (name.isEmpty()) {
                prefs.edit().remove("$projectPath=$id").apply()
                aliases.remove(id)
            } else {
                prefs.edit().putString("$projectPath=$id", name).apply()
                aliases[id] = name
            }
            renamingTrack = null
        }
        AlertDialog(
            onDismissRequest = { renamingTrack = null },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("重命名轨道", style = ConcatType.title) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("留空恢复默认") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { commit() }),
                    modifier = Modifier.focusRequester(focus),
                )
            },
            confirmButton = { TextButton(onClick = ::commit) { Text("保存") } },
            dismissButton = { TextButton(onClick = { renamingTrack = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun TrackHeader(
    label: String,
    state: String,
    hasPicture: Boolean,
    hasSound: Boolean,
    visible: Boolean,
    muted: Boolean,
    collapsible: Boolean,
    collapsed: Boolean,
    onCollapse: () -> Unit,
    onRename: () -> Unit,
    onVisible: () -> Unit,
    onMuted: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Spacing.sm, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .clickable(onClick = onRename, role = Role.Button)
                .semantics {
                    heading()
                    contentDescription = "$state，重命名轨道"
                }
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                label,
                style = ConcatType.title,
                color = ConcatColors.fg,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        Spacer(Modifier.weight(1f))
        if (collapsible) {
            TrackToggle(if (collapsed) "展开" else "收起", onCollapse, speak = "${if (collapsed) "展开" else "收起"}$label")
        }
        if (hasPicture) TrackToggle(if (visible) "隐藏" else "显示", onVisible, speak = "${if (visible) "隐藏" else "显示"}$label")
        if (hasSound) TrackToggle(if (muted) "取消静音" else "静音", onMuted, speak = "${if (muted) "取消静音" else "静音"}$label")
    }
}

/** Where the strips of all lanes sit, in pixels from the start of time; [writer] names the lane that last moved them. */
private class MasterStrip {
    var px by mutableFloatStateOf(0f)
    var writer: String? = null
}

/** One piece of a lane's strip: a stretch of empty time, a clip, or the main lane's add tile. */
private sealed interface LaneItem {
    class Gap(val px: Float) : LaneItem

    class Chip(val clip: Clip) : LaneItem

    object Add : LaneItem
}

/** A lane's strip laid out in order, with the pixel at which each piece starts. */
private class StripLayout(val items: List<LaneItem>, val starts: FloatArray) {
    /** The piece covering pixel [px], or the last one when it is past the end. */
    fun indexFor(px: Float): Int {
        var lo = 0
        var hi = starts.size - 1
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (starts[mid] <= px) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }
}

private fun stripLayout(
    clips: List<Clip>,
    pxPerSecond: Float,
    density: Density,
    withAdd: Boolean,
): StripLayout {
    val items = mutableListOf<LaneItem>()
    val starts = mutableListOf<Float>()
    var cursor = 0.0
    var total = 0f
    for (clip in clips) {
        val gap = (clip.start - cursor).coerceAtLeast(0.0)
        if (gap > 0.01) {
            val px = with(density) { (gap * pxPerSecond).toFloat().dp.coerceAtLeast(2.dp).toPx() }
            starts += total
            items += LaneItem.Gap(px)
            total += px
        }
        val px = with(density) { (clip.duration * pxPerSecond).toFloat().dp.coerceAtLeast(48.dp).toPx() }
        starts += total
        items += LaneItem.Chip(clip)
        total += px
        cursor = clip.end
    }
    if (withAdd) {
        starts += total
        items += LaneItem.Add
    }
    return StripLayout(items, starts.toFloatArray())
}

@Composable
private fun ClipChip(
    view: ProjectView,
    clip: Clip,
    isSelected: Boolean,
    atPlayhead: Boolean,
    pxPerSecond: Float,
    onClick: () -> Unit,
    onJumpToStart: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
) {
    val width = (clip.duration * pxPerSecond).toFloat().dp.coerceAtLeast(48.dp)
    val shape = RoundedCornerShape(Radii.sm)
    val desc = remember(view, clip, atPlayhead) {
        val base = describe(view, clip)
        if (atPlayhead) "$base，当前播放位置在此" else base
    }
    Box(
        Modifier
            .width(width)
            .height(44.dp)
            .clickable(onClick = onClick, role = Role.Button)
            .semantics {
                contentDescription = desc
                if (isSelected) stateDescription = "已选"
                customActions = buildList {
                    add(CustomAccessibilityAction("跳到这段开头") { onJumpToStart(); true })
                    if (atPlayhead) {
                        add(CustomAccessibilityAction("在当前位置分割") { onSplit(); true })
                    }
                    add(CustomAccessibilityAction("删除片段") { onDelete(); true })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(shape)
                .background(if (isSelected) ConcatColors.accentSoft else ConcatColors.raised)
                .border(1.dp, if (isSelected) ConcatColors.accent else Color.Transparent, shape)
                .padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (atPlayhead) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(ConcatColors.accent))
            }
            Text(
                chipName(view, clip),
                style = ConcatType.caption.copy(fontSize = 10.sp),
                color = ConcatColors.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics {},
            )
        }
    }
}

private fun chipName(view: ProjectView, clip: Clip): String = when (clip.kind) {
    ClipKind.Text -> clip.text?.optString("content")?.lineSequence()?.firstOrNull()?.take(6) ?: clip.name.take(6)
    else -> clipLabel(view, clip).take(8).ifBlank { "片段" }
}

/** The main track's own add, at its right end: a video or picture, after the selected clip. */
@Composable
private fun AddMainTile(onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radii.sm)
    Box(
        Modifier
            .padding(start = Spacing.xs)
            .height(44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "追加视频或图片到主轨" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(36.dp)
                .clip(shape)
                .background(ConcatColors.accentSoft)
                .border(1.dp, ConcatColors.accent, shape)
                .padding(horizontal = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ConcatIcon(ConcatIcons.Plus, tint = ConcatColors.accent, size = 14.dp)
            Text("追加", style = ConcatType.caption, color = ConcatColors.accent, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipTimingPanel(
    clip: Clip,
    view: ProjectView,
    onMove: (clipId: String, start: Double, target: LaneTarget) -> Unit,
    onTrim: (clipId: String, edge: String, delta: Double) -> Unit,
    onRenameClip: (String) -> Unit,
    onSwap: (up: Boolean) -> Unit,
    onClose: () -> Unit,
    /** A caption sentence stays on its lane: no 上轨 / 下轨. */
    allowLaneMove: Boolean = true,
    /** The entry that opened it: 调这句时间 for a caption, 位置与时长 otherwise. */
    title: String = "位置与时长",
) {
    val stepOptions = listOf(0.1, 0.5, 1.0, 5.0)
    var step by remember { mutableStateOf(0.5) }
    var customOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
    // Only pictures are numbered on the main lane; an older project's sound
    // there has no place to swap into.
    val picture = clip.kind == ClipKind.Video || clip.kind == ClipKind.Image
    val onMain = picture && clip.trackId == mainId
    val laneClips = view.clips
        .filter { it.trackId == clip.trackId && (!onMain || it.kind == ClipKind.Video || it.kind == ClipKind.Image) }
        .sortedBy { it.start }
    val laneIndex = laneClips.indexOfFirst { it.id == clip.id }
    val hasPrev = laneIndex > 0
    val hasNext = laneIndex >= 0 && laneIndex < laneClips.size - 1
    // Sound on an old project's main lane may step up onto a sound lane:
    // that is its way out of the picture lane, and the swap refusal says
    // to take it.
    val sound = clip.kind == ClipKind.Audio
    val laneKind = view.tracks.firstOrNull { it.id == clip.trackId }?.let { track ->
        laneKindOf(view, track, view.clips.filter { it.trackId == track.id })
    }
    val sameKind = view.tracks
        .filter { track ->
            val kind = laneKindOf(view, track, view.clips.filter { c -> c.trackId == track.id })
            kind == laneKind || (sound && kind == LaneKind.Audio) || track.id == clip.trackId
        }
        .sortedBy { view.tracks.indexOf(it) }
    val index = sameKind.indexOfFirst { it.id == clip.trackId }
    // Screen order has the main lane on top and the others below it in
    // stored order: a lower lane on screen is a further-in-front lane.
    val above = sameKind.getOrNull(index - 1)
    val below = sameKind.getOrNull(index + 1)
    // Sound an old project left on the picture lane: its way out is a
    // sound lane below the main row, or a new lane in front of all when
    // there is none yet.
    val legacySound = sound && laneKind == LaneKind.Main && clip.trackId == mainId
    fun moveTo(track: Track?) = track?.let { onMove(clip.id, clip.start, LaneTarget.Existing(it.id)) }
    ToolPanel(title, onClose = onClose) {
        Text(
            "${shortTimecode(clip.start)} – ${shortTimecode(clip.end)} · 长 %.1f 秒".format(clip.duration),
            style = ConcatType.caption,
            color = ConcatColors.fgMuted,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                "步长",
                style = ConcatType.caption,
                color = ConcatColors.fgMuted,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            for (option in stepOptions) {
                StepChip("${option} 秒", step == option) { step = option }
            }
            StepChip(if (step in stepOptions) "自定义" else "${step} 秒", step !in stepOptions, action = true) { customOpen = true }
        }
        if (customOpen) {
            var text by remember { mutableStateOf(step.toString()) }
            var invalid by remember { mutableStateOf(false) }
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            fun submitStep() {
                val parsed = text.trim().toDoubleOrNull()
                if (parsed != null && parsed > 0) {
                    step = parsed
                    customOpen = false
                } else {
                    invalid = true
                }
            }
            AlertDialog(
                onDismissRequest = { customOpen = false },
                containerColor = ConcatColors.dialogSurface,
                title = { Text("自定义步长", style = ConcatType.title, color = ConcatColors.fgHot) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it; invalid = false },
                            singleLine = true,
                            isError = invalid,
                            label = { Text("秒数，如 2.5") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submitStep() }),
                            modifier = Modifier.focusRequester(focus),
                        )
                        if (invalid) {
                            Text("请输入大于 0 的数字，如 0.25 或 2.5。", style = ConcatType.caption, color = ConcatColors.danger)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = ::submitStep) { Text("确定") } },
                dismissButton = { TextButton(onClick = { customOpen = false }) { Text("取消") } },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton("左移", speak = "向左移动 ${step} 秒", icon = ConcatIcons.ChevronLeft, modifier = Modifier.weight(1f)) {
                onMove(clip.id, (clip.start - step).coerceAtLeast(0.0), LaneTarget.Existing(clip.trackId))
            }
            ActionButton("右移", speak = "向右移动 ${step} 秒", icon = ConcatIcons.ChevronRight, modifier = Modifier.weight(1f)) {
                onMove(clip.id, clip.start + step, LaneTarget.Existing(clip.trackId))
            }
            if (allowLaneMove) {
                ActionButton("上轨", speak = "移到上一轨道", icon = ConcatIcons.ChevronUp, modifier = Modifier.weight(1f), enabled = above != null) { moveTo(above) }
                ActionButton("下轨", speak = "移到下一轨道", icon = ConcatIcons.ChevronDown, modifier = Modifier.weight(1f), enabled = below != null || legacySound) {
                    val track = below
                    if (track != null) moveTo(track)
                    else if (legacySound) onMove(clip.id, clip.start, LaneTarget.NewTop)
                }
            }
        }
        val hasHeadRoom = !onMain || clip.kind != ClipKind.Video || clip.sourceStart > 1e-4
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton(
                if (onMain) "片头裁短" else "开头−",
                speak = if (onMain) "片头裁短 ${step} 秒，后段前移" else "片段开头缩短 ${step} 秒",
                icon = ConcatIcons.DeleteLeft,
                modifier = Modifier.weight(1f),
            ) { onTrim(clip.id, "start", step) }
            ActionButton(
                if (onMain) "片头取回" else "开头+",
                speak = when {
                    !onMain -> "片段开头延长 ${step} 秒"
                    hasHeadRoom -> "向前取回 ${step} 秒片头素材，后段顺延"
                    else -> "已到素材开头，无法再向前取回"
                },
                icon = ConcatIcons.StepBack,
                enabled = hasHeadRoom,
                modifier = Modifier.weight(1f),
            ) { onTrim(clip.id, "start", -step) }
            ActionButton("结尾−", speak = "片段结尾缩短 ${step} 秒", icon = ConcatIcons.DeleteRight, modifier = Modifier.weight(1f)) { onTrim(clip.id, "end", -step) }
            ActionButton("结尾+", speak = "片段结尾延长 ${step} 秒", icon = ConcatIcons.StepForward, modifier = Modifier.weight(1f)) { onTrim(clip.id, "end", step) }
        }
        if (onMain) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ActionButton("换前一个", speak = "与前一个素材交换位置", icon = ConcatIcons.ChevronUp, modifier = Modifier.weight(1f), enabled = hasPrev) { onSwap(true) }
                ActionButton("换后一个", speak = "与后一个素材交换位置", icon = ConcatIcons.ChevronDown, modifier = Modifier.weight(1f), enabled = hasNext) { onSwap(false) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ActionButton("重命名", speak = "重命名这个素材", icon = ConcatIcons.TextMark, modifier = Modifier.weight(1f)) { renameOpen = true }
            Spacer(Modifier.weight(1f))
        }
        if (renameOpen) {
            // Only a name the user chose goes here: the file's own name
            // is the app's default, and typing it back would read as a
            // rename. Empty means "call it by its place".
            val onLane = mainLane(view).indexOfFirst { it.id == clip.id }
            val place = if (onLane >= 0) "素材${positionWord(onLane + 1)}" else "片段"
            var text by remember(clip.id) {
                mutableStateOf(if (clip.name.isNotBlank() && clip.name != view.mediaOf(clip)?.name) clip.name else "")
            }
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            fun commitClipName() {
                onRenameClip(text)
                renameOpen = false
            }
            AlertDialog(
                onDismissRequest = { renameOpen = false },
                containerColor = ConcatColors.dialogSurface,
                title = { Text("重命名素材", style = ConcatType.title) },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text("名称，留空就叫$place") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { commitClipName() }),
                        modifier = Modifier.focusRequester(focus),
                    )
                },
                confirmButton = { TextButton(onClick = ::commitClipName) { Text("保存") } },
                dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun StepChip(label: String, selected: Boolean, action: Boolean = false, onClick: () -> Unit) {
    val picked = selected && !action
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.heightIn(min = 44.dp)
            .clickable(onClick = onClick, role = Role.Button)
            .semantics {
                contentDescription = label
                if (picked) stateDescription = "已选"
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.height(32.dp).clip(shape)
                .background(if (picked) ConcatColors.selectedChipBg else ConcatColors.controlFill)
                .border(1.dp, if (picked) ConcatColors.selectedChipBorder else ConcatColors.line, shape)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = ConcatType.caption,
                color = if (picked) ConcatColors.fgHot else ConcatColors.fg,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

@Composable
private fun ActionButton(
    label: String,
    speak: String = label,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Radii.sm)
    Column(
        modifier.height(56.dp).clip(shape)
            .background(if (enabled) ConcatColors.controlWell else Color.Transparent)
            .border(1.dp, if (enabled) ConcatColors.lineStrong else ConcatColors.line, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = speak }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            ConcatIcon(icon, tint = if (enabled) ConcatColors.fg else ConcatColors.fgDim, size = 18.dp)
        }
        Text(
            label,
            style = ConcatType.caption.copy(fontSize = 10.sp),
            color = if (enabled) ConcatColors.fg else ConcatColors.fgDim,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** A track's toggle beside its title: a short label, 44dp touch target. */
@Composable
private fun TrackToggle(label: String, onClick: () -> Unit, speak: String = label) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Radii.sm))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = speak }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ConcatType.caption, color = ConcatColors.fgMuted, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

private enum class LaneKind(val label: String) {
    Main("主轨"),
    Overlay("视图轨"),
    Text("文字轨"),
    Caption("字幕轨"),
    Audio("音频轨"),
    Transition("转场轨"),
}

private fun laneKindOf(view: ProjectView, track: Track, clips: List<Clip>): LaneKind {
    val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
    return when {
        track.captions != null -> LaneKind.Caption
        // The picture lane keeps its name even when older projects hold
        // their sound on it as well.
        track.id == mainId -> LaneKind.Main
        clips.any { it.kind == ClipKind.Text } -> LaneKind.Text
        clips.any { it.kind == ClipKind.Audio || it.kind == ClipKind.SoundLayer } -> LaneKind.Audio
        clips.any { it.kind == ClipKind.Transition } -> LaneKind.Transition
        else -> LaneKind.Overlay
    }
}

private fun trackState(label: String, track: Track, clips: List<Clip>): String {
    val parts = mutableListOf(label)
    if (clips.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image } && !track.visible) parts += "已隐藏"
    if (clips.any { it.kind.hasSound } && track.muted) parts += "已静音"
    return parts.joinToString("，")
}

private fun describe(view: ProjectView, clip: Clip): String {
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
    val label = clipLabel(view, clip)
    return buildString {
        append(kind)
        if (label.isNotBlank() && label != kind) append("，$label")
        append("，从 ${spokenSeconds(clip.start)}到 ${spokenSeconds(clip.end)}")
        append("，时长 ${spokenSeconds(clip.duration)}")
        if (clip.muted) append("，已静音")
        if (clip.enhanced?.on == true) append("，已增强")
        if (clip.voice != null) append("，已分离人声")
        if (clip.videoEffects.any { it.id == "concat.beauty" }) append("，已美颜")
    }
}
