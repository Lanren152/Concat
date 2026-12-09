// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing

/** One of the desktop's glyphs, tinted. */
@Composable
fun ConcatIcon(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = ConcatColors.fg, size: Dp = 22.dp, label: String? = null) {
    Icon(icon, contentDescription = label, tint = tint, modifier = modifier.size(size))
}

/** A round icon button: 40dp to touch, the glyph at 22. */
@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = ConcatColors.fg,
    size: Dp = 22.dp,
    box: Dp = 40.dp,
) {
    Box(
        modifier
            .size(box)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) { ConcatIcon(icon, tint = tint, size = size, label = label) }
}

/** The primary action: solid lime, dark ink. */
@Composable
fun AccentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    height: Dp = 40.dp,
) {
    Row(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(if (enabled) ConcatColors.accent else ConcatColors.raised)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val ink = if (enabled) ConcatColors.onAccent else ConcatColors.fgDim
        if (icon != null) {
            ConcatIcon(icon, tint = ink, size = 18.dp)
            Spacer(Modifier.width(Spacing.xs + 2.dp))
        }
        Text(text, style = ConcatType.label.copy(fontSize = 14.sp), color = ink, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** A quiet action: raised surface, light text. */
@Composable
fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, height: Dp = 40.dp) {
    Row(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(ConcatColors.raised)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = Spacing.lg)
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            ConcatIcon(icon, tint = ConcatColors.fg, size = 18.dp)
            Spacer(Modifier.width(Spacing.xs + 2.dp))
        }
        Text(text, style = ConcatType.label.copy(fontSize = 14.sp), color = ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** A choice among a few: lime outline and text when picked. With [action], an ordinary button that never reads as chosen. */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    action: Boolean = false,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (selected && !action) ConcatColors.accent else Color.Transparent, shape)
            .then(
                if (action) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                },
            )
            .semantics { contentDescription = text }
            .padding(horizontal = 14.dp)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = ConcatType.label, color = if (selected && !action) ConcatColors.accent else ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** A labelled slider with its value on the right, lime on a dark rail. */
@Composable
fun ValueSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    describe: (Float) -> String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    onDone: () -> Unit = {},
) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = ConcatType.label, color = ConcatColors.fgMuted, modifier = Modifier.weight(1f).clearAndSetSemantics {})
            Text(describe(value), style = ConcatType.timecode, color = ConcatColors.accent, modifier = Modifier.clearAndSetSemantics {})
        }
        Slider(
            value = value.coerceIn(range),
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = ConcatColors.fgHot,
                activeTrackColor = ConcatColors.accent,
                inactiveTrackColor = ConcatColors.fieldActive,
                activeTickColor = ConcatColors.onAccent,
                inactiveTickColor = ConcatColors.fgDim,
            ),
            // The name and the formatted value are spoken by the slider itself:
            // a reader hears "音量, 150%" on one focus, and can step it by action.
            modifier = Modifier.height(36.dp).semantics {
                contentDescription = label
                stateDescription = describe(value.coerceIn(range))
                val span = (range.endInclusive - range.start).coerceAtLeast(1e-3f)
                val tick = if (steps > 0) span / (steps + 1) else span / 20f
                customActions = listOf(
                    CustomAccessibilityAction("增加") {
                        onChange((value + tick).coerceAtMost(range.endInclusive))
                        true
                    },
                    CustomAccessibilityAction("减小") {
                        onChange((value - tick).coerceAtLeast(range.start))
                        true
                    },
                )
            },
        )
    }
}

/**
 * What the open panel acts on, said in one line under its title: the
 * selected clip with its span, or that the whole project does. Set once
 * around the editor so every panel says the same thing the same way.
 */
val LocalPanelScope = compositionLocalOf<String?> { null }

/**
 * A tool's options. [page] false is the dock over the bottom of the timeline,
 * above the toolbar, so the preview stays in sight. True is a full page for a
 * tool that needs a list, the keyboard or a long job: its own header says
 * 返回编辑器, and it covers the editor while it is open.
 *
 * [scope] says what the panel changes. A clip panel may leave it null and
 * take the one the editor set around every panel; everything else must pass
 * its own line, so no screen is ever silent about what it acts on.
 */
@Composable
fun ToolPanel(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onConfirm: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    scroll: Boolean = true,
    padding: PaddingValues = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.xs),
    page: Boolean = false,
    scope: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val line = scope ?: LocalPanelScope.current
    val head = remember { FocusRequester() }
    // A panel is a pane: it names itself, takes the reader's focus when it
    // opens, and nothing behind it is read while it is up.
    LaunchedEffect(title, page) {
        runCatching { head.requestFocus() }
    }
    Column(
        modifier
            .then(
                if (page) Modifier.fillMaxSize().background(ConcatColors.launchPanel).imePadding()
                else Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = Radii.xl, topEnd = Radii.xl)).background(ConcatColors.launchPanel),
            )
            // Taps on the panel stay on the panel, never reaching the timeline below.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title },
    ) {
        if (!page) {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(ConcatColors.lineStrong))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(if (page) 56.dp else 44.dp).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(
                if (page) ConcatIcons.ChevronLeft else ConcatIcons.Close,
                if (page) "返回编辑器" else "关闭",
                onClose,
                size = 20.dp,
            )
            Text(
                title,
                style = ConcatType.heading,
                color = ConcatColors.fg,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = Spacing.xs)
                    .focusRequester(head)
                    .focusable()
                    .semantics { heading() },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            actions()
            if (onConfirm != null) {
                Box(
                    Modifier.padding(end = Spacing.xs).size(34.dp).clip(CircleShape).background(ConcatColors.accent)
                        .clickable(role = Role.Button, onClickLabel = "完成", onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) { ConcatIcon(ConcatIcons.Check, tint = ConcatColors.onAccent, size = 20.dp, label = "完成") }
            }
        }
        line?.takeIf { it.isNotBlank() }?.let { scopeLine ->
            Text(
                scopeLine,
                style = ConcatType.caption,
                color = ConcatColors.fgMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.lg).padding(bottom = Spacing.xs),
            )
        }
        // Weighted, so a body taller than the room left scrolls (or clips)
        // inside it rather than pushing the header out.
        val body = if (page) {
            Modifier.weight(1f).fillMaxWidth().padding(padding)
        } else {
            Modifier.weight(1f, fill = false).fillMaxWidth().padding(padding)
        }
        Column(
            if (scroll) body.verticalScroll(rememberScrollState()) else body,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            content()
            Spacer(Modifier.height(Spacing.sm))
        }
    }
}

