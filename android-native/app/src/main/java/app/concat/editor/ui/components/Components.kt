// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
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
import androidx.compose.ui.text.font.FontWeight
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

/** A round icon button: 44dp touch target by default, the glyph at 22dp. */
@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = ConcatColors.fg,
    size: Dp = 22.dp,
    box: Dp = 44.dp,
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

/** The single primary CTA in a panel or sheet: solid lime, dark ink. */
@Composable
fun AccentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    height: Dp = 42.dp,
) {
    Row(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(if (enabled) ConcatColors.accent else ConcatColors.controlFill)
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
        Text(
            text,
            style = ConcatType.label.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** A quiet secondary action: raised surface with crisp hairline border. */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    height: Dp = 40.dp,
) {
    val shape = RoundedCornerShape(height / 2)
    val lastClickAt = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    Row(
        modifier
            .height(height)
            .clip(shape)
            .background(ConcatColors.controlFill)
            .border(1.dp, ConcatColors.lineStrong, shape)
            .clickable(enabled = enabled, role = Role.Button) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastClickAt.longValue >= 280L) {
                    lastClickAt.longValue = now
                    onClick()
                }
            }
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
        Text(
            text,
            style = ConcatType.label.copy(fontSize = 14.sp),
            color = ConcatColors.fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** Destructive action button: soft danger tint with red outline and text. */
@Composable
fun DangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    height: Dp = 40.dp,
) {
    val shape = RoundedCornerShape(height / 2)
    val lastClickAt = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    Row(
        modifier
            .height(height)
            .clip(shape)
            .background(ConcatColors.dangerSoft)
            .border(1.dp, ConcatColors.danger.copy(alpha = 0.45f), shape)
            .clickable(enabled = enabled, role = Role.Button) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastClickAt.longValue >= 280L) {
                    lastClickAt.longValue = now
                    onClick()
                }
            }
            .semantics { contentDescription = text }
            .padding(horizontal = Spacing.lg)
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            ConcatIcon(icon, tint = ConcatColors.danger, size = 18.dp)
            Spacer(Modifier.width(Spacing.xs + 2.dp))
        }
        Text(
            text,
            style = ConcatType.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
            color = ConcatColors.danger,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/**
 * A choice among a few: high-contrast neutral pill when picked so the
 * lime accent stays reserved for primary CTAs. Outer box provides a 40dp+
 * touch target around the sleek 32dp visual pill.
 */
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
    val picked = selected && !action
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = speak
                if (picked) stateDescription = "已选"
            }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .height(32.dp)
                .clip(shape)
                .background(if (picked) ConcatColors.selectedChipBg else ConcatColors.controlFill)
                .border(1.dp, if (picked) ConcatColors.selectedChipBorder else ConcatColors.line, shape)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                style = ConcatType.label.copy(fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium),
                color = if (picked) ConcatColors.fgHot else ConcatColors.fg,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

/**
 * Mutually exclusive 2–4 option segmented control in a recessed well:
 * crisp light thumb marks the active segment without competing with lime CTAs.
 */
@Composable
fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    speak: (T) -> String = label,
) {
    val outerShape = RoundedCornerShape(12.dp)
    val thumbShape = RoundedCornerShape(9.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(outerShape)
            .background(ConcatColors.controlWell)
            .border(1.dp, ConcatColors.line, outerShape)
            .padding(3.dp)
            .semantics { collectionInfo = CollectionInfo(1, options.size) },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val picked = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(thumbShape)
                    .background(if (picked) ConcatColors.segmentActiveBg else Color.Transparent)
                    .clickable(role = Role.Button) { onSelect(option) }
                    .semantics {
                        contentDescription = speak(option)
                        if (picked) stateDescription = "已选"
                        collectionItemInfo = CollectionItemInfo(0, 1, index, 1)
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    style = ConcatType.label.copy(fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (picked) ConcatColors.segmentActiveFg else ConcatColors.fgMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * Explicit binary switch row with Material 3 Switch on the right.
 * Replaces ambiguous chip-style toggles for feature switches (denoise,
 * stabilize, mute, HDR, 10-bit).
 */
@Composable
fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(Radii.md)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(shape)
            .background(ConcatColors.controlWell)
            .border(1.dp, if (checked) ConcatColors.lineStrong else ConcatColors.line, shape)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) {
                contentDescription = if (subtitle.isNullOrBlank()) title else "$title，$subtitle"
                stateDescription = if (checked) "已开启" else "已关闭"
            }
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = ConcatType.body.copy(fontWeight = FontWeight.Medium),
                color = ConcatColors.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {},
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = ConcatType.caption,
                    color = ConcatColors.fgMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ConcatColors.onAccent,
                checkedTrackColor = ConcatColors.accent,
                uncheckedThumbColor = ConcatColors.fgMuted,
                uncheckedTrackColor = ConcatColors.controlFill,
                uncheckedBorderColor = ConcatColors.lineStrong,
            ),
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/**
 * How far a panel's change reaches: the one clip picked, every clip on its
 * lane, or every clip in the film.
 */
enum class ApplyScope(val label: String, val spoken: String) {
    Clip("当前", "当前片段"),
    Track("本轨", "本轨全部片段"),
    Film("全片", "全片所有片段"),
}

/** The scope segmented bar a panel opens with. */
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
        SegmentedControl(
            options = ApplyScope.entries,
            selected = scope,
            label = { it.label },
            speak = { it.spoken },
            onSelect = onChange,
            modifier = Modifier.weight(1f),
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
 * Two or three actions on one line: 36dp tall visually inside a 44dp touch target.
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
    val shape = RoundedCornerShape(18.dp)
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
                .height(36.dp)
                .clip(shape)
                .background(if (action.primary) ConcatColors.accent else ConcatColors.controlFill)
                .border(
                    1.dp,
                    if (action.primary) Color.Transparent else ConcatColors.lineStrong,
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                action.label,
                style = ConcatType.label.copy(
                    fontSize = 13.sp,
                    fontWeight = if (action.primary) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (action.primary) ConcatColors.onAccent else ConcatColors.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.sm).clearAndSetSemantics {},
            )
        }
    }
}

