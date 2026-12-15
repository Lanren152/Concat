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
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    state: String? = null,
) {
    Box(
        modifier
            .size(box)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            }
            .alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) { ConcatIcon(icon, tint = tint, size = size, label = null) }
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

/** A choice among a few: lime outline and text when picked. With [action], an ordinary button that never reads as chosen. [speak] lets a short visual label carry a fuller name for a reader. */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    action: Boolean = false,
    speak: String = text,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (selected && !action) ConcatColors.accent else Color.Transparent, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            // Only a picked option says so; an unpicked one reads its name alone.
            .semantics {
                contentDescription = speak
                if (selected && !action) stateDescription = "已选"
            }
            .padding(horizontal = 14.dp)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = ConcatType.label, color = if (selected && !action) ConcatColors.accent else ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * How far a panel's change reaches: the one clip picked, every clip on its
 * lane, or every clip in the film. A reader hears the picked one in the
 * chips' own state; the engine gets a batch, so it is still one undo.
 */
enum class ApplyScope(val label: String, val spoken: String) {
    Clip("当前", "当前片段"),
    Track("本轨", "本轨全部片段"),
    Film("全片", "全片所有片段"),
}

/** The scope chips a panel opens with. */
@Composable
fun ScopePicker(
    scope: ApplyScope,
    modifier: Modifier = Modifier,
    onChange: (ApplyScope) -> Unit,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text("作用范围", style = ConcatType.caption, color = ConcatColors.fgMuted)
        ApplyScope.entries.forEach { option ->
            ScopeChip(option, picked = option == scope) { onChange(option) }
        }
    }
}

/** One scope chip: the short word on screen, the sentence a reader hears. */
@Composable
private fun ScopeChip(scope: ApplyScope, picked: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .height(32.dp)
            .clip(shape)
            .background(if (picked) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (picked) ConcatColors.accent else Color.Transparent, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = scope.spoken
                if (picked) stateDescription = "已选"
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            scope.label,
            style = ConcatType.label,
            color = if (picked) ConcatColors.accent else ConcatColors.fg,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** One action in an [ActionRow]. */
data class PanelAction(
    val label: String,
    val onClick: () -> Unit,
    val primary: Boolean = false,
    val enabled: Boolean = true,
    val speak: String = label,
)

/**
 * Two or three actions on one line instead of three full-width rows: each
 * takes an equal share and stands 34dp tall for the eye, while the row
 * keeps a 44dp target for a finger.
 */
@Composable
fun ActionRow(actions: List<PanelAction>, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { action -> ActionCell(action, Modifier.weight(1f)) }
    }
}

@Composable
private fun ActionCell(action: PanelAction, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(44.dp)
            .clickable(enabled = action.enabled, role = Role.Button, onClick = action.onClick)
            .semantics { contentDescription = action.speak }
            .alpha(if (action.enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(if (action.primary) ConcatColors.accent else ConcatColors.raised),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                action.label,
                style = ConcatType.label.copy(fontSize = 13.sp),
                color = if (action.primary) ConcatColors.onAccent else ConcatColors.fg,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

/**
 * A labelled slider with its value on the right and a step button at each end:
 * the track for fingers, 减 / 加 for a reader. A step writes on release (a
 * press repeats after 400ms), so one change is one undo, and the access
 * actions write at once — a TalkBack action must reach the engine, not just
 * the label.
 */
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
    /** A fixed step for the buttons and the reader's actions; null splits the range in twenty. */
    stepSize: Float? = null,
) {
    val shown = value.coerceIn(range)
    val span = (range.endInclusive - range.start).coerceAtLeast(1e-3f)
    val tick = stepSize?.coerceAtMost(span) ?: if (steps > 0) span / (steps + 1) else span / 20f
    fun write(next: Float) = onChange(next.coerceIn(range))
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = ConcatType.label, color = ConcatColors.fgMuted, modifier = Modifier.weight(1f).clearAndSetSemantics {})
            Text(describe(shown), style = ConcatType.timecode, color = ConcatColors.accent, modifier = Modifier.clearAndSetSemantics {})
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            HoldStepButton("−", "${label}减一档", step = {
                write((shown - tick).coerceAtLeast(range.start))
            }, commit = onDone)
            Slider(
                value = shown,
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
                modifier = Modifier.weight(1f).height(36.dp).semantics {
                    contentDescription = label
                    stateDescription = describe(shown)
                    customActions = listOf(
                        CustomAccessibilityAction("增加") {
                            onChange((shown + tick).coerceAtMost(range.endInclusive))
                            onDone()
                            true
                        },
                        CustomAccessibilityAction("减小") {
                            onChange((shown - tick).coerceAtLeast(range.start))
                            onDone()
                            true
                        },
                    )
                },
            )
            HoldStepButton("+", "${label}加一档", step = {
                write((shown + tick).coerceAtMost(range.endInclusive))
            }, commit = onDone)
        }
    }
}

/**
 * The − / + beside a track. The glyph is visual only; a reader hears the
 * Chinese word. A tap steps once, a press past 400ms repeats every 120ms,
 * and the write lands once on release so the undo stack stays one entry.
 */