/** One tool of the bottom toolbar: the glyph over its 11sp label. A null [width] lets the row share its space equally. */
@Composable
fun ToolButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    width: Dp? = 72.dp,
    speak: String? = null,
) {
    Column(
        modifier
            .then(if (width == null) Modifier.fillMaxWidth() else Modifier.width(width))
            .fillMaxHeight()
            .clip(RoundedCornerShape(Radii.md))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = ConcatColors.accent),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .alpha(if (enabled) 1f else 0.35f)
            .semantics {
                contentDescription = speak ?: label
                if (active) selected = true
            }
            .padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ConcatIcon(icon, tint = if (active) ConcatColors.accent else ConcatColors.fg, size = 24.dp)
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = ConcatType.caption,
            color = if (active) ConcatColors.accent else ConcatColors.fgMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** A small label in the panels: what the next control is. */
@Composable
fun PanelLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, style = ConcatType.label, color = ConcatColors.fgMuted, modifier = modifier)

/** How many options one row shows before 更多 takes over. */
const val OPTION_ROW_MAX = 6

/**
 * A compact option chip: one focus, [status] read out with the name, a
 * determinate [progress] (0..1) drawn along its foot while work runs.
 */
@Composable
fun OptionChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    progress: Float? = null,
    status: String? = null,
    action: Boolean = false,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected && !action) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (selected && !action) ConcatColors.accent else Color.Transparent, shape)
            .then(
                if (action) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                },
            )
            .semantics { contentDescription = if (status.isNullOrBlank()) text else "$text，$status" }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = ConcatType.label,
            color = if (selected && !action) ConcatColors.accent else ConcatColors.fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp).clearAndSetSemantics {},
        )
        if (progress != null) {
            Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp).fillMaxWidth().height(2.dp).background(ConcatColors.line)) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(2.dp).background(ConcatColors.accent))
            }
        }
    }
}

/**
 * Options in rows of their own: one horizontal row up to [OPTION_ROW_MAX]
 * chips, anything past it behind 更多, which unfolds the rest in further
 * rows in place. One focus per chip; rows are not merged.
 *
 * When the list overflows the row, 更多 is measured into the row's own
 * width, so it stays on screen however long the option names run.
 */
@Composable
fun <T> OptionRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
    status: (T) -> String? = { null },
    progress: (T) -> Float? = { null },
) {
    var expanded by remember(options.size) { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            !expanded && options.size <= OPTION_ROW_MAX -> Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                for (option in options) {
                    OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option))
                }
            }
            !expanded -> MeasuredOptionRow(options, selected, label, onSelect, enabled, status, progress) { expanded = true }
            else -> {
                options.chunked(OPTION_ROW_MAX).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        for (option in row) {
                            OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) { OptionChip("收起", false, { expanded = false }, action = true) }
            }
        }
    }
}

/** The collapsed row: as many chips as the width takes (never past [OPTION_ROW_MAX]), then 更多. */
@Composable
private fun <T> MeasuredOptionRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: (T) -> Boolean,
    status: (T) -> String?,
    progress: (T) -> Float?,
    onMore: () -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val gap = Spacing.xs.roundToPx()
        val chips = options.mapIndexed { index, option ->
            subcompose(index) {
                OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option))
            }.first()
        }
        // Reserve the widest form of 更多, choose the chips that fit, then say how many actually hide.
        val reserve = subcompose("more-reserve") { OptionChip("更多 ${options.size}", false, onMore, action = true) }.first()
            .measure(Constraints(maxWidth = constraints.maxWidth))
        val limit = constraints.maxWidth - reserve.width - gap
        val placed = mutableListOf<Placeable>()
        val xs = mutableListOf<Int>()
        var cursor = 0
        for (chip in chips) {
            if (placed.size >= OPTION_ROW_MAX) break
            val p = chip.measure(Constraints(maxWidth = constraints.maxWidth))
            val start = if (placed.isEmpty()) 0 else cursor + gap
            if (placed.isNotEmpty() && start + p.width > limit) break
            placed += p
            xs += start
            cursor = start + p.width
        }
        val more = subcompose("more") { OptionChip("更多 ${options.size - placed.size}", false, onMore, action = true) }.first()
            .measure(Constraints(maxWidth = constraints.maxWidth))
        val moreX = if (placed.isEmpty()) 0 else cursor + gap
        val height = maxOf(reserve.height, placed.maxOfOrNull { it.height } ?: 0)
        layout(constraints.maxWidth, height) {
            placed.forEachIndexed { i, p -> p.placeRelative(xs[i], (height - p.height) / 2) }
            more.placeRelative(moreX, (height - more.height) / 2)
        }
    }
}
