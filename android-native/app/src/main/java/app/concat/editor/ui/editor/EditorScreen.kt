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
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import app.concat.editor.api.MediaItem
import app.concat.editor.api.ProjectView
import app.concat.editor.concat
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.components.LocalPanelChrome
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.PanelChrome
import app.concat.editor.ui.components.ToolButton
import app.concat.editor.ui.timecode
import app.concat.editor.ui.icons.ConcatIcons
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
    Speed, ClipAudio, ClipTiming, Transform, Crop, Mask, Cutout, Animation, Freeze, Keyframes,
    TextNew, TextEdit, CaptionText, Effects, Transitions, TransitionDuration, Aspect, Background,
    Captions, Speech, Voiceover, Stickers, Presets, Cover, Denoise, Blend, Stabilize, Markers, TalkCut,
}

/**
 * The screen reader's reading order: the sections of the editor, top to
 * bottom, pinned so a moved or overlaying child cannot reorder them.
 */
private const val ORDER_TOP_BAR = 0f
private const val ORDER_PREVIEW = 1f
private const val ORDER_TRANSPORT = 2f
private const val ORDER_TIMELINE = 3f
private const val ORDER_TOOLBAR = 5f

/** The panels that belong to the selected clip, closed when it is let go. */
private val CLIP_PANELS = setOf(
    Panel.Speed, Panel.ClipAudio, Panel.ClipTiming, Panel.Transform, Panel.Crop, Panel.Mask,
    Panel.Cutout, Panel.Animation, Panel.Freeze, Panel.Keyframes, Panel.TextEdit, Panel.CaptionText,
    Panel.Effects, Panel.Transitions, Panel.TransitionDuration, Panel.Blend, Panel.Stabilize,
    Panel.Markers,
)

