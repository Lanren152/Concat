// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.collect
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.EditLabels
import app.concat.editor.api.MediaItem
import app.concat.editor.api.ProjectView
import app.concat.editor.concat
import app.concat.editor.export.ExportState
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.ConcatBottomSheet
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.components.LocalPanelChrome
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.PanelChrome
import app.concat.editor.ui.components.ToolButton
import app.concat.editor.ui.timecode
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.icons.MobileIcons
import app.concat.editor.ui.shortTimecode
import app.concat.editor.ui.spokenSeconds
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Dimens
import app.concat.editor.ui.theme.Motion
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A tool's options, open above the toolbar or as a page of its own. */
private enum class Panel {
    Speed, ClipAudio, ClipTiming, Transform, Crop, Mask, Cutout, Enhance, Beauty, ColorAdjust, Animation, Freeze, Keyframes,
    TextNew, TextEdit, CaptionText, Effects, Transitions, TransitionDuration, Aspect, Background,
    Captions, Speech, Voiceover, Stickers, Presets, Cover, Denoise, Blend, Stabilize, Markers, TalkCut,
}

/**
 * The screen reader's reading order: the sections of the editor, top to
 * bottom, pinned so a moved or overlaying child cannot reorder them.
 */
private const val ORDER_TOP_BAR = 0f
private const val ORDER_TASKS = 0.5f
private const val ORDER_PREVIEW = 1f
private const val ORDER_TRANSPORT = 2f
private const val ORDER_TIMELINE = 3f
private const val ORDER_TOOLBAR = 5f

/** The panels that belong to the selected clip, closed when it is let go. */
private val CLIP_PANELS = setOf(
    Panel.Speed, Panel.ClipAudio, Panel.ClipTiming, Panel.Transform, Panel.Crop, Panel.Mask,
    Panel.Cutout, Panel.Enhance, Panel.Beauty, Panel.ColorAdjust, Panel.Animation, Panel.Freeze, Panel.Keyframes, Panel.TextEdit, Panel.CaptionText,
    Panel.Effects, Panel.Transitions, Panel.TransitionDuration, Panel.Blend, Panel.Stabilize,
    Panel.Markers,
)

/** Visual parameter panels that need the preview on the selected clip so slider changes show at once. */
private val VISUAL_FOCUS_PANELS = setOf(
    Panel.Beauty, Panel.ColorAdjust, Panel.Transform, Panel.Crop, Panel.Mask, Panel.Cutout,
    Panel.Animation, Panel.Effects, Panel.Enhance, Panel.Blend, Panel.Stabilize, Panel.Keyframes,
    Panel.TextEdit, Panel.CaptionText,
)

/** The panels long enough to earn the expand control; the rest stay docked. */
private val EXPANDABLE_PANELS = setOf(
    Panel.Captions, Panel.Speech, Panel.TextNew, Panel.TextEdit, Panel.Mask, Panel.Cutout, Panel.ColorAdjust,
    Panel.Effects, Panel.Markers, Panel.TalkCut, Panel.ClipAudio,
)

/** Single-clip panels without scope switching: toolbar already shows the selected clip, so skip duplicate scope row. */
private val QUIET_SCOPE_PANELS = setOf(
    Panel.ClipTiming, Panel.Blend, Panel.Enhance,
    Panel.Markers, Panel.Freeze, Panel.Animation, Panel.Keyframes, Panel.Mask,
    Panel.TransitionDuration,
)

/** One tool of the bottom toolbar. [group] and [hint] sort and explain it in 更多工具. */
private class Tool(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val onClick: () -> Unit,
    val group: String? = null,
    val hint: String? = null,
)