/**
 * A labelled slider with its value on the right and a step button at each end:
 * the track for fingers, 减 / 加 for a reader.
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
            Text(describe(shown), style = ConcatType.timecode, color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {})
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
                modifier = Modifier.weight(1f).height(38.dp).semantics {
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
 * The − / + beside a track: 40dp touch target with a crisp 32dp bordered circle inside.
 */
@Composable
private fun HoldStepButton(symbol: String, speak: String, step: () -> Unit, commit: () -> Unit) {
    val currentStep by rememberUpdatedState(step)
    val currentCommit by rememberUpdatedState(commit)
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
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
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(ConcatColors.controlFill)
                .border(1.dp, ConcatColors.lineStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(symbol, style = ConcatType.label, color = ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/**
 * A change of one step for a value that lives in rows rather than on a track.
 */
@Composable
fun StepAdjustButton(
    text: String,
    speak: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Radii.sm)
    Box(
        modifier
            .height(44.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = speak }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .height(32.dp)
                .clip(shape)
                .background(ConcatColors.controlFill)
                .border(1.dp, ConcatColors.line, shape)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = ConcatType.caption, color = ConcatColors.fg, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/**
 * Compact inline toggle chip with an explicit status dot so it is visually
 * unmistakable from a regular radio ChoiceChip.
 */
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
            .heightIn(min = 44.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() })
            .semantics {
                contentDescription = text
                stateDescription = if (checked) "已开启" else "已关闭"
            }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(32.dp)
                .clip(shape)
                .background(if (checked) ConcatColors.selectedChipBg else ConcatColors.controlFill)
                .border(1.dp, if (checked) ConcatColors.selectedChipBorder else ConcatColors.line, shape)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (checked) ConcatColors.accent else ConcatColors.fgDim),
            )
            Text(
                text,
                style = ConcatType.label.copy(fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium),
                color = if (checked) ConcatColors.fgHot else ConcatColors.fg,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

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
 * and transport stay in sight.
 *
 * Visual & structural upgrades (0.2.97 redesign):
 * - L3 dockSurface (#1B1B21) with a 1dp top gradient rim highlight for clear depth.
 * - Expanded state fills the entire available panel host (zero bottom black void).
 * - Optional sticky [footer] pinned below the scrollable body so primary CTAs never clip.
 * - All header actions guarantee 44dp touch targets.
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
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val line = scope ?: LocalPanelScope.current
    val chrome = LocalPanelChrome.current
    val head = remember { FocusRequester() }
    val hostView = androidx.compose.ui.platform.LocalView.current
    val dismissAction by rememberUpdatedState(onCancel ?: onClose)
    val shape = RoundedCornerShape(topStart = Radii.xl, topEnd = Radii.xl)
    val rimBrush = remember {
        Brush.verticalGradient(
            colors = listOf(ConcatColors.rimHighlight, Color.Transparent),
            startY = 0f,
            endY = 48f,
        )
    }
    LaunchedEffect(title) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { head.requestFocus() }
        runCatching { hostView.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED) }
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(if (chrome.expanded) Modifier.fillMaxHeight() else Modifier)
            .clip(shape)
            .background(ConcatColors.dockSurface)
            .border(1.dp, rimBrush, shape)
            // Taps on the panel stay on the panel, never reaching the timeline below.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    var dragged = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragged = 0f },
                        onDragEnd = {
                            if (dragged >= 56.dp.toPx()) dismissAction()
                            dragged = 0f
                        },
                        onDragCancel = { dragged = 0f },
                    ) { _, dragAmount ->
                        if (dragAmount > 0f) dragged += dragAmount
                    }
                },
        ) {
        Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(3.5.dp).clip(CircleShape).background(ConcatColors.lineStrong))
        }
        Row(
            Modifier.fillMaxWidth().height(44.dp).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconAction(ConcatIcons.ChevronLeft, "返回上一级", onBack, size = 20.dp, box = 44.dp)
            }
            Text(
                title,
                style = ConcatType.heading,
                color = ConcatColors.fgHot,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (onBack != null) 0.dp else Spacing.md, end = Spacing.xs)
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
                    box = 44.dp,
                    state = if (chrome.expanded) "已展开" else "标准高度",
                )
            }
            if (onCancel != null) {
                Box(
                    Modifier
                        .height(44.dp)
                        .clickable(role = Role.Button, onClick = onCancel)
                        .semantics { contentDescription = "取消" }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", style = ConcatType.label, color = ConcatColors.fgMuted, modifier = Modifier.clearAndSetSemantics {})
                }
            }
            if (onConfirm != null) {
                IconAction(ConcatIcons.Check, "完成", onConfirm, size = 20.dp, box = 44.dp, tint = ConcatColors.fgHot)
            } else {
                IconAction(ConcatIcons.Close, "关闭", onClose, size = 20.dp, box = 44.dp, tint = ConcatColors.fgHot)
            }
        }
        }
        line?.takeIf { it.isNotBlank() }?.let { scopeLine ->
            Text(
                scopeLine,
                style = ConcatType.caption,
                color = ConcatColors.fgMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.lg, end = Spacing.lg, bottom = 6.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        val body = Modifier.weight(1f, fill = chrome.expanded).fillMaxWidth().padding(padding)
        Column(
            if (scroll) body.verticalScroll(rememberScrollState()) else body,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            content()
            if (footer == null) Spacer(Modifier.height(Spacing.sm))
        }
        if (footer != null) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(ConcatColors.dockSurface)
                    .padding(horizontal = Spacing.lg, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                content = footer,
            )
        }
    }
}