/** The panels long enough to earn the expand control; the rest stay docked. */
private val EXPANDABLE_PANELS = setOf(
    Panel.Captions, Panel.Speech, Panel.TextNew, Panel.TextEdit, Panel.Mask, Panel.Cutout, Panel.Effects,
    Panel.Markers, Panel.TalkCut,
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
fun EditorScreen(path: String, session: Int, onClosed: () -> Unit, startTool: String? = null) {
    val application = LocalContext.current.applicationContext as Application
    val model: EditorViewModel = viewModel(
        key = "$path#$session",
        factory = viewModelFactory { initializer { EditorViewModel(application, path) } },
    )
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
    // What the editor says (undo, play, pause, import…) reaches the screen
    // reader in the app itself: invisible on screen, and outside the system
    // toast that the 屏幕浮窗提示 switch turns off.
    val localView = LocalView.current
    LaunchedEffect(model, localView) {
        model.announcements.collect { message -> localView.announceForAccessibility(message) }
    }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var panel by remember {
        mutableStateOf(
            when (startTool) {
                "captions" -> Panel.Captions
                "speech" -> Panel.Speech
                "talkcut" -> Panel.TalkCut
                else -> null
            },
        )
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
    // The sheet starts reading as soon as it opens: the caption line asked.
    var speechAuto by remember { mutableStateOf(false) }
    var catalogueShelf by remember { mutableStateOf<Shelf?>(null) }
    var catalogueAdjust by remember { mutableStateOf(false) }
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
    var fullscreen by remember { mutableStateOf(false) }
    var inlineEdit by remember { mutableStateOf<String?>(null) }
    var brushClip by remember { mutableStateOf<Clip?>(null) }

    // Pause when the app is covered; save when it is no longer seen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> model.pause()
                Lifecycle.Event.ON_STOP -> model.save()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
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
            panel != null -> panel = null
            ui.selected != null -> model.select(null)
            else -> model.close(onClosed)
        }
    }

    val pickVisual = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        model.import(uris, audio = false)
    }
    val pickOverlay = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        model.importOverlay(uris)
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
    fun addMedia() = pickVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))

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

    // A clip's panels go when the clip does.
    LaunchedEffect(selected?.id) {
        if (selected == null && panel in CLIP_PANELS) panel = null
        if (selected != null && panel == Panel.TextNew) panel = null
    }

    // One body for both hosts: dock panels sit over the timeline, pages cover
    // the editor. A panel is only ever shown through this one switch.
    val closePanel: () -> Unit = { panel = null; speechAuto = false }
    val panelContent: @Composable (Panel?) -> Unit = { which ->
        when (which) {
            Panel.Speed -> selected?.let { clip -> SpeedPanel(clip, { s, k -> model.setSpeed(s, k) }, model::setSpeedCurve, closePanel) }
            Panel.Blend -> selected?.let { clip -> BlendPanel(clip, model::setBlend, closePanel) }
            Panel.Stabilize -> selected?.let { clip -> StabilizePanel(clip, model::setStabilize, closePanel) }
            Panel.Markers -> selected?.let { clip ->
                MarkersPanel(
                    clip,
                    { model.playhead.value },
                    model::scrubTo,
                    model::addMarker,
                    model::removeMarker,
                    model::clearMarkers,
                    closePanel,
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
                    onChangeVoice = { speech?.first?.let { key -> speechText = key; speechAuto = false; panel = Panel.Speech } },
                    audioTracks = tracks,
                    onAudioStream = { index ->
                        val track = tracks.firstOrNull { it.index == index }
                        model.setAudioStream(index, track?.let { audioTrackLabel(it, tracks.indexOf(it)) } ?: "音轨 $index")
                    },
                )
            }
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
                val at = if (clip.duration > 0) ((ui.position - clip.start) / clip.duration).coerceIn(0.0, 1.0) else 0.0
                KeyframePanel(
                    clip,
                    at,
                    0.5 / ((view?.fps ?: 30.0) * clip.duration.coerceAtLeast(1e-6)),
                    { property, ease -> model.toggleOneKey(property, ease) },
                    model::clearKeysOf,
                    closePanel,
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
                )
            }
            Panel.CaptionText -> selected?.let { clip ->
                CaptionTextPanel(
                    clip,
                    { text -> model.setCaptionText(clip.id, text) },
                    closePanel,
                )
            }
            Panel.Effects -> EffectsPanel(catalogue, model, onMore = { shelf ->
                catalogueAdjust = false
                catalogueShelf = shelf
                panel = null
            }, onClose = closePanel)
            Panel.Transitions -> PackagePanel(Shelf.Transitions, catalogue, model, onMore = {
                catalogueAdjust = false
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
            Panel.Stickers -> StickersPanel(ui.stickers, { card -> model.addSticker(card, stickerName(card)) }, closePanel)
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
                    speechAuto = auto
                    panel = Panel.Speech
                },
            )
            Panel.TalkCut -> TalkCutSheet(talkcut, model, onDismiss = closePanel, onExpand = { panelExpanded = true })
            Panel.Speech -> SpeechSheet(
                speech,
                model,
                onDismiss = closePanel,
                textClipId = speechText,
                replaceSound = selected?.kind == ClipKind.Audio,
                autoStart = speechAuto,
                title = when {
                    captionIndex >= 0 -> "朗读这句"
                    speechText != null && selected?.kind == ClipKind.Text -> "朗读这段"
                    speechText != null && selected?.kind == ClipKind.Audio -> "更换配音"
                    else -> "文字朗读"
                },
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
        Column(
            Modifier.fillMaxSize().then(
                // While a picker or a full page covers the editor, nothing
                // under it is read out or tapped: the covering thing is the screen.
                if (pickingMedia) Modifier.clearAndSetSemantics {} else Modifier,
            ),
        ) {
            TopBar(
                name = view?.name ?: "",
                resolution = view?.let { resolutionLabel(it) } ?: "",
                canExport = view != null && view.clips.isNotEmpty(),
                onClose = { model.close(onClosed) },
                onRename = { renaming = true },
                onExport = { exporting = true },
                listMode = listMode,
                onToggleList = { listMode = !listMode },
                canUndo = view?.canUndo == true,
                canRedo = view?.canRedo == true,
                onUndo = model::undo,
                onRedo = model::redo,
                modifier = Modifier.semantics { traversalIndex = ORDER_TOP_BAR },
            )
            if (ui.busy) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = "处理中" },
                )
            }
            // A reverse outlives the sheet that started it: it stays on screen
            // with its own cancel until the engine hands back the clip.
            ui.reversing?.let { (_, fraction) ->
                val pct = (fraction.coerceIn(0f, 1f) * 10).toInt() * 10
                Row(
                    Modifier.fillMaxWidth().background(ConcatColors.raised)
                        .padding(horizontal = Spacing.md, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.weight(1f).height(4.dp).clearAndSetSemantics {},
                        color = ConcatColors.accent,
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        "正在倒放 $pct%",
                        style = ConcatType.caption,
                        color = ConcatColors.fg,
                        // The progress speaks; the cancel beside it stays a
                        // button of its own, not part of the announcement.
                        modifier = Modifier.clearAndSetSemantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = "正在倒放，$pct%"
                        },
                    )
                    TextButton(onClick = model::cancelReverse) { Text("取消倒放") }
                }
            }

            // The preview, letterboxed on the page.
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(previewHeight).padding(vertical = 6.dp)
                    .semantics { traversalIndex = ORDER_PREVIEW },
                contentAlignment = Alignment.Center,
            ) {
                if (view != null) {
                    val aspect = if (view.height > 0) view.width.toFloat() / view.height else 9f / 16f
                    val roomW = maxWidth - 24.dp
                    val roomH = maxHeight
                    val (w, h) = if (roomW / roomH > aspect) Pair(roomH * aspect, roomH) else Pair(roomW, roomW / aspect)
                    Box(Modifier.size(w, h).background(Color.Black)) {
                        PreviewSurface(model, Modifier.fillMaxSize())
                        if (ui.previewSlower) SlowerPreviewNote(Modifier.align(Alignment.BottomCenter))
                        PreviewOverlay(
                            view = view,
                            position = ui.position,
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
                                InlineTextEditor(clip, w, h, onDone = { content ->
                                    model.saveText(clip.id, JSONObject(clip.text?.toString() ?: "{}").put("content", content))
                                    inlineEdit = null
                                })
                            }
                        }
                    }
                }
            }

            Transport(
                position = ui.position,
                duration = view?.duration ?: 0.0,
                playing = ui.playing,
                fullscreen = fullscreen,
                onPlay = model::togglePlay,
                onSeek = model::scrubTo,
                onJump = { jumping = true },
                onFullscreen = { fullscreen = !fullscreen },
                modifier = Modifier.semantics { traversalIndex = ORDER_TRANSPORT },
            )

            if (!fullscreen) {
                // Clipped, so a panel sliding up never draws over the toolbar.
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds().semantics { traversalIndex = ORDER_TIMELINE }) {
                    val room = maxHeight
                    if (view != null) {
                        if (listMode) {
                            AccessibleTimeline(
                                view = view,
                                projectPath = path,
                                position = ui.position,
                                selected = ui.selected,
                                onScrub = model::scrubTo,
                                onSelect = model::select,
                                onAddMedia = { addSheet = true },
                                onAddToMain = addToMain,
                                onTrackVisible = model::setTrackVisible,
                                onTrackMuted = model::setTrackMuted,
                                onSelectAtPlayhead = { model.selectAtPlayhead(null) },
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
                                onScrub = { seconds, live -> model.scrubTo(seconds, live) },
                                onSelect = model::select,
                                onMove = model::move,
                                onTrim = model::trim,
                                onAddMedia = ::addMedia,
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
                                LocalPanelScope provides panelScope,
                                LocalPanelChrome provides PanelChrome(long, panelExpanded) { panelExpanded = !panelExpanded },
                            ) {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .then(
                                            if (panelExpanded) Modifier.height(room.coerceAtMost(620.dp))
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
                                panel = if (panel == it) null else it
                            },
                            openSpeech = { id ->
                                speechText = id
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
                                catalogueShelf = shelf
                            },
                            model = model,
                        ),
                    )
                    Toolbar(
                        tools,
                        key = "${selected?.kind}-${selected != null}-${captionIndex >= 0}",
                        context = barContext,
                        onMore = { moreTools = it },
                        modifier = Modifier.semantics { traversalIndex = ORDER_TOOLBAR },
                    )
                }
            }
        }

        if (moreTools.isNotEmpty()) {
            MoreToolsSheet(
                moreTools,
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
                    if (overlay) model.importOverlay(uris)
                    else model.import(uris, audio = false, original = original, insertAt = at)
                },
                modifier = Modifier.matchParentSize(),
            )
        }

    }

    catalogueShelf?.let { shelf ->
        CatalogueSheet(shelf, catalogue, model, catalogueAdjust, onDismiss = { catalogueShelf = null })
    }
    if (exporting) ExportSheet(model, onDismiss = { exporting = false })
    brushClip?.let { clip ->
        val media = view?.mediaOf(clip)?.path
        if (!media.isNullOrEmpty()) {
            CutoutBrushDialog(model, cutout, clip, media, onDismiss = { brushClip = null })
        }
    }
    if (jumping) JumpDialog(ui.position, view?.duration ?: 0.0, onDismiss = { jumping = false }, onJump = { model.scrubTo(it); jumping = false })
    ui.importing?.let { imp ->
        Dialog(onDismissRequest = { }) {
            Surface(shape = RoundedCornerShape(Radii.lg), color = ConcatColors.launchRaised) {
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
                        modifier = Modifier.fillMaxWidth(),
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
            scope = "作用于：当前项目「${view?.name.orEmpty()}」，落点写在下一条里",
            entries = listOf(
                SheetEntry("视频或图片到主轨", "接在主轨最后，或选中片段之后") {
                    addSheet = false
                    addToMain()
                },
                SheetEntry("画中画素材", "放到当前位置的画中画轨，叠在主轨画面上") {
                    addSheet = false
                    insertAt = ui.position
                    pickingOverlay = true
                    pickingMedia = true
                },
                SheetEntry("导入音频", "从手机里选一段音乐或音效") {
                    addSheet = false
                    pickAudio.launch(arrayOf("audio/*"))
                },
                SheetEntry("录音配音", "用麦克风现场录一段人声") {
                    addSheet = false
                    panel = Panel.Voiceover
                },
                SheetEntry("图形贴纸", "方形、圆形、箭头等，放在当前位置") {
                    addSheet = false
                    panel = Panel.Stickers
                },
                SheetEntry("新建文字", "在当前位置放一条文字片段") {
                    addSheet = false
                    panel = Panel.TextNew
                },
                SheetEntry("内置素材", "纯黑、绿幕、彩条测试卡、电视雪花和几段音效") {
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
            scope = "作用于：当前项目「${view?.name.orEmpty()}」与全片画布",
            entries = listOf(
                SheetEntry("画布比例", "改整片画框的宽高比") {
                    canvasSheet = false
                    panel = Panel.Aspect
                },
                SheetEntry("画布背景", "画面没铺满时垫在下面的一层") {
                    canvasSheet = false
                    panel = Panel.Background
                },
                SheetEntry("项目封面", "项目列表里显示的那张图") {
                    canvasSheet = false
                    panel = Panel.Cover
                },
                SheetEntry(
                    "清理未使用素材",
                    "从素材库里移除时间轴没在用的条目，文件在设置页统一回收",
                ) {
                    canvasSheet = false
                    scope.launch {
                        val list = model.unusedMedia()
                        if (list.isEmpty()) model.say("没有未使用的素材。")
                        purgeItems = list
                        purgeOpen = list.isNotEmpty()
                    }
                },
                SheetEntry("重命名项目", "改项目名字，不碰内容") {
                    canvasSheet = false
                    renaming = true
                },
            ),
            onDismiss = { canvasSheet = false },
        )
    }
    if (purgeOpen) {
        AlertDialog(
            onDismissRequest = { purgeOpen = false },
            containerColor = ConcatColors.launchRaised,
            title = { Text("清理未使用素材", style = ConcatType.title) },
            text = { Text("从素材库移除 ${purgeItems.size} 个时间轴已经不再引用的条目？文件会留在手机里，可以稍后在设置 → 存储管理里回收空间。") },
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
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().height(Dimens.topBar).padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(ConcatIcons.Close, "保存并关闭", onClose)
        IconAction(ConcatIcons.Undo, "撤销", onUndo, enabled = canUndo, size = 20.dp, box = 36.dp)
        IconAction(ConcatIcons.Redo, "还原", onRedo, enabled = canRedo, size = 20.dp, box = 36.dp)
        Box(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "重命名", onClick = onRename).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
            Text(name, style = ConcatType.heading, color = ConcatColors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = Spacing.sm).clearAndSetSemantics {})
        }
        IconAction(
            icon = if (listMode) ConcatIcons.Film else ConcatIcons.Rows,
            label = if (listMode) "切到画面时间轴" else "切到列表时间轴",
            onClick = onToggleList,
            size = 20.dp,
            box = 36.dp,
            tint = if (listMode) ConcatColors.accent else ConcatColors.fg,
        )
        Spacer(Modifier.width(Spacing.sm))
        AccentButton(
            "导出视频",
            onExport,
            enabled = canExport,
            height = 32.dp,
            modifier = Modifier.padding(end = Spacing.xs).semantics {
                contentDescription = if (resolution.isNotEmpty()) "导出视频，当前 $resolution" else "导出视频"
            },
        )
    }
}

@Composable
private fun Transport(
    position: Double,
    duration: Double,
    playing: Boolean,
    fullscreen: Boolean,
    onPlay: () -> Unit,
    onSeek: (Double) -> Unit,
    onJump: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().height(Dimens.transport).padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(Radii.sm))
                .clickable(enabled = duration > 0, onClick = onJump)
                .semantics { contentDescription = "当前 ${spokenSeconds(position)}，全长 ${spokenSeconds(duration)}，跳转时间" }
                .padding(horizontal = Spacing.xs, vertical = 6.dp),
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = ConcatColors.fg)) { append(shortTimecode(position)) }
                    withStyle(SpanStyle(color = ConcatColors.fgDim)) { append(" / " + shortTimecode(duration)) }
                },
                style = ConcatType.timecode,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        SeekButton("开头", speak = "跳到开头", duration > 0 && position > 0.01) { onSeek(0.0) }
        SeekButton("−1 秒", speak = "后退 1 秒", duration > 0 && position > 0.01) { onSeek((position - 1.0).coerceAtLeast(0.0)) }
        IconAction(if (playing) ConcatIcons.Pause else ConcatIcons.Play, if (playing) "暂停" else "播放", onPlay, enabled = duration > 0, size = 24.dp, box = 44.dp)
        SeekButton("+1 秒", speak = "前进 1 秒", duration > 0 && position < duration - 0.01) { onSeek((position + 1.0).coerceAtMost(duration)) }
        SeekButton("结尾", speak = "跳到结尾", duration > 0 && position < duration - 0.01) { onSeek(duration) }
        Spacer(Modifier.weight(1f))
        IconAction(ConcatIcons.Maximize, if (fullscreen) "退出全屏" else "全屏", onFullscreen, size = 18.dp, box = 36.dp,
            tint = if (fullscreen) ConcatColors.accent else ConcatColors.fg)
    }
}