/**
 * The editor: a top bar, the preview (at most about 42% of
 * the height: the timeline is the product), the transport, the timeline,
 * and a scrollable toolbar whose tools open their options in a panel
 * above it. [startTool] opens a panel at once ("captions", "speech", "talkcut").
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    path: String,
    session: Int,
    onClosed: () -> Unit,
    startTool: String? = null,
    initialImport: PendingImport? = null,
    onInitialImportConsumed: () -> Unit = {},
    cleanIfEmpty: Boolean = false,
    pauseSignal: Int = 0,
    onOpenSettings: () -> Unit = {},
) {
    val application = LocalContext.current.applicationContext as Application
    val model: EditorViewModel = viewModel(
        key = "$path#$session",
        factory = viewModelFactory { initializer { EditorViewModel(application, path) } },
    )
    LaunchedEffect(pauseSignal) {
        if (pauseSignal > 0) model.pause()
    }
    // The panels' own models, one each per open project: their jobs outlive the panel.
    val captions: CaptionsViewModel = viewModel(
        key = "$path#$session#captions",
        factory = viewModelFactory { initializer { CaptionsViewModel(application, path) } },
    )
    val talkcut: TalkCutViewModel = viewModel(
        key = "$path#$session#talkcut",
        factory = viewModelFactory { initializer { TalkCutViewModel(application, path) } },
    )
    val speech: SpeechViewModel = viewModel(
        key = "$path#$session#speech",
        factory = viewModelFactory { initializer { SpeechViewModel(application, path) } },
    )
    val cutout: CutoutViewModel = viewModel(
        key = "$path#$session#cutout",
        factory = viewModelFactory { initializer { CutoutViewModel(application, path) } },
    )
    val voiceover: VoiceoverViewModel = viewModel(
        key = "$path#$session#voiceover",
        factory = viewModelFactory { initializer { VoiceoverViewModel(application) } },
    )
    val catalogue: CatalogueViewModel = viewModel(
        key = "catalogue",
        factory = viewModelFactory { initializer { CatalogueViewModel(application) } },
    )
    val ui by model.ui.collectAsStateWithLifecycle()
    val cutoutUi by cutout.ui.collectAsStateWithLifecycle()
    val captionsUi by captions.ui.collectAsStateWithLifecycle()
    val talkCutUi by talkcut.ui.collectAsStateWithLifecycle()
    val speechUi by speech.ui.collectAsStateWithLifecycle()
    val exportState by model.exports.state.collectAsStateWithLifecycle()
    val modelStoreUi by model.models.state.collectAsStateWithLifecycle()
    // What the editor says (undo, play, pause, import…) reaches the screen
    // reader in the app itself: invisible on screen, and outside the system
    // toast that the 屏幕浮窗提示 switch turns off.
    val localView = LocalView.current
    var liveAnnouncement by remember { mutableStateOf("") }
    var liveToggle by remember { mutableStateOf(false) }
    LaunchedEffect(model) {
        model.announcements.collect { message ->
            liveToggle = !liveToggle
            liveAnnouncement = if (liveToggle) message else "$message​"
        }
    }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pendingTool by remember { mutableStateOf(startTool) }
    var awaitingInitialImport by remember { mutableStateOf(initialImport != null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    LaunchedEffect(ui.view != null, initialImport) {
        val pending = initialImport ?: return@LaunchedEffect
        if (ui.view != null) {
            awaitingInitialImport = true
            onInitialImportConsumed()
            model.import(pending.uris, audio = false, original = pending.original)
        }
    }
    LaunchedEffect(ui.view != null, initialImport, ui.importing, pendingTool) {
        val toolName = pendingTool ?: return@LaunchedEffect
        if (ui.view != null && initialImport == null && ui.importing == null) {
            val hasClips = ui.view?.clips?.isNotEmpty() == true
            if (!awaitingInitialImport || hasClips) {
                panel = when (toolName) {
                    "captions" -> Panel.Captions
                    "speech" -> Panel.Speech
                    "talkcut" -> Panel.TalkCut
                    else -> null
                }
            }
            awaitingInitialImport = false
            pendingTool = null
        }
    }
    // Announce background task completion/failure when the user has already left the panel (U2).
    var prevSoundMixing by remember { mutableStateOf(false) }
    LaunchedEffect(ui.soundMixing) {
        if (prevSoundMixing && !ui.soundMixing) model.say("语音降噪重算完成。")
        prevSoundMixing = ui.soundMixing
    }
    var prevCaptionsStep by remember { mutableStateOf(captionsUi.step) }
    LaunchedEffect(captionsUi.step, captionsUi.error) {
        if (prevCaptionsStep == CaptionsStep.Hearing && panel != Panel.Captions) {
            if (captionsUi.step == CaptionsStep.Review) model.say("字幕识别已完成，打开「字幕」可核对放入。")
            else if (captionsUi.error != null) model.say("字幕识别失败：${captionsUi.error}")
        }
        prevCaptionsStep = captionsUi.step
    }
    var prevTalkStep by remember { mutableStateOf(talkCutUi.step) }
    LaunchedEffect(talkCutUi.step, talkCutUi.error) {
        if (prevTalkStep == TalkStep.Hearing && panel != Panel.TalkCut) {
            if (talkCutUi.step == TalkStep.Ready) model.say("剪口播转写已完成，打开「剪口播」可勾选剪辑。")
            else if (talkCutUi.error != null) model.say("剪口播转写失败：${talkCutUi.error}")
        }
        prevTalkStep = talkCutUi.step
    }
    var prevTalkSoundBusy by remember { mutableStateOf(false) }
    LaunchedEffect(talkCutUi.soundBusy) {
        if (prevTalkSoundBusy && !talkCutUi.soundBusy && panel != Panel.TalkCut) {
            val found = talkCutUi.soundCuts?.size ?: 0
            model.say(if (found > 0) "停顿检测完成，找到 $found 段停顿。" else "停顿检测完成，没有找到够长的停顿。")
        }
        prevTalkSoundBusy = talkCutUi.soundBusy
    }
    var shownPanel by remember { mutableStateOf(panel) }
    if (panel != null) shownPanel = panel
    // A long panel may take the preview's room; every panel starts docked.
    var panelExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(panel) { panelExpanded = false }
    // The tools past the toolbar's five, while the 更多 sheet shows them.
    var moreTools by remember { mutableStateOf<List<Tool>>(emptyList()) }
    // Which mask layer the panel and the preview's handles edit.
    var maskLayer by remember { mutableIntStateOf(0) }
    // The title "朗读" opens the speech sheet for; null is free text.
    var speechText by remember { mutableStateOf<String?>(null) }
    // Snapshot the speech sheet's target title/mode on open so changing selection outside does not mislead (F-17).
    var speechTitle by remember { mutableStateOf("文字朗读") }
    var speechReplaceSound by remember { mutableStateOf(false) }
    // The sheet starts reading as soon as it opens: the caption line asked.
    var speechAuto by remember { mutableStateOf(false) }
    // Whether TalkCut was opened from a selected main-track clip (defaults scope to clip) or project bar (whole track).
    var talkCutFromClip by remember { mutableStateOf(false) }
    var catalogueShelf by remember { mutableStateOf<Shelf?>(null) }
    var catalogueAdjust by remember { mutableStateOf(false) }
    var catalogueScope by remember { mutableStateOf(ApplyScope.Clip) }
    val talkbackOn = remember {
        (application.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled == true
    }
    var listMode by remember { mutableStateOf(talkbackOn) }
    var jumping by remember { mutableStateOf(false) }
    var addSheet by remember { mutableStateOf(false) }
    var canvasSheet by remember { mutableStateOf(false) }
    var purgeOpen by remember { mutableStateOf(false) }
    var purgeItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var pickingMedia by remember { mutableStateOf(false) }
    var pickingOverlay by remember { mutableStateOf(false) }
    // Where a main-track add lands: after the selected clip, none for the
    // quick add, which puts pictures at the end.
    var insertAt by remember { mutableStateOf<Double?>(null) }
    // The main track's own add: after the selected clip there, else at the
    // end of the pictures.
    val addToMain = {
        insertAt = ui.view?.let { v ->
            val mainId = v.tracks.getOrNull(mainTrackIndex(v))?.id
            val clip = ui.selected?.let(v::clip)
            val picture = clip != null && (clip.kind == ClipKind.Video || clip.kind == ClipKind.Image)
            if (picture && clip.trackId == mainId) clip.end else v.pictureEnd
        }
        pickingOverlay = false
        pickingMedia = true
    }
    var exporting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var savingTemplate by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var inlineEdit by remember { mutableStateOf<String?>(null) }
    var brushClip by remember { mutableStateOf<Clip?>(null) }

    // Pause when the app is covered; save when it is no longer seen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    voiceover.onHostPause(model)
                    model.pause()
                }
                Lifecycle.Event.ON_STOP -> model.save()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Pause preview whenever the full-screen MediaPicker covers the editor (F-08).
    LaunchedEffect(pickingMedia) {
        if (pickingMedia) model.pause()
    }
    var confirmDiscardVoiceover by remember { mutableStateOf(false) }
    var confirmCancelExport by remember { mutableStateOf(false) }
    BackHandler {
        when {
            pickingMedia -> {
                pickingMedia = false
                // Leaving the picker any way cancels what it was opened for:
                // otherwise the next main-track pick lands as an overlay.
                pickingOverlay = false
                insertAt = null
            }
            inlineEdit != null -> inlineEdit = null
            fullscreen -> fullscreen = false
            panel != null -> {
                if (panel == Panel.Voiceover && voiceover.ui.value.state is VoiceoverState.Recording) {
                    confirmDiscardVoiceover = true
                } else {
                    if (panel == Panel.Speech) speech.detach()
                    if (panel == Panel.Voiceover) voiceover.discard()
                    if (panel == Panel.TalkCut) talkcut.stopPreview(model)
                    panel = null
                    speechAuto = false
                }
            }
            ui.selected != null -> model.select(null)
            else -> model.close(onClosed, deleteIfUntouched = cleanIfEmpty)
        }
    }
    if (confirmDiscardVoiceover) {
        AlertDialog(
            onDismissRequest = { confirmDiscardVoiceover = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("正在录音", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("返回会丢弃正在录制的这段配音，确认丢弃吗？", style = ConcatType.bodySmall, color = ConcatColors.fgMuted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscardVoiceover = false
                    voiceover.discard()
                    panel = null
                }) { Text("丢弃并返回", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscardVoiceover = false }) { Text("继续录音") } },
        )
    }

    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.import(uris, audio = true)
    }
    val pickReplacement = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        model.replace(uri)
    }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        model.setCoverPicture(uri)
    }
    val pickReplacementSound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        model.replace(uri)
    }

    // Global sound layers (denoise) are settings, not tracks: they never
    // reach the timeline, so nobody can select one and find clip actions on it.
    val view = ui.view?.withoutSoundLayers()
    val coverImage = remember(ui.cover) { ui.cover?.asImageBitmap() }
    val selected = view?.clip(ui.selected)
    val mainTrackId = view?.let { v -> v.tracks.getOrNull(mainTrackIndex(v))?.id }
    // What the selected clip is, in words, so every panel can say what it acts on.
    val selectedKind: String? = selected?.let { clip ->
        when {
            view?.tracks?.firstOrNull { it.id == clip.trackId }?.captions != null -> "字幕"
            clip.kind == ClipKind.Text -> "文字"
            clip.kind == ClipKind.Video -> "视频"
            clip.kind == ClipKind.Image -> "图片"
            clip.kind == ClipKind.Audio -> "音频"
            clip.kind == ClipKind.Transition -> "转场"
            clip.kind == ClipKind.Shape -> "图形"
            else -> "片段"
        }
    }
    val captionLaneIds = view?.tracks?.filter { it.captions != null }?.map { it.id }?.toSet().orEmpty()
    val captionLines = view?.clips?.filter { it.kind == ClipKind.Text && it.trackId in captionLaneIds }?.sortedBy { it.start }.orEmpty()
    val captionIndex = selected?.let { clip -> captionLines.indexOfFirst { it.id == clip.id } } ?: -1
    val panelScope: String? = selected?.let { clip ->
        val fps = view?.fps ?: 30.0
        if (captionIndex >= 0) {
            "作用于：第 ${captionIndex + 1} 句字幕（只改这一句，不改全部字幕的样式）"
        } else {
            "作用于：当前${selectedKind}片段「${(view?.let { clipLabel(it, clip) } ?: clip.name).take(16)}」 · ${timecode(clip.start, fps)}–${timecode(clip.end, fps)}"
        }
    }
    val barContext = if (selected == null) {
        "当前层级：项目与画布"
    } else if (captionIndex >= 0) {
        "当前层级：字幕片段「第 ${captionIndex + 1} 句」"
    } else {
        "当前层级：${selectedKind}片段「${(view?.let { clipLabel(it, selected) } ?: selected.name).take(16)}」"
    }

    // A clip's panels go when the clip does; deferred-commit draft panels close when switching clips (P2-4).
    var lastSelectedId by remember { mutableStateOf(selected?.id) }
    LaunchedEffect(selected?.id) {
        val currentId = selected?.id
        if (currentId == null && panel in CLIP_PANELS) {
            panel = null
        } else if (currentId != null && panel == Panel.TextNew) {
            panel = null
        } else if (currentId != lastSelectedId && panel in setOf(Panel.TextEdit, Panel.CaptionText, Panel.Freeze, Panel.TransitionDuration)) {
            panel = null
        }
        lastSelectedId = currentId
    }

    // One body for both hosts: dock panels sit over the timeline, pages cover
    // the editor. A panel is only ever shown through this one switch.
    var lastFocusKey by remember { mutableStateOf<String?>(null) }
    var restoreFocusOnClose by remember { mutableStateOf(false) }
    val triggerFocus = remember { FocusRequester() }
    LaunchedEffect(panel, addSheet, canvasSheet, catalogueShelf) {
        val anyOpen = panel != null || addSheet || canvasSheet || catalogueShelf != null
        if (anyOpen) {
            restoreFocusOnClose = true
        } else if (restoreFocusOnClose && lastFocusKey != null) {
            restoreFocusOnClose = false
            // P2-5: Wait one frame so Toolbar finishes layout before requesting focus.
            androidx.compose.runtime.withFrameNanos { }
            runCatching { triggerFocus.requestFocus() }
            runCatching { localView.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED) }
        }
    }
    val closePanel: () -> Unit = {
        if (panel == Panel.TalkCut) talkcut.stopPreview(model)
        panel = null
        speechAuto = false
    }
    val panelContent: @Composable (Panel?) -> Unit = { which ->
        when (which) {
            Panel.Speed -> selected?.let { clip ->
                SpeedPanel(
                    clip,
                    { scope, s, k -> model.setSpeed(scope, s, k) },
                    { scope, curve -> model.setSpeedCurve(scope, curve) },
                    closePanel,
                )
            }
            Panel.Blend -> selected?.let { clip -> BlendPanel(clip, model::setBlend, closePanel) }
            Panel.Stabilize -> selected?.let { clip ->
                StabilizePanel(
                    clip,
                    onToggle = { scope, on -> model.setStabilize(scope, on) },
                    stabilizedForScope = model::isStabilizedForScope,
                    onClose = closePanel,
                )
            }
            Panel.Markers -> selected?.let { clip ->
                MarkersPanel(
                    clip,
                    { model.playhead.value },
                    model::scrubTo,
                    model::addMarker,
                    model::removeMarker,
                    model::clearMarkers,
                    closePanel,
                    onAutoBeats = { sensitivity, done -> model.autoBeatMarkers(sensitivity, done) },
                )
            }
            Panel.ClipAudio -> selected?.let { clip ->
                val speech = model.speechForSound(clip)
                val tracks = view?.mediaOf(clip)?.audioTracks.orEmpty()
                ClipAudioPanel(
                    clip,
                    model::setVolume,
                    model::setPan,
                    model::toggleMute,
                    model::setFades,
                    model::setVoice,
                    closePanel,
                    speech = speech?.second,
                    onChangeVoice = {
                        speech?.first?.let { key ->
                            speechText = key
                            speechTitle = "更换配音"
                            speechReplaceSound = true
                            speechAuto = false
                            panel = Panel.Speech
                        }
                    },
                    audioTracks = tracks,
                    onAudioStream = { index ->
                        val track = tracks.firstOrNull { it.index == index }
                        model.setAudioStream(index, track?.let { audioTrackLabel(it, tracks.indexOf(it)) } ?: "音轨 $index")
                    },
                    onUpsertAudioEffect = { scope, id, label, params, remove ->
                        model.upsertEffectPackage(scope, id, label, params = params, audio = true, remove = remove)
                    },
                    onAutoDuck = { ratio, done -> model.autoDuckBgm(ratio, done) },
                    onClearDuck = model::clearDucking,
                    mutedForScope = model::isMutedForScope,
                    highRam = model.highRam,
                    denoiseActive = model.denoiseCovers(ApplyScope.Clip),
                    isolating = ui.isolating,
                    onIsolateVoice = model::isolateVoice,
                    onCancelIsolate = model::cancelVoiceIsolate,
                    onVoiceMix = model::setClipVoiceMix,
                )
            }
            Panel.Enhance -> selected?.let { clip ->
                EnhancePanel(
                    clip = clip,
                    enhancing = ui.enhancing,
                    onStart = model::enhanceClip,
                    onCancel = model::cancelEnhance,
                    onToggle = model::toggleClipEnhanced,
                    onClose = closePanel,
                )
            }
            Panel.Beauty -> selected?.let { clip -> BeautyPanel(clip, model, closePanel) }
            Panel.ColorAdjust -> selected?.let { clip -> ColorAdjustPanel(clip, model, closePanel) }
            Panel.ClipTiming -> selected?.let { clip ->
                ClipTimingPanel(
                    clip,
                    view ?: return@let,
                    { id, start, target -> model.move(id, start, target); model.select(id) },
                    { id, edge, delta -> model.trim(id, edge, delta); model.select(id) },
                    { name -> model.renameClip(clip.id, name) },
                    { up -> model.swapWithNeighbor(clip.id, up) },
                    closePanel,
                    allowLaneMove = captionIndex < 0,
                    title = if (captionIndex >= 0) "调这句时间" else "位置与时长",
                )
            }
            Panel.Transform -> selected?.let { clip ->
                TransformPanel(
                    clip,
                    { scope, scale, x, y, turn -> model.setTransform(clip.id, scale, x, y, turn, scope) },
                    model::setOpacity,
                    model::flip,
                    model::resetTransform,
                    closePanel,
                )
            }
            Panel.Freeze -> selected?.let { FreezePanel({ seconds -> model.freeze(seconds) }, closePanel) }
            Panel.Keyframes -> selected?.let { clip ->
                val playPos by remember(model) { derivedStateOf { (model.playhead.value * 10.0).toInt() / 10.0 } }
                val inRange = playPos >= clip.start - 1e-3 && playPos <= clip.end + 1e-3
                val at = if (clip.duration > 0) ((playPos - clip.start) / clip.duration).coerceIn(0.0, 1.0) else 0.0
                KeyframePanel(
                    clip,
                    at,
                    0.5 / ((view?.fps ?: 30.0) * clip.duration.coerceAtLeast(1e-6)),
                    { property, ease -> model.toggleOneKey(property, ease) },
                    model::clearKeysOf,
                    closePanel,
                    inRange = inRange,
                    onSeek = model::scrubTo,
                )
            }
            Panel.Crop -> selected?.let { CropPanel(it, { scope, patch -> model.setLook(scope, "裁剪", patch) }, closePanel) }
            Panel.Mask -> selected?.let { MaskPanel(it, maskLayer, { l -> maskLayer = l }, { patch -> model.setLook("蒙版", patch) }, closePanel) }
            Panel.Cutout -> selected?.let { CutoutSheet(cutout, model, it, closePanel, onBrush = { brushClip = it }) }
            Panel.Animation -> selected?.let { AnimationPanel(it, { patch -> model.setLook("动画", patch) }, closePanel) }
            Panel.TextNew -> TextPanel(null, { style -> model.saveText(null, style) }, closePanel, loadFamilies = model::fontFamilies)
            Panel.TextEdit -> selected?.let { clip ->
                TextPanel(
                    clip,
                    { style -> model.saveText(clip.id, style) },
                    closePanel,
                    loadFamilies = model::fontFamilies,
                    onPreview = { style -> model.previewText(clip.id, style) },
                    onCancelPreview = { model.cancelTextPreview(clip.id) },
                )
            }
            Panel.CaptionText -> selected?.let { clip ->
                CaptionTextPanel(
                    clip,
                    { text -> model.setCaptionText(clip.id, text) },
                    closePanel,
                )
            }
            Panel.Effects -> EffectsPanel(catalogue, model, onMore = { shelf, scopeChoice ->
                catalogueAdjust = false
                catalogueScope = scopeChoice
                catalogueShelf = shelf
                panel = null
            }, onClose = closePanel)
            Panel.Transitions -> PackagePanel(Shelf.Transitions, catalogue, model, onMore = {
                catalogueAdjust = false
                catalogueScope = ApplyScope.Clip
                catalogueShelf = Shelf.Transitions
                panel = null
            }, onClose = closePanel)
            Panel.TransitionDuration -> selected?.let { clip ->
                TransitionDurationPanel(clip, model::setTransitionDuration, closePanel)
            }
            Panel.Aspect -> view?.let { v -> AspectPanel(v, { model.setAspect(it.width, it.height) }, closePanel) }
            Panel.Background -> BackgroundPanel(view?.background, model::setBackground, model::setBackgroundPicture, closePanel)
            Panel.Cover -> CoverPanel(
                ui.cover,
                named = view?.cover != null,
                onFrame = model::setCoverFrame,
                onPicture = { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onReset = model::resetCover,
                onClose = closePanel,
            )
            Panel.Stickers -> StickersPanel(
                ui.stickers,
                { card -> model.addSticker(card, stickerName(card)) },
                closePanel,
                error = ui.stickersError,
                onRetry = model::reloadStickers,
            )
            Panel.Presets -> PresetsPanel(
                onPicture = model::addPresetPicture,
                onSolid = model::addSolidPicture,
                onSound = model::addPresetSound,
                onClose = closePanel,
            )
            Panel.Captions -> CaptionsSheet(
                captions,
                model,
                preferClip = selected?.id,
                onDismiss = closePanel,
                speech = speech,
                onOpenSpeech = { id, auto ->
                    speechText = id
                    speechTitle = "朗读这句"
                    speechReplaceSound = false
                    speechAuto = auto
                    panel = Panel.Speech
                },
            )
            Panel.TalkCut -> TalkCutSheet(
                talkcut,
                model,
                onDismiss = closePanel,
                onExpand = { panelExpanded = true },
                fromClip = talkCutFromClip,
            )
            Panel.Speech -> SpeechSheet(
                speech,
                model,
                onDismiss = closePanel,
                textClipId = speechText,
                replaceSound = speechReplaceSound,
                autoStart = speechAuto,
                title = speechTitle,
                onOpenSettings = onOpenSettings,
            )
            Panel.Voiceover -> VoiceoverSheet(voiceover, model, onDismiss = closePanel)
            Panel.Denoise -> DenoisePanel(
                covers = ApplyScope.entries.associateWith { model.denoiseCovers(it) },
                strengths = ApplyScope.entries.associateWith { model.denoiseStrength(it) },
                working = ui.soundMixing,
                onApply = model::setDenoiseStrength,
                onToggle = model::toggleDenoise,
                onClose = closePanel,
                defaultScope = if (selected != null) ApplyScope.Clip else ApplyScope.Film,
            )
            null -> Unit
        }
    }

    // System bars and the notch box the editor in; the keyboard must not,
    // or every IME animation frame would relayout the whole editor. Panels
    // that meet the keyboard lift themselves with imePadding.
    BoxWithConstraints(Modifier.fillMaxSize().background(ConcatColors.page).systemBarsPadding().displayCutoutPadding()) {
        val total = maxHeight
        val imeVisible = WindowInsets.isImeVisible
        // The keyboard and an expanded panel both need the preview's room;
        // the transport and the toolbar stay reachable either way.
        val previewHeight: Dp = when {
            imeVisible || (panel != null && panelExpanded) -> 0.dp
            fullscreen -> total - Dimens.topBar - Dimens.transport
            listMode -> total * 0.22f
            else -> total * Dimens.PREVIEW_SHARE
        }
        if (liveAnnouncement.isNotEmpty()) {
            Box(
                Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .semantics {
                        liveRegion = LiveRegionMode.Assertive
                        contentDescription = liveAnnouncement
                    },
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .semantics { isTraversalGroup = true }
                .then(
                    // While a picker or a full page covers the editor, nothing
                    // under it is read out or tapped: the covering thing is the screen.
                    if (pickingMedia) Modifier.clearAndSetSemantics {} else Modifier,
                ),
        ) {
            TopBar(
                name = view?.name ?: "",
                resolution = view?.let { resolutionLabel(it) } ?: "",
                canExport = view != null && view.clips.isNotEmpty(),
                onClose = { model.close(onClosed, deleteIfUntouched = cleanIfEmpty) },
                onRename = { renaming = true },
                onExport = { exporting = true },
                listMode = listMode,
                onToggleList = { listMode = !listMode },
                canUndo = view?.canUndo == true,
                canRedo = view?.canRedo == true,
                undoLabel = view?.undoLabel,
                redoLabel = view?.redoLabel,
                onUndo = model::undo,
                onRedo = model::redo,
                modifier = Modifier.semantics { traversalIndex = ORDER_TOP_BAR },
            )
            if (ui.busy) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().height(2.dp).clearAndSetSemantics {},
                )
            }
            val backgroundTasks = buildList {
                val runningExport = exportState as? ExportState.Running
                if (runningExport != null && !exporting) {
                    add(
                        BackgroundTask(
                            key = "export",
                            label = "导出中 · ${runningExport.stage}",
                            fraction = runningExport.fraction.coerceIn(0f, 1f),
                            onOpen = { exporting = true },
                            onCancel = if (runningExport.finalizing) null else ({ confirmCancelExport = true }),
                        ),
                    )
                }
                ui.reversing?.let { (_, fraction) ->
                    add(
                        BackgroundTask(
                            key = "reverse",
                            label = "正在倒放",
                            fraction = fraction.coerceIn(0f, 1f),
                            onOpen = null,
                            onCancel = model::cancelReverse,
                        ),
                    )
                }
                ui.isolating?.let { (clipId, fetching, fraction) ->
                    if (panel != Panel.ClipAudio) {
                        add(
                            BackgroundTask(
                                key = "voice",
                                label = if (fetching) "下载人声分离模型" else "人声分离中",
                                fraction = fraction.coerceIn(0f, 1f),
                                onOpen = {
                                    model.select(clipId)
                                    panel = Panel.ClipAudio
                                },
                                onCancel = model::cancelVoiceIsolate,
                            ),
                        )
                    }
                }
                ui.enhancing?.let { (clipId, fetching, fraction) ->
                    if (panel != Panel.Enhance) {
                        add(
                            BackgroundTask(
                                key = "enhance",
                                label = if (fetching) "下载画质增强模型" else "画质增强中",
                                fraction = fraction.coerceIn(0f, 1f),
                                onOpen = {
                                    model.select(clipId)
                                    panel = Panel.Enhance
                                },
                                onCancel = model::cancelEnhance,
                            ),
                        )
                    }
                }
                if ((cutoutUi.job != null || cutoutUi.starting) && panel != Panel.Cutout) {
                    add(
                        BackgroundTask(
                            key = "cutout",
                            label = cutoutUi.stage.ifBlank { "智能抠像分析中" },
                            fraction = cutoutUi.fraction.takeIf { it > 0f }?.coerceIn(0f, 1f),
                            onOpen = {
                                cutoutUi.jobClip?.let(model::select)
                                panel = Panel.Cutout
                            },
                            onCancel = if (cutoutUi.cancelling) null else cutout::cancel,
                        ),
                    )
                }
                if (ui.soundMixing && panel != Panel.Denoise) {
                    add(
                        BackgroundTask(
                            key = "denoise",
                            label = "语音降噪 · 后台重算声音",
                            fraction = null,
                            onOpen = { panel = Panel.Denoise },
                            onCancel = null,
                        ),
                    )
                }
                if (captionsUi.step == CaptionsStep.Hearing && panel != Panel.Captions) {
                    add(
                        BackgroundTask(
                            key = "captions",
                            label = "字幕识别 · ${captionsUi.stage.ifBlank { "识别中" }}",
                            fraction = captionsUi.fraction.takeIf { it > 0f }?.coerceIn(0f, 1f),
                            onOpen = { panel = Panel.Captions },
                            onCancel = captions::cancel,
                        ),
                    )
                }
                if (talkCutUi.step == TalkStep.Hearing && panel != Panel.TalkCut) {
                    add(
                        BackgroundTask(
                            key = "talkcut-transcribe",
                            label = "剪口播转写 · ${talkCutUi.stage.ifBlank { "转写中" }}",
                            fraction = talkCutUi.fraction.takeIf { it > 0f }?.coerceIn(0f, 1f),
                            onOpen = { panel = Panel.TalkCut },
                            onCancel = talkcut::cancel,
                        ),
                    )
                }
                if (talkCutUi.soundBusy && panel != Panel.TalkCut) {
                    add(
                        BackgroundTask(
                            key = "talkcut-sound",
                            label = "剪口播 · 正在检测停顿",
                            fraction = null,
                            onOpen = { panel = Panel.TalkCut },
                            onCancel = null,
                        ),
                    )
                }
                if (speechUi.running && panel != Panel.Speech) {
                    add(
                        BackgroundTask(
                            key = "speech",
                            label = "文字朗读 · ${speechUi.stage.ifBlank { "生成中" }}",
                            fraction = speechUi.fraction.takeIf { it > 0f }?.coerceIn(0f, 1f),
                            onOpen = { panel = Panel.Speech },
                            onCancel = speech::cancel,
                        ),
                    )
                }
                if (modelStoreUi.downloads.isNotEmpty()) {
                    val active = modelStoreUi.downloads.entries.first()
                    val dl = active.value
                    val extra = if (modelStoreUi.downloads.size > 1) " 等 ${modelStoreUi.downloads.size} 项" else ""
                    add(
                        BackgroundTask(
                            key = "model-${active.key}",
                            label = if (dl.unpacking) "模型解压中$extra" else "模型下载中$extra",
                            fraction = if (dl.unpacking) null else dl.fraction.coerceIn(0f, 1f),
                            onOpen = onOpenSettings,
                            onCancel = if (!dl.cancellable || dl.unpacking) null else ({ model.models.cancelDownload(active.key) }),
                        ),
                    )
                }
            }
            if (backgroundTasks.isNotEmpty()) {
                BackgroundTaskBar(backgroundTasks, modifier = Modifier.semantics { traversalIndex = ORDER_TASKS })
            }

            // The preview, letterboxed on L0 pure black canvas.
            val mergePreviewForA11y = listMode && !fullscreen && inlineEdit == null && previewHeight > 0.dp
            val previewSec by remember(model) { derivedStateOf { (model.playhead.value * 2.0).toInt() / 2.0 } }
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .height(previewHeight)
                    .background(ConcatColors.canvas)
                    .padding(vertical = 6.dp)
                    .then(
                        if (mergePreviewForA11y) {
                            Modifier
                                .clickable(role = Role.Button, onClick = model::togglePlay)
                                .clearAndSetSemantics {
                                    traversalIndex = ORDER_PREVIEW
                                    contentDescription = "视频预览，当前 ${spokenSeconds(previewSec)}，${if (ui.playing) "播放中，双击暂停" else "已暂停，双击播放"}"
                                }
                        } else {
                            Modifier.semantics { traversalIndex = ORDER_PREVIEW }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (view != null) {
                    val aspect = if (view.height > 0) view.width.toFloat() / view.height else 9f / 16f
                    val roomW = maxWidth - 24.dp
                    val roomH = maxHeight
                    val (w, h) = if (roomW / roomH > aspect) Pair(roomH * aspect, roomH) else Pair(roomW, roomW / aspect)
                    Box(Modifier.size(w, h).background(ConcatColors.canvas)) {
                        PreviewSurface(model, Modifier.fillMaxSize())
                        if (ui.previewSlower) SlowerPreviewNote(Modifier.align(Alignment.BottomCenter))
                        if (!mergePreviewForA11y) PreviewOverlay(
                            view = view,
                            playhead = model.playhead,
                            selected = if (inlineEdit != null) null else ui.selected,
                            mainTrackId = mainTrackId,
                            bounds = ui.bounds,
                            onSelect = model::select,
                            onCommit = { id, p -> model.setTransform(id, p.scale, p.offsetX, p.offsetY, p.rotation) },
                            onEditText = {
                                model.pause()
                                inlineEdit = it
                            },
                            mask = if (panel == Panel.Mask) selected?.let { c ->
                                c.masks.getOrNull(maskLayer.coerceIn(0, (c.masks.size - 1).coerceAtLeast(0)))
                            } else null,
                            onMaskCommit = { edited ->
                                val c = selected
                                if (c != null) {
                                    val index = maskLayer.coerceIn(0, (c.masks.size - 1).coerceAtLeast(0))
                                    val out = org.json.JSONArray()
                                    c.masks.forEachIndexed { i, m -> out.put(if (i == index) edited else m) }
                                    model.setLook("蒙版", JSONObject().put("masks", out))
                                }
                            },
                        )
                        inlineEdit?.let { id ->
                            view.clip(id)?.let { clip ->
                                InlineTextEditor(
                                    clip,
                                    w,
                                    h,
                                    onDone = { content ->
                                        model.saveText(clip.id, JSONObject(clip.text?.toString() ?: "{}").put("content", content))
                                        inlineEdit = null
                                    },
                                    onCancel = { inlineEdit = null },
                                )
                            }
                        }
                    }
                }
            }

            if (!imeVisible || total >= 460.dp) {
                Transport(
                    playhead = model.playhead,
                    duration = view?.duration ?: 0.0,
                    playing = ui.playing,
                    fullscreen = fullscreen,
                    compact = imeVisible,
                    onPlay = model::togglePlay,
                    onSeek = model::scrubTo,
                    onJump = { jumping = true },
                    onFullscreen = { fullscreen = !fullscreen },
                    modifier = Modifier.semantics { traversalIndex = ORDER_TRANSPORT },
                )
            }

            if (!fullscreen) {
                // Clipped, so a panel sliding up never draws over the toolbar.
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds().semantics { traversalIndex = ORDER_TIMELINE }) {
                    val room = maxHeight
                    if (view != null) {
                        if (listMode) {
                            AccessibleTimeline(
                                view = view,
                                projectPath = path,
                                playhead = model.playhead,
                                selected = ui.selected,
                                onScrub = model::scrubTo,
                                onSelect = model::select,
                                onAddMedia = { addSheet = true },
                                onAddToMain = addToMain,
                                onTrackVisible = model::setTrackVisible,
                                onTrackMuted = model::setTrackMuted,
                                onSelectAtPlayhead = { model.selectAtPlayhead(null) },
                                onSplitClip = { id -> model.select(id); model.split() },
                                onDeleteClip = { id -> model.select(id); model.delete() },
                                modifier = Modifier.fillMaxSize().semantics { traversalIndex = 0f }
                                    .then(if (panel != null) Modifier.clearAndSetSemantics {} else Modifier),
                            )
                        } else {
                            Timeline(
                                view = view,
                                projectPath = path,
                                media = application.concat.media,
                                playhead = model.playhead,
                                selected = ui.selected,
                                playing = ui.playing,
                                onScrub = { seconds, live -> model.scrubTo(seconds, live, pauseIfPlaying = live) },
                                onSelect = model::select,
                                onMove = model::move,
                                onReorderMain = model::reorderMainClip,
                                onTrim = model::trim,
                                onTrimPreview = model::previewFrame,
                                onAddMedia = addToMain,
                                onTransition = { next ->
                                    model.select(next)
                                    panel = Panel.Transitions
                                },
                                onMuteTrack = model::setTrackSoundMuted,
                                onCover = {
                                    model.select(null)
                                    panel = Panel.Cover
                                },
                                cover = coverImage,
                                modifier = Modifier.fillMaxSize()
                                    .then(if (panel != null) Modifier.clearAndSetSemantics {} else Modifier),
                            )
                        }
                    }
                    if (panel != null) {
                        PanelSlot(
                            visible = true,
                            modifier = Modifier.align(Alignment.BottomCenter).semantics { traversalIndex = 1f },
                        ) {
                            val long = shownPanel in EXPANDABLE_PANELS
                            CompositionLocalProvider(
                                LocalPanelScope provides (if (shownPanel in QUIET_SCOPE_PANELS && captionIndex < 0) null else panelScope),
                                LocalPanelChrome provides PanelChrome(long, panelExpanded) { panelExpanded = !panelExpanded },
                            ) {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .then(
                                            if (panelExpanded) Modifier.fillMaxHeight()
                                            else Modifier.heightIn(max = room),
                                        ),
                                ) { panelContent(shownPanel) }
                            }
                        }
                    }
                }

                if (!imeVisible) {
                    val tools = toolsFor(
                        selected = selected,
                        view = view,
                        mainTrackId = mainTrackId,
                        captionIndex = captionIndex,
                        panel = panel,
                        actions = ToolActions(
                            openPanel = {
                                if (it == Panel.Mask) maskLayer = 0
                                val opening = panel != it
                                if (opening && it in VISUAL_FOCUS_PANELS) {
                                    selected?.let { clip ->
                                        val at = model.playhead.value
                                        if (at < clip.start - 1e-3 || at >= clip.end - 1e-3) {
                                            model.scrubTo(clip.start)
                                        }
                                    }
                                }
                                panel = if (opening) it else null
                            },
                            openTalkCut = { fromClip ->
                                talkCutFromClip = fromClip
                                panel = if (panel == Panel.TalkCut) null else Panel.TalkCut
                            },
                            openSpeech = { id, title, replaceSound ->
                                speechText = id
                                speechTitle = title
                                speechReplaceSound = replaceSound
                                speechAuto = false
                                panel = Panel.Speech
                            },
                            deselect = {
                                model.select(null)
                                panel = null
                            },
                            openAddSheet = { addSheet = true },
                            openCanvasSheet = { canvasSheet = true },
                            replace = { sound ->
                                if (sound) pickReplacementSound.launch(arrayOf("audio/*"))
                                else pickReplacement.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            },
                            reversing = ui.reversing,
                            selectMain = { model.selectAtPlayhead(null) },
                            split = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                model.split()
                            },
                            catalogue = { shelf, adjust ->
                                catalogueAdjust = adjust
                                catalogueScope = ApplyScope.Clip
                                catalogueShelf = shelf
                            },
                            model = model,
                        ),
                    )
                    Toolbar(
                        tools,
                        key = "${selected?.kind}-${selected != null}-${captionIndex >= 0}",
                        context = barContext,
                        hasSelection = selected != null,
                        onMore = { moreTools = it },
                        focusKey = lastFocusKey,
                        focusRequester = triggerFocus,
                        onRecordFocus = { lastFocusKey = it },
                        modifier = Modifier.semantics { traversalIndex = ORDER_TOOLBAR },
                    )
                }
            }
        }

        if (moreTools.isNotEmpty()) {
            val recentKey = "recent:${selected?.kind?.name ?: "none"}"
            MoreToolsSheet(
                moreTools,
                recentKey = recentKey,
                onPick = { tool ->
                    moreTools = emptyList()
                    tool.onClick()
                },
                onDismiss = { moreTools = emptyList() },
            )
        }

        // The picker covers the editor inside this window: full-screen
        // dialogs on some phones lay their content out taller than the
        // window they are given, cutting the bottom row off.
        if (pickingMedia) {
            MediaPicker(
                onDismiss = { pickingMedia = false; pickingOverlay = false; insertAt = null },
                onPicked = { uris, original ->
                    val overlay = pickingOverlay
                    pickingMedia = false
                    pickingOverlay = false
                    val at = insertAt
                    insertAt = null
                    if (overlay) model.importOverlay(uris, original = original, insertAt = at)
                    else model.import(uris, audio = false, original = original, insertAt = at)
                },
                modifier = Modifier.matchParentSize(),
            )
        }

    }

    catalogueShelf?.let { shelf ->
        CatalogueSheet(shelf, catalogue, model, catalogueAdjust, onDismiss = { catalogueShelf = null }, scope = catalogueScope)
    }
    if (exporting) ExportSheet(model, onDismiss = { exporting = false })
    brushClip?.let { clip ->
        val media = view?.mediaOf(clip)?.path
        if (!media.isNullOrEmpty()) {
            CutoutBrushDialog(model, cutout, clip, media, onDismiss = { brushClip = null })
        }
    }
    if (jumping) JumpDialog(model.playhead.value, view?.duration ?: 0.0, onDismiss = { jumping = false }, onJump = { model.scrubTo(it); jumping = false })
    ui.importing?.let { imp ->
        Dialog(onDismissRequest = { }) {
            Surface(shape = RoundedCornerShape(Radii.lg), color = ConcatColors.dialogSurface) {
                Column(
                    Modifier.padding(Spacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text("正在导入", style = ConcatType.title, color = ConcatColors.fg)
                    if (imp.name.isNotBlank()) {
                        Text(imp.name, style = ConcatType.label, color = ConcatColors.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val fraction = imp.fraction?.coerceIn(0f, 1f)
                        ?: if (imp.total > 0) imp.done.toFloat() / imp.total else 0f
                    Text(
                        if (imp.fraction != null) "压缩中" else "第 ${minOf(imp.done + 1, imp.total)} 个，共 ${imp.total} 个",
                        style = ConcatType.body, color = ConcatColors.fg,
                    )
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                        color = ConcatColors.accent,
                        trackColor = ConcatColors.raised,
                    )
                    Text("${(fraction * 100).toInt()}%", style = ConcatType.label, color = ConcatColors.accent)
                    TextButton(onClick = { model.cancelImport() }) { Text("取消") }
                }
            }
        }
    }
    if (addSheet) {
        ListSheet(
            title = "添加素材",
            scope = null,
            entries = listOf(
                SheetEntry("视频或图片到主轨") {
                    addSheet = false
                    addToMain()
                },
                SheetEntry("画中画素材", "叠在主轨画面上") {
                    addSheet = false
                    insertAt = model.playhead.value
                    pickingOverlay = true
                    pickingMedia = true
                },
                SheetEntry("导入音频") {
                    addSheet = false
                    pickAudio.launch(arrayOf("audio/*"))
                },
                SheetEntry("录音配音") {
                    addSheet = false
                    panel = Panel.Voiceover
                },
                SheetEntry("图形贴纸") {
                    addSheet = false
                    panel = Panel.Stickers
                },
                SheetEntry("新建文字") {
                    addSheet = false
                    panel = Panel.TextNew
                },
                SheetEntry("内置素材", "纯色、绿幕、测试卡与音效") {
                    addSheet = false
                    panel = Panel.Presets
                },
            ),
            onDismiss = { addSheet = false },
        )
    }
    if (canvasSheet) {
        ListSheet(
            title = "画布与项目",
            scope = null,
            entries = listOf(
                SheetEntry("画布比例") {
                    canvasSheet = false
                    panel = Panel.Aspect
                },
                SheetEntry("画布背景") {
                    canvasSheet = false
                    panel = Panel.Background
                },
                SheetEntry("项目封面") {
                    canvasSheet = false
                    panel = Panel.Cover
                },
                SheetEntry("移出未用引用", "仅清理本工程清单，不删手机文件") {
                    canvasSheet = false
                    scope.launch {
                        val list = model.unusedMedia()
                        if (list.isEmpty()) model.say("没有未使用的素材。")
                        purgeItems = list
                        purgeOpen = list.isNotEmpty()
                    }
                },
                SheetEntry("重命名项目") {
                    canvasSheet = false
                    renaming = true
                },
                SheetEntry("存为我的模板") {
                    canvasSheet = false
                    savingTemplate = true
                },
                SheetEntry("应用设置") {
                    canvasSheet = false
                    onOpenSettings()
                },
            ),
            onDismiss = { canvasSheet = false },
        )
    }
    if (purgeOpen) {
        AlertDialog(
            onDismissRequest = { purgeOpen = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("移出未用引用", style = ConcatType.title) },
            text = { Text("从本工程素材库移出 ${purgeItems.size} 个时间轴未引用的条目？文件会留在手机里，可随时在应用设置 → 存储管理永久清理。") },
            confirmButton = {
                TextButton(onClick = {
                    model.purgeMedia(purgeItems)
                    purgeItems = emptyList()
                    purgeOpen = false
                }) { Text("移除") }
            },
            dismissButton = { TextButton(onClick = { purgeOpen = false }) { Text("保留") } },
        )
    }
    if (renaming && view != null) {
        RenameDialog(view.name, onDismiss = { renaming = false }) {
            model.rename(it)
            renaming = false
        }
    }
    if (savingTemplate && view != null) {
        SaveTemplateDialog(
            defaultName = "${view.name} 模板",
            onDismiss = { savingTemplate = false },
            onSave = { tplName ->
                savingTemplate = false
                model.saveAsTemplate(tplName)
            },
        )
    }
    if (confirmCancelExport) {
        AlertDialog(
            onDismissRequest = { confirmCancelExport = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("取消导出", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("当前导出正在进行中，确定要取消吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCancelExport = false
                    model.exports.cancel()
                }) { Text("取消导出", color = ConcatColors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancelExport = false }) { Text("继续导出") }
            },
        )
    }
}

/** Where a tool's panel slides up from the toolbar, and back down. */
@Composable
private fun PanelSlot(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(Motion.tweenMedium()) { it } + fadeIn(Motion.tweenShort()),
        exit = slideOutVertically(Motion.tweenShort()) { it } + fadeOut(Motion.tweenShort()),
    ) { content() }
}