@Composable
private fun HoldStepButton(symbol: String, speak: String, step: () -> Unit, commit: () -> Unit) {
    val currentStep by rememberUpdatedState(step)
    val currentCommit by rememberUpdatedState(commit)
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(ConcatColors.raised)
            .semantics {
                contentDescription = speak
                role = Role.Button
                onClick { currentStep(); currentCommit(); true }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    var repeats = 0
                    coroutineScope {
                        val repeater = launch {
                            delay(400L)
                            while (isActive) {
                                currentStep()
                                repeats++
                                delay(120L)
                            }
                        }
                        tryAwaitRelease()
                        repeater.cancel()
                    }
                    if (repeats == 0) currentStep()
                    currentCommit()
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = ConcatType.label, color = ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * A change of one step for a value that lives in rows rather than on a track:
 * the timeline's 缩短 / 延长, a caption's 开始 / 时长. Visual glyph optional.
 */
@Composable
fun StepAdjustButton(
    text: String,
    speak: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(32.dp)
            .clip(RoundedCornerShape(Radii.sm))
            .background(ConcatColors.raised)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = speak }
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = ConcatType.caption, color = ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** A setting that is on or off: a switch to a reader, never a chosen option. */
@Composable
fun ToggleChip(
    text: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(if (checked) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (checked) ConcatColors.accent else Color.Transparent, shape)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() })
            .semantics {
                contentDescription = text
                stateDescription = if (checked) "已开启" else "已关闭"
            }
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = ConcatType.label, color = if (checked) ConcatColors.accent else ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * What the open panel acts on, said in one line under its title: the
 * selected clip with its span, or that the whole project does. Set once
 * around the editor so every panel says the same thing the same way.
 */
val LocalPanelScope = compositionLocalOf<String?> { null }

/** The panel's height control, set once around every panel: only long ones offer it. */
data class PanelChrome(
    val expandable: Boolean = false,
    val expanded: Boolean = false,
    val onToggle: (() -> Unit)? = null,
)

val LocalPanelChrome = compositionLocalOf { PanelChrome() }

/**
 * A tool's options, docked over the bottom of the timeline so the preview
 * and the transport stay in sight. One header for every panel: the title
 * (where a reader lands), the scope line, an optional expand control and
 * one 完成 at the far right. Closing never hides which panel is open.
 *
 * [onConfirm] marks a delayed commit (a text draft): 完成 saves, and the
 * body gets a 取消. Without it, 完成 only closes, because every change
 * already went to the engine.
 */
@Composable
fun ToolPanel(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onConfirm: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    scroll: Boolean = true,
    padding: PaddingValues = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.xs),
    scope: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val line = scope ?: LocalPanelScope.current
    val chrome = LocalPanelChrome.current
    val head = remember { FocusRequester() }
    // A panel is a pane: it names itself, takes the reader's focus when it
    // opens, and nothing behind it is read while it is up.
    LaunchedEffect(title) {
        runCatching { head.requestFocus() }
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = Radii.xl, topEnd = Radii.xl))
            .background(ConcatColors.launchPanel)
            // Taps on the panel stay on the panel, never reaching the timeline below.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title },
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(ConcatColors.lineStrong))
        }
        Row(
            Modifier.fillMaxWidth().height(44.dp).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconAction(ConcatIcons.ChevronLeft, "返回上一级", onBack, size = 20.dp, box = 36.dp)
            }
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
            if (chrome.expandable) {
                IconAction(
                    if (chrome.expanded) ConcatIcons.ChevronDown else ConcatIcons.ChevronUp,
                    if (chrome.expanded) "还原面板高度" else "展开面板",
                    { chrome.onToggle?.invoke() },
                    size = 20.dp,
                    box = 36.dp,
                    state = if (chrome.expanded) "已展开" else "标准高度",
                )
            }
            if (onCancel != null) {
                Box(
                    Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button, onClick = onCancel)
                        .semantics { contentDescription = "取消" }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("取消", style = ConcatType.label, color = ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {}) }
            }
            IconAction(ConcatIcons.Check, "完成", onConfirm ?: onClose, size = 20.dp, box = 40.dp)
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
        val body = Modifier.weight(1f, fill = false).fillMaxWidth().padding(padding)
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
            .padding(horizontal = 2.dp),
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
    index: Int? = null,
    count: Int? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected && !action) ConcatColors.accentSoft else ConcatColors.raised)
            .border(1.dp, if (selected && !action) ConcatColors.accent else Color.Transparent, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            // Only a picked option says so; an unpicked one reads its name alone.
            .semantics {
                contentDescription = if (status.isNullOrBlank()) text else "$text，$status"
                if (selected && !action) stateDescription = "已选"
                if (index != null && count != null) {
                    collectionItemInfo = CollectionItemInfo(0, 1, index, 1)
                }
            }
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
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .semantics { collectionInfo = CollectionInfo(1, options.size) },
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                options.forEachIndexed { i, option ->
                    OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option), index = i, count = options.size)
                }
            }
            !expanded -> MeasuredOptionRow(options, selected, label, onSelect, enabled, status, progress) { expanded = true }
            else -> {
                options.chunked(OPTION_ROW_MAX).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .semantics { collectionInfo = CollectionInfo(1, row.size) },
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        row.forEachIndexed { i, option ->
                            OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option), index = i, count = row.size)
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
                OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option), index = index, count = options.size)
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