/**
 * Unified 72% modal bottom sheet (L4 sheetSurface + rim highlight + 44dp header + sticky footer).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConcatBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    scope: String? = null,
    scroll: Boolean = true,
    heightFraction: Float = 0.72f,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val head = remember { FocusRequester() }
    LaunchedEffect(title) { runCatching { head.requestFocus() } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConcatColors.sheetSurface,
        scrimColor = Color.Black.copy(alpha = 0.56f),
        dragHandle = {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(ConcatColors.lineStrong))
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(heightFraction)
                .navigationBarsPadding()
                .semantics { paneTitle = title },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = ConcatType.heading,
                    color = ConcatColors.fgHot,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(head)
                        .focusable()
                        .semantics { heading() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconAction(ConcatIcons.Check, "完成", onDismiss, size = 20.dp, box = 44.dp, tint = ConcatColors.fgHot)
            }
            if (!scope.isNullOrBlank()) {
                Text(
                    scope,
                    style = ConcatType.caption,
                    color = ConcatColors.fgMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg).padding(bottom = Spacing.sm),
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
            val bodyMod = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            Column(
                if (scroll) bodyMod.verticalScroll(rememberScrollState()) else bodyMod,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                content = content,
            )
            if (footer != null) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    content = footer,
                )
            }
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
                if (active) stateDescription = "已选"
            }
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ConcatIcon(icon, tint = if (active) ConcatColors.accent else ConcatColors.fg, size = 22.dp)
        Spacer(Modifier.height(5.dp))
        Text(
            label,
            style = ConcatType.caption.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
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
 * A compact option chip: 40dp touch target around a 32dp neutral pill,
 * [status] read out with the name, a determinate [progress] (0..1) drawn along its foot.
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
    val picked = selected && !action
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (status.isNullOrBlank()) text else "$text，$status"
                if (picked) stateDescription = "已选"
                if (index != null && count != null) {
                    collectionItemInfo = CollectionItemInfo(0, 1, index, 1)
                }
            }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .height(32.dp)
                .clip(shape)
                .background(if (picked) ConcatColors.selectedChipBg else ConcatColors.controlFill)
                .border(1.dp, if (picked) ConcatColors.selectedChipBorder else ConcatColors.line, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                style = ConcatType.label.copy(fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium),
                color = if (picked) ConcatColors.fgHot else ConcatColors.fg,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 13.dp).clearAndSetSemantics {},
            )
            if (progress != null) {
                Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp).fillMaxWidth().height(2.dp).background(ConcatColors.line)) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(2.dp).background(ConcatColors.accent))
                }
            }
        }
    }
}

/**
 * Options in rows of their own: one horizontal row up to [OPTION_ROW_MAX]
 * chips, anything past it behind 更多, which unfolds the rest in further
 * rows in place.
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
    var firstRevealedIndex by remember(options.size) { mutableIntStateOf(0) }
    val revealedFocus = remember { FocusRequester() }
    LaunchedEffect(expanded) {
        if (expanded) runCatching { revealedFocus.requestFocus() }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            !expanded -> MeasuredOptionRow(options, selected, label, onSelect, enabled, status, progress) { shownCount ->
                firstRevealedIndex = shownCount.coerceIn(0, (options.size - 1).coerceAtLeast(0))
                expanded = true
            }
            else -> {
                options.chunked(OPTION_ROW_MAX).forEachIndexed { rowIdx, row ->
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .semantics { collectionInfo = CollectionInfo(1, row.size) },
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        row.forEachIndexed { i, option ->
                            val globalIdx = rowIdx * OPTION_ROW_MAX + i
                            val focusMod = if (globalIdx == firstRevealedIndex) {
                                Modifier.focusRequester(revealedFocus).focusable()
                            } else {
                                Modifier
                            }
                            OptionChip(
                                label(option),
                                option == selected,
                                { onSelect(option) },
                                modifier = focusMod,
                                enabled = enabled(option),
                                progress = progress(option),
                                status = status(option),
                                index = i,
                                count = row.size,
                            )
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
    onMore: (shownCount: Int) -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val gap = Spacing.xs.roundToPx()
        val chips = options.mapIndexed { index, option ->
            subcompose(index) {
                OptionChip(label(option), option == selected, { onSelect(option) }, enabled = enabled(option), progress = progress(option), status = status(option), index = index, count = options.size)
            }.first()
        }
        val reserve = subcompose("more-reserve") { OptionChip("更多 ${options.size}", false, { onMore(0) }, action = true) }.first()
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
        val shownCount = placed.size
        val more = subcompose("more") { OptionChip("更多 ${options.size - shownCount}", false, { onMore(shownCount) }, action = true) }.first()
            .measure(Constraints(maxWidth = constraints.maxWidth))
        val moreX = if (placed.isEmpty()) 0 else cursor + gap
        val height = maxOf(reserve.height, placed.maxOfOrNull { it.height } ?: 0)
        layout(constraints.maxWidth, height) {
            placed.forEachIndexed { i, p -> p.placeRelative(xs[i], (height - p.height) / 2) }
            more.placeRelative(moreX, (height - more.height) / 2)
        }
    }
}