private fun resolutionLabel(view: ProjectView): String = when (minOf(view.width, view.height)) {
    in 2000..Int.MAX_VALUE -> "4K"
    in 1300..1999 -> "2K"
    in 1000..1299 -> "1080P"
    in 700..999 -> "720P"
    else -> "${minOf(view.width, view.height)}P"
}

private data class BackgroundTask(
    val key: String,
    val label: String,
    val fraction: Float?,
    val onOpen: (() -> Unit)?,
    val onCancel: (() -> Unit)?,
)

/**
 * Unified top progress bar for all long-running tasks that continue after
 * their panel is closed (export, reverse, cutout, denoise, captions, talkcut,
 * speech, model downloads). Collapses to one row when multiple tasks run.
 */
@Composable
private fun BackgroundTaskBar(tasks: List<BackgroundTask>, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val shown = if (expanded || tasks.size <= 1) tasks else listOf(tasks.first())
    Column(modifier.fillMaxWidth().background(ConcatColors.dockSurface)) {
        shown.forEachIndexed { index, task ->
            val pct = task.fraction?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
            val tenth = pct?.let { (it / 10) * 10 }
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = Spacing.md, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Text(
                        if (pct != null) "${task.label} $pct%" else task.label,
                        style = ConcatType.caption,
                        color = ConcatColors.fgHot,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .clearAndSetSemantics {
                                liveRegion = LiveRegionMode.Polite
                                contentDescription = if (tenth != null) "${task.label}，已完成 $tenth%" else task.label
                            },
                    )
                    if (index == 0 && tasks.size > 1) {
                        Box(
                            Modifier
                                .height(44.dp)
                                .clickable(role = Role.Button) { expanded = !expanded }
                                .semantics {
                                    contentDescription = if (expanded) "收起后台任务列表" else "还有 ${tasks.size - 1} 个后台任务，展开查看"
                                }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(ConcatColors.controlFill)
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (expanded) "收起" else "+${tasks.size - 1}",
                                    style = ConcatType.caption,
                                    color = ConcatColors.fgMuted,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                        }
                    }
                    if (task.onOpen != null) {
                        Box(
                            Modifier
                                .height(44.dp)
                                .clip(RoundedCornerShape(Radii.sm))
                                .clickable(role = Role.Button, onClick = task.onOpen)
                                .semantics { contentDescription = "打开${task.label}面板" }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("查看", style = ConcatType.caption, color = ConcatColors.accent, modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                    if (task.onCancel != null) {
                        Box(
                            Modifier
                                .height(44.dp)
                                .clip(RoundedCornerShape(Radii.sm))
                                .clickable(role = Role.Button, onClick = task.onCancel)
                                .semantics { contentDescription = "取消${task.label}" }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("取消", style = ConcatType.caption, color = ConcatColors.fgMuted, modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                }
                if (task.fraction != null) {
                    LinearProgressIndicator(
                        progress = { task.fraction },
                        modifier = Modifier.fillMaxWidth().height(2.dp).clearAndSetSemantics {},
                        color = ConcatColors.accent,
                        trackColor = ConcatColors.controlFill,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp).clearAndSetSemantics {},
                        color = ConcatColors.accent,
                        trackColor = ConcatColors.controlFill,
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
    }
}

@Composable
private fun TopBar(
    name: String,
    resolution: String,
    canExport: Boolean,
    onClose: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    listMode: Boolean,
    onToggleList: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    undoLabel: String? = null,
    redoLabel: String? = null,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val undoDesc = EditLabels.spoken(undoLabel)?.let { "撤销：$it" } ?: "撤销"
    val redoDesc = EditLabels.spoken(redoLabel)?.let { "还原：$it" } ?: "还原"
    Column(modifier.fillMaxWidth().background(ConcatColors.chrome)) {
        Row(
            Modifier.fillMaxWidth().height(Dimens.topBar).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(ConcatIcons.Close, "保存并关闭", onClose, box = 44.dp)
            IconAction(ConcatIcons.Undo, undoDesc, onUndo, enabled = canUndo, size = 20.dp, box = 44.dp)
            IconAction(ConcatIcons.Redo, redoDesc, onRedo, enabled = canRedo, size = 20.dp, box = 44.dp)
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .clickable(onClickLabel = "重命名", onClick = onRename)
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name,
                    style = ConcatType.heading,
                    color = ConcatColors.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Spacing.xs).clearAndSetSemantics {},
                )
            }
            IconAction(
                icon = if (listMode) ConcatIcons.Film else ConcatIcons.Dopesheet,
                label = if (listMode) "切到画面时间轴" else "切到列表时间轴",
                onClick = onToggleList,
                size = 20.dp,
                box = 44.dp,
                tint = if (listMode) ConcatColors.accent else ConcatColors.fg,
            )
            Spacer(Modifier.width(Spacing.xs))
            AccentButton(
                "导出",
                onExport,
                enabled = canExport,
                height = 34.dp,
                modifier = Modifier.padding(end = Spacing.xs).semantics {
                    contentDescription = if (resolution.isNotEmpty()) "导出视频，当前 $resolution" else "导出视频"
                },
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
    }
}

@Composable
private fun Transport(
    playhead: State<Double>,
    duration: Double,
    playing: Boolean,
    fullscreen: Boolean,
    compact: Boolean = false,
    onPlay: () -> Unit,
    onSeek: (Double) -> Unit,
    onJump: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // P-01: Scope playhead reads inside Transport so playback ticks never recompose EditorScreen.
    val position by remember(playhead) { derivedStateOf { (playhead.value * 5.0).toInt() / 5.0 } }
    val barHeight = if (compact) Dimens.transportCompact else Dimens.transport
    Column(modifier.fillMaxWidth().background(ConcatColors.chrome)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        Row(
            Modifier.fillMaxWidth().height(barHeight).padding(horizontal = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .height(if (compact) 36.dp else 44.dp)
                    .clip(RoundedCornerShape(Radii.sm))
                    .clickable(enabled = duration > 0, onClick = onJump)
                    .semantics { contentDescription = "当前 ${spokenSeconds(position)}，全长 ${spokenSeconds(duration)}，跳转时间" }
                    .padding(horizontal = Spacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = ConcatColors.fgHot)) { append(shortTimecode(position)) }
                        withStyle(SpanStyle(color = ConcatColors.fgDim)) { append(" / " + shortTimecode(duration)) }
                    },
                    style = ConcatType.timecode,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            Spacer(Modifier.weight(1f))
            if (!compact) {
                IconAction(
                    ConcatIcons.SkipBack,
                    "跳到开头",
                    { onSeek(0.0) },
                    enabled = duration > 0 && position > 0.01,
                    size = 18.dp,
                    box = 44.dp,
                )
            }
            IconAction(
                ConcatIcons.StepBack,
                "后退 1 秒",
                { onSeek((position - 1.0).coerceAtLeast(0.0)) },
                enabled = duration > 0 && position > 0.01,
                size = 18.dp,
                box = 44.dp,
            )
            IconAction(
                if (playing) ConcatIcons.Pause else ConcatIcons.Play,
                if (playing) "暂停" else "播放",
                onPlay,
                enabled = duration > 0,
                size = 24.dp,
                box = 44.dp,
                tint = ConcatColors.fgHot,
            )
            if (!compact) {
                IconAction(
                    ConcatIcons.StepForward,
                    "前进 1 秒",
                    { onSeek((position + 1.0).coerceAtMost(duration)) },
                    enabled = duration > 0 && position < duration - 0.01,
                    size = 18.dp,
                    box = 44.dp,
                )
                IconAction(
                    ConcatIcons.SkipForward,
                    "跳到结尾",
                    { onSeek(duration) },
                    enabled = duration > 0 && position < duration - 0.01,
                    size = 18.dp,
                    box = 44.dp,
                )
            }
            Spacer(Modifier.weight(1f))
            if (!compact) {
                IconAction(
                    if (fullscreen) ConcatIcons.FullScreenExit else ConcatIcons.FullScreen,
                    if (fullscreen) "退出全屏" else "全屏",
                    onFullscreen,
                    size = 18.dp,
                    box = 44.dp,
                    tint = if (fullscreen) ConcatColors.accent else ConcatColors.fg,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
    }
}

/** Where to jump: "1:23", "01:23.5" or "83". */
@Composable
private fun JumpDialog(current: Double, duration: Double, onDismiss: () -> Unit, onJump: (Double) -> Unit) {
    var text by remember { mutableStateOf(shortTimecode(current)) }
    var invalid by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun submit() {
        val parsed = parseJump(text)
        if (parsed != null && parsed >= 0.0) {
            onJump(parsed.coerceIn(0.0, duration))
            onDismiss()
        } else {
            invalid = true
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.dialogSurface,
        title = { Text("跳转时间", style = ConcatType.title, color = ConcatColors.fgHot) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        invalid = false
                    },
                    singleLine = true,
                    isError = invalid,
                    label = { Text("分:秒 或 秒数") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.focusRequester(focus),
                )
                if (invalid) {
                    Text(
                        "格式不对，请输入如 1:23、01:23.5 或 83。",
                        style = ConcatType.caption,
                        color = ConcatColors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsed = parseJump(text)
                if (parsed != null && parsed >= 0.0) {
                    onJump(parsed.coerceIn(0.0, duration))
                    onDismiss()
                } else {
                    invalid = true
                }
            }) { Text("跳转") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun parseJump(text: String): Double? {
    val parts = text.trim().split(':')
    return try {
        when (parts.size) {
            1 -> parts[0].toDoubleOrNull()
            2 -> parts[0].toDouble() * 60 + parts[1].toDouble()
            3 -> parts[0].toDouble() * 3600 + parts[1].toDouble() * 60 + parts[2].toDouble()
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

private val DEFAULT_RECENT_LABELS = listOf("变速与曲线", "画面变换", "抠像", "调色")

@Composable
private fun MoreToolsSheet(
    tools: List<Tool>,
    recentKey: String,
    onPick: (Tool) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("more-tools-recent", android.content.Context.MODE_PRIVATE) }
    val recentLabels = remember(recentKey, tools) {
        val stored = prefs.getString(recentKey, null)
            ?.split('|')
            ?.filter { it.isNotBlank() }
            .orEmpty()
        (stored + DEFAULT_RECENT_LABELS).distinct()
    }
    val recentTools = remember(tools, recentLabels) {
        recentLabels.mapNotNull { name -> tools.firstOrNull { it.label == name } }.take(4)
    }
    fun pick(tool: Tool) {
        val next = (listOf(tool.label) + recentLabels.filter { it != tool.label }).take(4)
        prefs.edit().putString(recentKey, next.joinToString("|")).apply()
        onPick(tool)
    }
    ConcatBottomSheet(
        title = "更多工具（${tools.size}）",
        onDismiss = onDismiss,
    ) {
        if (recentTools.size >= 2) {
            Text(
                "常用",
                style = ConcatType.sectionTitle,
                color = ConcatColors.fgMuted,
                modifier = Modifier.padding(top = 2.dp).semantics { heading() },
            )
            Row(Modifier.fillMaxWidth().height(60.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (tool in recentTools) {
                    ToolButton(
                        tool.icon,
                        tool.label,
                        { pick(tool) },
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(Radii.md)).background(ConcatColors.controlWell),
                        active = tool.active,
                        enabled = tool.enabled,
                        width = null,
                        speak = tool.label,
                    )
                }
                for (i in recentTools.size until 4) Spacer(Modifier.weight(1f))
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(ConcatColors.line))
        }
        val groups = tools.groupBy { it.group ?: "其他" }
        for ((group, items) in groups) {
            Text(
                group,
                style = ConcatType.sectionTitle,
                color = ConcatColors.fgMuted,
                modifier = Modifier.padding(top = 4.dp).semantics { heading() },
            )
            for (row in items.chunked(4)) {
                Row(Modifier.fillMaxWidth().height(58.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    for (tool in row) {
                        ToolButton(
                            tool.icon,
                            tool.label,
                            { pick(tool) },
                            modifier = Modifier.weight(1f),
                            active = tool.active,
                            enabled = tool.enabled,
                            width = null,
                            speak = tool.label,
                        )
                    }
                    for (i in row.size until 4) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** One line of a project menu: what it does, and one plain sentence more. */
private class SheetEntry(val label: String, val hint: String = "", val enabled: Boolean = true, val onClick: () -> Unit)

/** The project's own menus: a single column of named rows, with optional short hint. */
@Composable
private fun ListSheet(title: String, scope: String?, entries: List<SheetEntry>, onDismiss: () -> Unit) {
    ConcatBottomSheet(
        title = title,
        scope = scope,
        onDismiss = onDismiss,
    ) {
        for (entry in entries) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (entry.hint.isNotBlank()) 56.dp else 48.dp)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(ConcatColors.controlWell)
                    .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.md))
                    .clickable(enabled = entry.enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = entry.onClick)
                    .semantics {
                        contentDescription = if (entry.hint.isNotBlank()) "${entry.label}，${entry.hint}" else entry.label
                    }
                    .alpha(if (entry.enabled) 1f else 0.4f)
                    .padding(horizontal = Spacing.md, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.label, style = ConcatType.body.copy(fontWeight = FontWeight.Medium), color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {})
                    if (entry.hint.isNotBlank()) {
                        Text(entry.hint, style = ConcatType.caption, color = ConcatColors.fgMuted, maxLines = 2, modifier = Modifier.clearAndSetSemantics {})
                    }
                }
                Spacer(Modifier.width(Spacing.sm))
                ConcatIcon(ConcatIcons.ChevronRight, tint = ConcatColors.fgMuted, size = 18.dp)
            }
        }
    }
}

/** Tools beside 返回 that show before 更多 takes the last cell. */
private const val TOOLBAR_CELLS = 6

@Composable
private fun Toolbar(
    tools: List<Tool>,
    key: String,
    context: String,
    hasSelection: Boolean,
    onMore: (List<Tool>) -> Unit,
    modifier: Modifier = Modifier,
    focusKey: String? = null,
    focusRequester: FocusRequester? = null,
    onRecordFocus: (String) -> Unit = {},
) {
    Column(modifier.fillMaxWidth().background(ConcatColors.chrome)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (hasSelection) {
                Box(Modifier.width(3.dp).height(11.dp).clip(CircleShape).background(ConcatColors.accent))
            }
            Text(
                context,
                style = ConcatType.caption,
                color = if (hasSelection) ConcatColors.fg else ConcatColors.fgDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.fillMaxWidth().height(Dimens.toolbar).background(ConcatColors.chrome)) {
            val back = tools.firstOrNull()?.takeIf { it.label.isEmpty() }
            val rest = if (back != null) tools.drop(1) else tools
            val cells = if (back == null) TOOLBAR_CELLS else if (rest.size <= 5) 5 else 4
            val shown = rest.take(cells)
            val overflow = rest.drop(cells)
            Crossfade(targetState = key, animationSpec = Motion.tweenShort(), label = "toolbar") { _ ->
                Row(
                    Modifier.fillMaxSize().padding(horizontal = Spacing.xs, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (back != null) {
                        Box(
                            Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(Radii.md))
                                .clickable(onClick = back.onClick)
                                .semantics { contentDescription = "取消选中" },
                            contentAlignment = Alignment.Center,
                        ) { ConcatIcon(back.icon, tint = ConcatColors.fgHot, size = 22.dp) }
                        Box(Modifier.width(1.dp).height(28.dp).background(ConcatColors.lineStrong))
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    Row(Modifier.weight(1f).fillMaxHeight()) {
                        for (tool in shown) {
                            val tKey = "tool:${tool.label}"
                            val isReturnTarget = focusRequester != null && focusKey == tKey
                            val mod = if (isReturnTarget) {
                                Modifier.weight(1f).focusRequester(focusRequester).focusable()
                            } else {
                                Modifier.weight(1f)
                            }
                            ToolButton(
                                tool.icon,
                                tool.label,
                                onClick = {
                                    onRecordFocus(tKey)
                                    tool.onClick()
                                },
                                modifier = mod,
                                active = tool.active,
                                enabled = tool.enabled,
                                width = null,
                            )
                        }
                        if (overflow.isNotEmpty()) {
                            val mKey = "more"
                            val isMoreTarget = focusRequester != null && focusKey == mKey
                            val moreMod = if (isMoreTarget) {
                                Modifier.weight(1f).focusRequester(focusRequester).focusable()
                            } else {
                                Modifier.weight(1f)
                            }
                            ToolButton(
                                ConcatIcons.More,
                                "更多 ${overflow.size}",
                                onClick = {
                                    onRecordFocus(mKey)
                                    onMore(overflow)
                                },
                                modifier = moreMod,
                                width = null,
                                speak = "更多工具，还有 ${overflow.size} 个",
                            )
                        }
                    }
                }
            }
        }
    }
}

private class ToolActions(
    val openPanel: (Panel) -> Unit,
    /** Opens TalkCut: true from a selected clip (defaults scope to clip), false from project bar. */
    val openTalkCut: (Boolean) -> Unit,
    /** Opens the speech page with locked target id, title, and replaceSound flag. */
    val openSpeech: (String?, String, Boolean) -> Unit,
    val deselect: () -> Unit,
    val openAddSheet: () -> Unit,
    val openCanvasSheet: () -> Unit,
    /** A file picked to stand in for the selected clip's: a sound file when true. */
    val replace: (Boolean) -> Unit,
    /** The clip a reverse is being written for, and how far it is. */
    val reversing: Pair<String, Float>?,
    val selectMain: () -> Unit,
    val split: () -> Unit,
    val catalogue: (Shelf, Boolean) -> Unit,
    val model: EditorViewModel,
)

private const val GROUP_CUT = "剪辑与素材"
private const val GROUP_PICTURE = "画面与构图"
private const val GROUP_LOOK = "效果与动态"
private const val GROUP_MAIN = "主轨衔接"

/** The toolbar: six project tools when nothing is picked, four core plus 更多 when something is. */
private fun toolsFor(
    selected: Clip?,
    view: ProjectView?,
    mainTrackId: String?,
    captionIndex: Int,
    panel: Panel?,
    actions: ToolActions,
): List<Tool> {
    val a = actions
    val m = a.model
    fun open(which: Panel) = { a.openPanel(which) }
    val back = Tool(ConcatIcons.ChevronLeft, "", onClick = a.deselect)

    if (selected == null) {
        return listOf(
            Tool(ConcatIcons.Import, "添加素材", onClick = a.openAddSheet),
            Tool(ConcatIcons.Razor, "剪口播", active = panel == Panel.TalkCut, onClick = { a.openTalkCut(false) }, hint = "按停顿、水词和重复词剪口播，不生成字幕。"),
            Tool(ConcatIcons.Captions, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions), hint = "识别声音、改字，以及全部字幕的样式。"),
            Tool(ConcatIcons.Mic, "文字朗读", active = panel == Panel.Speech, onClick = { a.openSpeech(null, "文字朗读", false) }),
            Tool(ConcatIcons.Waveform, "降噪", active = panel == Panel.Denoise, onClick = open(Panel.Denoise)),
            Tool(ConcatIcons.Slot, "画布与项目", onClick = a.openCanvasSheet),
        )
    }

    if (selected.kind == ClipKind.Transition) {
        return listOf(
            back,
            Tool(ConcatIcons.Transition, "更换转场", active = panel == Panel.Transitions, onClick = open(Panel.Transitions)),
            Tool(ConcatIcons.Sliders, "转场参数", onClick = { a.catalogue(Shelf.Transitions, true) }),
            Tool(ConcatIcons.Clock, "转场时长", active = panel == Panel.TransitionDuration, onClick = open(Panel.TransitionDuration)),
            Tool(ConcatIcons.Copy, "复制转场", onClick = m::duplicate),
            Tool(ConcatIcons.Trash, "删除转场", onClick = m::delete),
        )
    }

    if (captionIndex >= 0) {
        return listOf(
            back,
            Tool(ConcatIcons.TextMark, "改这句文字", active = panel == Panel.CaptionText, onClick = open(Panel.CaptionText)),
            Tool(ConcatIcons.Clock, "调这句时间", active = panel == Panel.ClipTiming, onClick = open(Panel.ClipTiming)),
            Tool(ConcatIcons.Trash, "删除这句", onClick = { m.deleteCaption(selected.id) }),
            Tool(ConcatIcons.Mic, "朗读这句", active = panel == Panel.Speech, onClick = { a.openSpeech(selected.id, "朗读这句", false) }),
            Tool(ConcatIcons.Captions, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions), hint = "识别声音、改字，以及全部字幕的样式。"),
        )
    }

    val picture = selected.kind == ClipKind.Video || selected.kind == ClipKind.Image
    val sound = selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio
    val placeable = selected.placeable
    val core = buildList {
        add(back)
        // Fixed slots across types: 1 the type's first edit (split, or the
        // words for text), 2 timing, 3 the type's own tool, 4 delete.
        if (selected.kind == ClipKind.Text) {
            add(Tool(ConcatIcons.TextMark, "改字与样式", active = panel == Panel.TextEdit, onClick = open(Panel.TextEdit)))
        } else {
            add(Tool(ConcatIcons.Split, "分割片段", onClick = a.split))
        }
        add(Tool(ConcatIcons.TrimFollow, "位置与时长", active = panel == Panel.ClipTiming, onClick = open(Panel.ClipTiming)))
        when {
            sound -> add(Tool(ConcatIcons.Volume, "片段声音", active = panel == Panel.ClipAudio, onClick = open(Panel.ClipAudio)))
            picture -> add(Tool(MobileIcons.Crop, "画面裁剪", active = panel == Panel.Crop, onClick = open(Panel.Crop)))
            selected.kind == ClipKind.Text ->
                add(Tool(ConcatIcons.Mic, "朗读这段", active = panel == Panel.Speech, onClick = { a.openSpeech(selected.id, "朗读这段", false) }))
            placeable -> add(Tool(ConcatIcons.Move, "画面变换", active = panel == Panel.Transform, onClick = open(Panel.Transform)))
        }
        add(Tool(ConcatIcons.Trash, "删除片段", onClick = m::delete))
    }

    val more = buildList {
        if (selected.kind == ClipKind.Text) {
            add(Tool(ConcatIcons.Split, "分割片段", onClick = a.split, group = GROUP_CUT, hint = "在播放位置把这段文字切成两段。"))
        }
        add(Tool(ConcatIcons.DeleteLeft, "删左侧", onClick = { m.trimToPlayhead("left") }, group = GROUP_CUT, hint = "直接剪掉播放位置左边的半截，省去分割再删。"))
        add(Tool(ConcatIcons.DeleteRight, "删右侧", onClick = { m.trimToPlayhead("right") }, group = GROUP_CUT, hint = "直接剪掉播放位置右边的半截，省去分割再删。"))
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) {
            add(Tool(ConcatIcons.SpeedCurve, "变速与曲线", active = panel == Panel.Speed, onClick = open(Panel.Speed), group = GROUP_CUT, hint = "改倍速，或选一条快慢曲线。"))
        }
        if (selected.kind == ClipKind.Video && selected.trackId == mainTrackId) {
            add(Tool(ConcatIcons.Razor, "剪口播", active = panel == Panel.TalkCut, onClick = { a.openTalkCut(true) }, group = GROUP_CUT, hint = "按停顿、水词和重复词剪这段口播，不生成字幕。"))
        }
        if (selected.kind == ClipKind.Video) {
            add(Tool(ConcatIcons.Pause, "定格画面", active = panel == Panel.Freeze, onClick = open(Panel.Freeze), group = GROUP_CUT, hint = "把预览里现在这一帧做成静止画面。"))
            if (!selected.muted) {
                add(Tool(ConcatIcons.Music, "提取音频", onClick = m::detachAudio, group = GROUP_CUT, hint = "把这段视频的声音拆到音频轨，画面留在原处。"))
            }
        }
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) {
            val running = a.reversing
            if (running?.first == selected.id) {
                add(Tool(ConcatIcons.Reverse, "正在倒放 ${(running.second * 100).toInt()}%", active = true, onClick = m::cancelReverse, group = GROUP_CUT, hint = "点一下取消倒放。"))
            } else {
                add(Tool(ConcatIcons.Reverse, "倒放片段", enabled = running == null, onClick = m::reverse, group = GROUP_CUT, hint = "把这段倒着播。"))
            }
        }
        if (picture || selected.kind == ClipKind.Audio) {
            add(Tool(MobileIcons.Replace, "替换素材", onClick = { a.replace(selected.kind == ClipKind.Audio) }, group = GROUP_CUT, hint = "换掉这段用的文件，时长与位置不动。"))
        }
        add(Tool(ConcatIcons.Copy, "复制片段", onClick = m::duplicate, group = GROUP_CUT, hint = "在时间轴上再放一份。"))
        if (placeable && selected.kind != ClipKind.Shape) {
            add(Tool(ConcatIcons.Move, "画面变换", active = panel == Panel.Transform, onClick = open(Panel.Transform), group = GROUP_PICTURE, hint = "缩放、位置、旋转、不透明度与翻转。"))
        }
        if (picture) {
            if (selected.kind == ClipKind.Video) {
                add(Tool(MobileIcons.Crop, "画面裁剪", active = panel == Panel.Crop, onClick = open(Panel.Crop), group = GROUP_PICTURE, hint = "裁去画面上下左右边缘。"))
            }
            add(Tool(ConcatIcons.MaskCircle, "画面蒙版", active = panel == Panel.Mask, onClick = open(Panel.Mask), group = GROUP_PICTURE, hint = "只让画面的一部分露出来。"))
            add(Tool(ConcatIcons.Cutout, "抠像", active = panel == Panel.Cutout, onClick = open(Panel.Cutout), group = GROUP_PICTURE, hint = "智能抠像、绿幕与去黑底。"))
            if (m.highRam) {
                add(Tool(ConcatIcons.Sparkle, "画质增强", active = panel == Panel.Enhance, onClick = open(Panel.Enhance), group = GROUP_PICTURE, hint = "提升画面清晰度。"))
            }
            add(Tool(ConcatIcons.Sparkle, "美颜", active = panel == Panel.Beauty, onClick = open(Panel.Beauty), group = GROUP_PICTURE, hint = "磨皮、美白与红润气色。"))
            add(Tool(ConcatIcons.Sliders, "调色", active = panel == Panel.ColorAdjust, onClick = open(Panel.ColorAdjust), group = GROUP_PICTURE, hint = "调节曝光、对比度、饱和度与色温。"))
            add(Tool(ConcatIcons.Curves, "混合模式", active = panel == Panel.Blend, onClick = open(Panel.Blend), group = GROUP_PICTURE, hint = "让这段画面和下面的画面叠在一起。"))
            if (selected.kind == ClipKind.Video) {
                add(Tool(ConcatIcons.Fit, "防抖", active = panel == Panel.Stabilize, onClick = open(Panel.Stabilize), group = GROUP_PICTURE, hint = "导出时把画面抖动压平。"))
            }
            if (selected.trackId == mainTrackId) {
                add(Tool(MobileIcons.Pip, "移到画中画", onClick = { m.toOverlay(selected.id) }, group = GROUP_PICTURE, hint = "抽到主轨下方的画中画轨，主轨后面的片段前移补位；可在预览里拖动调位置。"))
            } else {
                add(Tool(MobileIcons.Pip, "放回主轨", onClick = { m.toMainTrack(selected.id) }, group = GROUP_PICTURE, hint = "插回主轨离它最近的接缝，后面的片段顺延让位。"))
            }
        }
        if (picture || selected.kind == ClipKind.Audio) {
            add(Tool(ConcatIcons.Tag, "标记", active = panel == Panel.Markers, onClick = open(Panel.Markers), group = GROUP_CUT, hint = "在片段上记一个位置。"))
        }
        if (placeable) {
            add(Tool(ConcatIcons.Wand, "出入与循环动画", active = panel == Panel.Animation, onClick = open(Panel.Animation), group = GROUP_LOOK, hint = "进入、退出和一直循环的动效。"))
            add(Tool(ConcatIcons.Keyframe, "属性关键帧", active = panel == Panel.Keyframes, onClick = open(Panel.Keyframes), group = GROUP_LOOK, hint = "给缩放、位置、旋转、不透明度打点。"))
        }
        add(Tool(ConcatIcons.Sparkle, "效果与滤镜", active = panel == Panel.Effects, onClick = open(Panel.Effects), group = GROUP_LOOK, hint = "滤镜、画面特效与音频特效，面板里切换。"))
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) {
            add(Tool(ConcatIcons.Waveform, "降噪", active = panel == Panel.Denoise, onClick = open(Panel.Denoise), group = GROUP_LOOK, hint = "处理这段的声音，可选当前、本轨或全片。"))
        }
        if (picture && selected.trackId == mainTrackId) {
            val adjacent = view?.clips?.any { other ->
                other.trackId == mainTrackId && other.id != selected.id &&
                    (other.kind == ClipKind.Video || other.kind == ClipKind.Image) &&
                    kotlin.math.abs(other.end - selected.start) < 0.05
            } == true
            if (adjacent) {
                add(Tool(ConcatIcons.Transition, "段前加转场", active = panel == Panel.Transitions, onClick = open(Panel.Transitions), group = GROUP_MAIN, hint = "在这一段开头和前一段之间加转场。"))
            }
        }
    }
    return core + more
}

/** A title's words edited where they sit: the keyboard up, the words over a dimmed frame. */
@Composable
private fun InlineTextEditor(clip: Clip, frameWidth: Dp, frameHeight: Dp, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var content by remember(clip.id) { mutableStateOf(clip.text?.optString("content") ?: clip.name) }
    var emptyError by remember(clip.id) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(clip.id) { focus.requestFocus() }
    val colour = colourOf(clip.text?.optString("color", "#ffffff") ?: "#ffffff")
    val size = ((clip.text?.optDouble("fontSize", 0.07) ?: 0.07) * frameHeight.value * clip.scale).coerceIn(14.0, 40.0)
    fun commit() {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            emptyError = true
            return
        }
        onDone(trimmed)
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Box(
            Modifier.align(Alignment.TopStart).padding(Spacing.xs).size(44.dp).clip(CircleShape)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onCancel)
                .semantics { contentDescription = "取消编辑" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                ConcatIcon(ConcatIcons.Close, tint = Color.White, size = 18.dp)
            }
        }
        BasicTextField(
            value = content,
            onValueChange = { content = it; emptyError = false },
            textStyle = ConcatType.title.copy(color = colour, fontSize = size.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(ConcatColors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            // Where the title sits on the frame, upright, so the words are edited in place.
            modifier = Modifier.align(Alignment.Center)
                .offset(x = frameWidth * clip.offsetX.toFloat(), y = frameHeight * clip.offsetY.toFloat())
                .fillMaxWidth().padding(horizontal = Spacing.lg).focusRequester(focus),
        )
        if (emptyError) {
            Text(
                "请输入文字内容后再完成。",
                style = ConcatType.caption,
                color = ConcatColors.danger,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = Spacing.md)
                    .clip(RoundedCornerShape(Radii.sm))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = Spacing.sm, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(Spacing.xs).size(44.dp).clip(CircleShape)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { commit() }
                .semantics { contentDescription = "完成编辑" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(ConcatColors.accent), contentAlignment = Alignment.Center) {
                ConcatIcon(ConcatIcons.Check, tint = ConcatColors.onAccent, size = 20.dp)
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.dialogSurface,
        title = { Text("重命名项目", style = ConcatType.title, color = ConcatColors.fgHot) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (name.isNotBlank()) onRename(name) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank()) { Text("重命名") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun SaveTemplateDialog(defaultName: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.dialogSurface,
        title = { Text("存为我的模板", style = ConcatType.title, color = ConcatColors.fgHot) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    "会把当前画布比例、片头素材、背景配乐、字幕样式和调色打包存为复用模板，在首页「我的模板」一键套用。",
                    style = ConcatType.caption,
                    color = ConcatColors.fgMuted,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("模板名称") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (name.isNotBlank()) onSave(name.trim()) }),
                    modifier = Modifier.focusRequester(focus),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) { Text("保存模板") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * Said over the preview once it draws the slower way: this phone's graphics
 * failed under it, so playback may stutter. Exports are not affected.
 */
@Composable
private fun SlowerPreviewNote(modifier: Modifier) {
    Text(
        "此手机上的预览运行较慢，不影响导出。",
        modifier = modifier
            .padding(6.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = ConcatType.caption,
        color = ConcatColors.fgMuted,
    )
}

/** The engine's picture: a SurfaceView it draws on, attached and detached with the surface's life. */
@Composable
private fun PreviewSurface(model: EditorViewModel, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {}
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        model.surfaceChanged(holder.surface, width, height)
                    }
                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        model.surfaceDestroyed()
                    }
                })
            }
        },
    )
}