/** One of the transport's seek buttons: a short label, 44dp tall. */
@Composable
private fun SeekButton(label: String, speak: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(Radii.sm))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = speak }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = ConcatType.caption,
            color = if (enabled) ConcatColors.fg else ConcatColors.fgDim,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** Where to jump: "1:23", "01:23.5" or "83". */
@Composable
private fun JumpDialog(current: Double, duration: Double, onDismiss: () -> Unit, onJump: (Double) -> Unit) {
    var text by remember { mutableStateOf(shortTimecode(current)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.launchRaised,
        title = { Text("跳转时间", style = ConcatType.title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("分:秒 或 秒数") },
            )
        },
        confirmButton = {
            TextButton(onClick = {
                parseJump(text)?.let { onJump(it.coerceIn(0.0, duration)) }
                onDismiss()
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreToolsSheet(tools: List<Tool>, onPick: (Tool) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConcatColors.launchPanel,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.72f).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.md).padding(bottom = Spacing.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("更多工具（${tools.size}）", style = ConcatType.heading, color = ConcatColors.fg, modifier = Modifier.weight(1f))
                IconAction(ConcatIcons.Check, "完成", onDismiss, size = 20.dp, box = 40.dp)
            }
            // Small squares, four to a row, under one heading per group: the
            // whole set stays in view without filling the screen.
            val groups = tools.groupBy { it.group ?: "其他" }
            for ((group, items) in groups) {
                Text(
                    group,
                    style = ConcatType.label,
                    color = ConcatColors.fgMuted,
                    modifier = Modifier.padding(top = 2.dp).semantics { heading() },
                )
                for (row in items.chunked(4)) {
                    Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        for (tool in row) {
                            ToolButton(
                                tool.icon,
                                tool.label,
                                { onPick(tool) },
                                modifier = Modifier.weight(1f),
                                active = tool.active,
                                enabled = tool.enabled,
                                width = null,
                                speak = tool.label + (tool.hint?.let { "，$it" } ?: ""),
                            )
                        }
                        for (i in row.size until 4) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** One line of a project menu: what it does, and one plain sentence more. */
private class SheetEntry(val label: String, val hint: String, val enabled: Boolean = true, val onClick: () -> Unit)

/** The project's own menus: a single column of named rows, each with its one-line explanation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListSheet(title: String, scope: String, entries: List<SheetEntry>, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConcatColors.launchPanel,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.72f).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.md).padding(bottom = Spacing.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = ConcatType.heading, color = ConcatColors.fg, modifier = Modifier.weight(1f))
                IconAction(ConcatIcons.Check, "完成", onDismiss, size = 20.dp, box = 40.dp)
            }
            Text(scope, style = ConcatType.caption, color = ConcatColors.fgMuted)
            for (entry in entries) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(Radii.md))
                        .clickable(enabled = entry.enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = entry.onClick)
                        .semantics { contentDescription = "${entry.label}，${entry.hint}" }
                        .alpha(if (entry.enabled) 1f else 0.4f)
                        .padding(horizontal = Spacing.sm, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.label, style = ConcatType.label, color = ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {})
                        Text(entry.hint, style = ConcatType.caption, color = ConcatColors.fgMuted, maxLines = 2, modifier = Modifier.clearAndSetSemantics {})
                    }
                    ConcatIcon(ConcatIcons.ChevronRight, tint = ConcatColors.fgMuted, size = 18.dp)
                }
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
    onMore: (List<Tool>) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().background(ConcatColors.launchPanel)) {
        // What the row acts on, so the same-looking bar never means two things.
        Text(
            context,
            style = ConcatType.caption,
            color = ConcatColors.fgMuted,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.lg, top = 4.dp),
        )
        Box(Modifier.fillMaxWidth().height(Dimens.toolbar).background(ConcatColors.launchPanel)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        // The way back sits apart; up to five tools share the row equally,
        // anything past them behind one 更多 cell. No row to scroll.
        val back = tools.firstOrNull()?.takeIf { it.label.isEmpty() }
        val rest = if (back != null) tools.drop(1) else tools
        // A clip row keeps four core tools beside 取消选中; a row of five or
        // fewer (captions, transitions) shows them all; the project row has five.
        val cells = if (back == null) TOOLBAR_CELLS else if (rest.size <= 5) 5 else 4
        val shown = rest.take(cells)
        val overflow = rest.drop(cells)
        // Keyed by what is selected, not by the tools' states, so a tool
        // lighting up does not swap the row.
        Crossfade(targetState = key, animationSpec = Motion.tweenShort(), label = "toolbar") { _ ->
            Row(
                Modifier.fillMaxSize().padding(horizontal = Spacing.xs, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (back != null) {
                    Box(
                        Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(Radii.md))
                            .clickable(onClick = back.onClick)
                            .semantics { contentDescription = "取消选中" },
                        contentAlignment = Alignment.Center,
                    ) { ConcatIcon(back.icon, size = 22.dp) }
                    Box(Modifier.width(1.dp).height(32.dp).background(ConcatColors.lineStrong))
                    Spacer(Modifier.width(Spacing.xs))
                }
                Row(Modifier.weight(1f).fillMaxHeight()) {
                    for (tool in shown) {
                        ToolButton(
                            tool.icon,
                            tool.label,
                            tool.onClick,
                            modifier = Modifier.weight(1f),
                            active = tool.active,
                            enabled = tool.enabled,
                            width = null,
                        )
                    }
                    if (overflow.isNotEmpty()) {
                        ToolButton(
                            ConcatIcons.More,
                            "更多 ${overflow.size}",
                            { onMore(overflow) },
                            modifier = Modifier.weight(1f),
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
    /** Opens the speech page for a caption or title clip (null for free text). */
    val openSpeech: (String?) -> Unit,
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

/** The toolbar: five project tools when nothing is picked, four core plus 更多 when something is. */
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
            Tool(ConcatIcons.Razor, "剪口播", active = panel == Panel.TalkCut, onClick = open(Panel.TalkCut), hint = "按停顿、水词和重复词剪口播，不生成字幕。"),
            Tool(ConcatIcons.Rows, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions), hint = "识别声音、改字，以及全部字幕的样式。"),
            Tool(ConcatIcons.Mic, "文字朗读", active = panel == Panel.Speech, onClick = { a.openSpeech(null) }),
            Tool(ConcatIcons.Waveform, "降噪", active = panel == Panel.Denoise, onClick = open(Panel.Denoise)),
            Tool(ConcatIcons.Slot, "画布与项目", onClick = a.openCanvasSheet),
        )
    }

    if (selected.kind == ClipKind.Transition) {
        return listOf(
            back,
            Tool(ConcatIcons.Transition, "更换转场", active = panel == Panel.Transitions, onClick = open(Panel.Transitions)),
            Tool(ConcatIcons.Sliders, "转场参数", onClick = { a.catalogue(Shelf.Transitions, true) }),
            Tool(ConcatIcons.Rows, "转场时长", active = panel == Panel.TransitionDuration, onClick = open(Panel.TransitionDuration)),
            Tool(ConcatIcons.Copy, "复制转场", onClick = m::duplicate),
            Tool(ConcatIcons.Trash, "删除转场", onClick = m::delete),
        )
    }

    if (captionIndex >= 0) {
        return listOf(
            back,
            Tool(ConcatIcons.TextMark, "改这句文字", active = panel == Panel.CaptionText, onClick = open(Panel.CaptionText)),
            Tool(ConcatIcons.Rows, "调这句时间", active = panel == Panel.ClipTiming, onClick = open(Panel.ClipTiming)),
            Tool(ConcatIcons.Trash, "删除这句", onClick = { m.deleteCaption(selected.id) }),
            Tool(ConcatIcons.Mic, "朗读这句", active = panel == Panel.Speech, onClick = { a.openSpeech(selected.id) }),
            Tool(ConcatIcons.Rows, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions), hint = "识别声音、改字，以及全部字幕的样式。"),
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
        add(Tool(ConcatIcons.Magnet, "位置与时长", active = panel == Panel.ClipTiming, onClick = open(Panel.ClipTiming)))
        when {
            sound -> add(Tool(ConcatIcons.Volume, "片段声音", active = panel == Panel.ClipAudio, onClick = open(Panel.ClipAudio)))
            picture -> add(Tool(ConcatIcons.Frame, "画面裁剪", active = panel == Panel.Crop, onClick = open(Panel.Crop)))
            selected.kind == ClipKind.Text ->
                add(Tool(ConcatIcons.Mic, "朗读这段", active = panel == Panel.Speech, onClick = { a.openSpeech(selected.id) }))
            placeable -> add(Tool(ConcatIcons.Wand, "画面变换", active = panel == Panel.Transform, onClick = open(Panel.Transform)))
        }
        add(Tool(ConcatIcons.Trash, "删除片段", onClick = m::delete))
    }

    val more = buildList {
        if (selected.kind == ClipKind.Text) {
            add(Tool(ConcatIcons.Split, "分割片段", onClick = a.split, group = GROUP_CUT, hint = "在播放位置把这段文字切成两段。"))
        }
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) {
            add(Tool(ConcatIcons.SpeedConstant, "变速与曲线", active = panel == Panel.Speed, onClick = open(Panel.Speed), group = GROUP_CUT, hint = "改倍速，或选一条快慢曲线。"))
        }
        if (selected.kind == ClipKind.Video && selected.trackId == mainTrackId) {
            add(Tool(ConcatIcons.Razor, "剪口播", active = panel == Panel.TalkCut, onClick = open(Panel.TalkCut), group = GROUP_CUT, hint = "按停顿、水词和重复词剪这段口播，不生成字幕。"))
        }
        if (selected.kind == ClipKind.Video) {
            add(Tool(ConcatIcons.Pause, "定格画面", active = panel == Panel.Freeze, onClick = open(Panel.Freeze), group = GROUP_CUT, hint = "把预览里现在这一帧做成静止画面。"))
            if (!selected.muted) {
                add(Tool(ConcatIcons.Volume, "提取音频", onClick = m::detachAudio, group = GROUP_CUT, hint = "把这段视频的声音拆到音频轨，画面留在原处。"))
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
            add(Tool(ConcatIcons.Import, "替换素材", onClick = { a.replace(selected.kind == ClipKind.Audio) }, group = GROUP_CUT, hint = "换掉这段用的文件，时长与位置不动。"))
        }
        add(Tool(ConcatIcons.Copy, "复制片段", onClick = m::duplicate, group = GROUP_CUT, hint = "在时间轴上再放一份。"))
        if (placeable && selected.kind != ClipKind.Shape) {
            add(Tool(ConcatIcons.Wand, "画面变换", active = panel == Panel.Transform, onClick = open(Panel.Transform), group = GROUP_PICTURE, hint = "缩放、位置、旋转、不透明度与翻转。"))
        }
        if (picture) {
            if (selected.kind == ClipKind.Video) {
                add(Tool(ConcatIcons.Frame, "画面裁剪", active = panel == Panel.Crop, onClick = open(Panel.Crop), group = GROUP_PICTURE, hint = "裁去画面上下左右边缘。"))
            }
            add(Tool(ConcatIcons.MaskCircle, "画面蒙版", active = panel == Panel.Mask, onClick = open(Panel.Mask), group = GROUP_PICTURE, hint = "只让画面的一部分露出来。"))
            add(Tool(ConcatIcons.Cutout, "智能抠像", active = panel == Panel.Cutout, onClick = open(Panel.Cutout), group = GROUP_PICTURE, hint = "去掉背景，留下人或物。"))
            add(Tool(ConcatIcons.Curves, "混合模式", active = panel == Panel.Blend, onClick = open(Panel.Blend), group = GROUP_PICTURE, hint = "让这段画面和下面的画面叠在一起。"))
            if (selected.kind == ClipKind.Video) {
                add(Tool(ConcatIcons.Fit, "防抖", active = panel == Panel.Stabilize, onClick = open(Panel.Stabilize), group = GROUP_PICTURE, hint = "导出时把画面抖动压平。"))
            }
            if (selected.trackId == mainTrackId) {
                add(Tool(ConcatIcons.Rows, "移到画中画", onClick = { m.toOverlay(selected.id) }, group = GROUP_PICTURE, hint = "抽到主轨下方的画中画轨，主轨后面的片段前移补位；可在预览里拖动调位置。"))
            } else {
                add(Tool(ConcatIcons.Rows, "放回主轨", onClick = { m.toMainTrack(selected.id) }, group = GROUP_PICTURE, hint = "插回主轨离它最近的接缝，后面的片段顺延让位。"))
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
            // Only a clip whose predecessor ends exactly where it starts has a
            // seam to put a transition on.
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
private fun InlineTextEditor(clip: Clip, frameWidth: Dp, frameHeight: Dp, onDone: (String) -> Unit) {
    var content by remember(clip.id) { mutableStateOf(clip.text?.optString("content") ?: clip.name) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(clip.id) { focus.requestFocus() }
    val colour = colourOf(clip.text?.optString("color", "#ffffff") ?: "#ffffff")
    val size = ((clip.text?.optDouble("fontSize", 0.07) ?: 0.07) * frameHeight.value * clip.scale).coerceIn(14.0, 40.0)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onDone(content) },
    ) {
        BasicTextField(
            value = content,
            onValueChange = { content = it },
            textStyle = ConcatType.title.copy(color = colour, fontSize = size.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(ConcatColors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            // Where the title sits on the frame, upright, so the words are edited in place.
            modifier = Modifier.align(Alignment.Center)
                .offset(x = frameWidth * clip.offsetX.toFloat(), y = frameHeight * clip.offsetY.toFloat())
                .fillMaxWidth().padding(horizontal = Spacing.lg).focusRequester(focus),
        )
        Box(
            Modifier.align(Alignment.TopEnd).padding(Spacing.sm).size(34.dp).clip(CircleShape).background(ConcatColors.accent)
                .clickable(onClickLabel = "完成") { onDone(content) },
            contentAlignment = Alignment.Center,
        ) { ConcatIcon(ConcatIcons.Check, tint = ConcatColors.onAccent, size = 20.dp, label = "完成") }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.launchRaised,
        title = { Text("重命名项目", style = ConcatType.title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank()) { Text("重命名") } },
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
