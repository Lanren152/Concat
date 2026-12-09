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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ProjectView
import app.concat.editor.concat
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.components.LocalPanelScope
import app.concat.editor.ui.components.ToolButton
import app.concat.editor.ui.timecode
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.shortTimecode
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Dimens
import app.concat.editor.ui.theme.Motion
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Which row of tools shows when nothing is selected. */
private enum class Menu { Root, Audio, Text }

/** A tool's options, open above the toolbar. */
private enum class Panel { Speed, Volume, Opacity, Fade, Crop, Mask, Cutout, Animation, Freeze, Keyframes, TextNew, TextEdit, Effects, Filters, Transitions, Aspect, Background, Captions, Speech, Voiceover, Stickers, Cover, Denoise }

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
private val CLIP_PANELS = setOf(Panel.Speed, Panel.Volume, Panel.Opacity, Panel.Fade, Panel.Crop, Panel.Mask, Panel.Cutout, Panel.Animation, Panel.Freeze, Panel.Keyframes, Panel.TextEdit, Panel.Effects, Panel.Filters)

/** One tool of the bottom toolbar. */
private class Tool(val icon: ImageVector, val label: String, val enabled: Boolean = true, val active: Boolean = false, val onClick: () -> Unit)

/**
 * The editor: a top bar, the preview (at most about 42% of
 * the height: the timeline is the product), the transport, the timeline,
 * and a scrollable toolbar whose tools open their options in a panel
 * above it. [startTool] opens a panel at once ("captions", "speech").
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
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(Menu.Root) }
    var panel by remember {
        mutableStateOf(
            when (startTool) {
                "captions" -> Panel.Captions
                "speech" -> Panel.Speech
                else -> null
            },
        )
    }
    var shownPanel by remember { mutableStateOf(panel) }
    if (panel != null) shownPanel = panel
    // The tools past the toolbar's five, while the 更多 sheet shows them.
    var moreTools by remember { mutableStateOf<List<Tool>>(emptyList()) }
    // Which mask layer the panel and the preview's handles edit.
    var maskLayer by remember { mutableIntStateOf(0) }
    // The title "朗读" opens the speech sheet for; null is free text.
    var speechText by remember { mutableStateOf<String?>(null) }
    var catalogueShelf by remember { mutableStateOf<Shelf?>(null) }
    var catalogueAdjust by remember { mutableStateOf(false) }
    val talkbackOn = remember {
        (application.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled == true
    }
    var listMode by remember { mutableStateOf(talkbackOn) }
    var jumping by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var pickingMedia by remember { mutableStateOf(false) }
    // Where a main-track add lands: after the selected clip, none for the
    // quick add, which puts pictures at the end.
    var insertAt by remember { mutableStateOf<Double?>(null) }
    // The main track's own add: after the selected clip there, else at the
    // end of the pictures.
    val addToMain = {
        insertAt = ui.view?.let { v ->
            val mainId = v.tracks.getOrNull(mainTrackIndex(v))?.id
            val clip = ui.selected?.let(v::clip)
            if (clip != null && clip.trackId == mainId) clip.end else v.pictureEnd
        }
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
                insertAt = null
            }
            inlineEdit != null -> inlineEdit = null
            fullscreen -> fullscreen = false
            panel != null -> panel = null
            ui.selected != null -> model.select(null)
            menu != Menu.Root -> menu = Menu.Root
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
    val panelScope: String? = selected?.let { clip ->
        val fps = view?.fps ?: 30.0
        "作用于：当前片段 · $selectedKind · ${timecode(clip.start, fps)}–${timecode(clip.end, fps)}"
    }
    val barContext = if (selected == null) "项目操作" else "片段操作 · $selectedKind"

    // A clip's panels go when the clip does.
    LaunchedEffect(selected?.id) {
        if (selected == null && panel in CLIP_PANELS) panel = null
        if (selected != null && panel == Panel.TextNew) panel = null
    }

    // System bars and the notch box the editor in; the keyboard must not,
    // or every IME animation frame would relayout the whole editor. Panels
    // that meet the keyboard lift themselves with imePadding.
    BoxWithConstraints(Modifier.fillMaxSize().background(ConcatColors.page).systemBarsPadding().displayCutoutPadding()) {
        val total = maxHeight
        val imeVisible = WindowInsets.isImeVisible
        val previewHeight: Dp = when {
            fullscreen -> total - Dimens.topBar - Dimens.transport
            listMode -> total * 0.22f
            else -> total * Dimens.PREVIEW_SHARE
        }
        Column(
            Modifier.fillMaxSize().then(
                // While the picker covers the editor, nothing under it is
                // read out or tapped: the picker is the screen.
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
                            onSelect = {
                                model.select(it)
                                if (it != null) menu = Menu.Root
                            },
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
                keyframe = selected?.takeIf { it.placeable }?.let { clip ->
                    val at = ((ui.position - clip.start) / clip.duration.coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
                    clip.keyedAt(at, 0.5 / ((view?.fps ?: 30.0) * clip.duration.coerceAtLeast(1e-6)))
                },
                fullscreen = fullscreen,
                onPlay = model::togglePlay,
                onSeek = model::scrubTo,
                onJump = { jumping = true },
                onKeyframe = model::toggleKeyframe,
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
                                onSelect = {
                                    model.select(it)
                                    if (it != null) menu = Menu.Root
                                },
                                onMove = { id, start, target ->
                                    model.move(id, start, target)
                                    model.select(id)
                                },
                                onTrim = { id, edge, delta ->
                                    model.trim(id, edge, delta)
                                    model.select(id)
                                },
                                onAddMedia = { addMenu = true },
                                onAddToMain = addToMain,
                                onCover = {
                                    model.select(null)
                                    panel = Panel.Cover
                                },
                                onTrackVisible = model::setTrackVisible,
                                onTrackMuted = model::setTrackMuted,
                                onRenameClip = { name -> ui.selected?.let { model.renameClip(it, name) } },
                                onSwap = { up -> ui.selected?.let { model.swapWithNeighbor(it, up) } },
                                onPurgeMedia = model::purgeMedia,
                                modifier = Modifier.fillMaxSize().semantics { traversalIndex = 0f },
                            )
                        } else {
                            Timeline(
                                view = view,
                                projectPath = path,
                                media = application.concat.media,
                                playhead = model.playhead,
                                selected = ui.selected,
                                onScrub = model::scrubTo,
                                onSelect = {
                                    model.select(it)
                                    if (it != null) menu = Menu.Root
                                },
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
                            )
                        }
                    }
                    PanelSlot(visible = panel != null, modifier = Modifier.align(Alignment.BottomCenter).semantics { traversalIndex = 1f }) {
                        CompositionLocalProvider(LocalPanelScope provides panelScope) {
                        Box(Modifier.fillMaxWidth().heightIn(max = room)) {
                            val close = { panel = null }
                            when (shownPanel) {
                                Panel.Speed -> selected?.let { SpeedPanel(it, { s, k -> model.setSpeed(s, k) }, model::setSpeedCurve, close) }
                                Panel.Freeze -> selected?.let { FreezePanel({ seconds -> model.freeze(seconds) }, close) }
                                Panel.Keyframes -> selected?.let { clip ->
                                    val at = if (clip.duration > 0) ((ui.position - clip.start) / clip.duration).coerceIn(0.0, 1.0) else 0.0
                                    KeyframePanel(
                                        clip,
                                        at,
                                        0.5 / ((view?.fps ?: 30.0) * clip.duration.coerceAtLeast(1e-6)),
                                        { property, ease -> model.toggleOneKey(property, ease) },
                                        model::clearKeysOf,
                                        close,
                                    )
                                }
                                Panel.Volume -> selected?.let { VolumePanel(it, model::setVolume, model::toggleMute, close) }
                                Panel.Opacity -> selected?.let { OpacityPanel(it, model::setOpacity, close) }
                                Panel.Fade -> selected?.let { FadePanel(it, model::setFades, close) }
                                Panel.Crop -> selected?.let { CropPanel(it, { patch -> model.setLook("裁剪", patch) }, close) }
                                Panel.Mask -> selected?.let { MaskPanel(it, maskLayer, { l -> maskLayer = l }, { patch -> model.setLook("蒙版", patch) }, close) }
                                Panel.Cutout -> selected?.let { CutoutSheet(cutout, model, it, close, onBrush = { brushClip = it }) }
                                Panel.Animation -> selected?.let { AnimationPanel(it, { patch -> model.setLook("动画", patch) }, close) }
                                Panel.TextNew -> TextPanel(null, { style -> model.saveText(null, style) }, close, loadFamilies = model::fontFamilies)
                                Panel.TextEdit -> selected?.let { clip ->
                                    TextPanel(
                                        clip,
                                        { style -> model.saveText(clip.id, style) },
                                        close,
                                        caption = view?.tracks?.firstOrNull { it.id == clip.trackId }?.captions != null,
                                        loadFamilies = model::fontFamilies,
                                    )
                                }
                                Panel.Effects -> PackagePanel(Shelf.Effects, catalogue, model, onMore = {
                                    catalogueAdjust = false
                                    catalogueShelf = Shelf.Effects
                                }, onClose = close)
                                Panel.Filters -> PackagePanel(Shelf.Filters, catalogue, model, onMore = {
                                    catalogueAdjust = false
                                    catalogueShelf = Shelf.Filters
                                }, onClose = close)
                                Panel.Transitions -> PackagePanel(Shelf.Transitions, catalogue, model, onMore = {
                                    catalogueAdjust = false
                                    catalogueShelf = Shelf.Transitions
                                }, onClose = close)
                                Panel.Aspect -> view?.let { v -> AspectPanel(v, { model.setAspect(it.width, it.height) }, close) }
                                Panel.Background -> BackgroundPanel(model::setBackground, model::setBackgroundPicture, close)
                                Panel.Cover -> CoverPanel(
                                    ui.cover,
                                    named = view?.cover != null,
                                    onFrame = model::setCoverFrame,
                                    onPicture = { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    onReset = model::resetCover,
                                    onClose = close,
                                )
                                Panel.Stickers -> StickersPanel(ui.stickers, { card -> model.addSticker(card, stickerName(card)) }, close)
                                Panel.Captions -> CaptionsSheet(captions, model, preferClip = selected?.id, onDismiss = close)
                                Panel.Speech -> SpeechSheet(speech, model, onDismiss = close, textClipId = speechText)
                                Panel.Voiceover -> VoiceoverSheet(voiceover, model, onDismiss = close)
                                Panel.Denoise -> DenoisePanel(
                                    strength = model.denoiseStrength(),
                                    scene = model.denoiseScene(),
                                    onScene = model::setDenoiseScene,
                                    onApply = model::setDenoiseStrength,
                                    onOff = {
                                        model.toggleDenoise()
                                        panel = null
                                    },
                                    onClose = close,
                                )
                                null -> Unit
                            }
                        }
                        }
                    }
                }

                if (!imeVisible) {
                    val tools = toolsFor(
                        selected = selected,
                        menu = menu,
                        mainTrackId = mainTrackId,
                        captionLane = selected != null &&
                            view?.tracks?.firstOrNull { it.id == selected.trackId }?.captions != null,
                        panel = panel,
                        actions = ToolActions(
                            openPanel = {
                                if (it == Panel.Mask) maskLayer = 0
                                panel = if (panel == it) null else it
                            },
                            openSpeech = { id ->
                                speechText = id
                                panel = Panel.Speech
                            },
                            setMenu = { menu = it },
                            deselect = {
                                model.select(null)
                                panel = null
                            },
                            addMedia = ::addMedia,
                            addOverlay = { pickOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                            addAudio = { pickAudio.launch(arrayOf("audio/*")) },
                            openDenoise = {
                                if (model.denoiseLayer() == null) model.toggleDenoise()
                                panel = Panel.Denoise
                            },
                            replace = { sound ->
                                if (sound) pickReplacementSound.launch(arrayOf("audio/*"))
                                else pickReplacement.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            },
                            reversing = ui.reversing,
                            selectMain = { model.selectAtPlayhead(mainTrackId) },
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
                        key = "${selected?.kind}-${selected != null}-$menu",
                        context = barContext,
                        onMore = { moreTools = it },
                        modifier = Modifier.semantics { traversalIndex = ORDER_TOOLBAR },
                    )
                }
            }
        }

        // What the editor has to say, the system's way: a toast the phone's
        // own reader picks up like any other, gone by itself.
        ui.message?.let { message ->
            LaunchedEffect(ui.messageStamp) {
                android.widget.Toast.makeText(application, message, android.widget.Toast.LENGTH_SHORT).show()
                delay(3500)
                model.dismissMessage()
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
                onDismiss = { pickingMedia = false; insertAt = null },
                onPicked = { uris, original ->
                    pickingMedia = false
                    val at = insertAt
                    insertAt = null
                    model.import(uris, audio = false, original = original, insertAt = at)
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
                    Text("第 ${minOf(imp.done + 1, imp.total)} 个，共 ${imp.total} 个", style = ConcatType.body, color = ConcatColors.fg)
                    LinearProgressIndicator(
                        progress = { if (imp.total > 0) imp.done.toFloat() / imp.total else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = ConcatColors.accent,
                        trackColor = ConcatColors.raised,
                    )
                    Text("${if (imp.total > 0) imp.done * 100 / imp.total else 0}%", style = ConcatType.label, color = ConcatColors.accent)
                    TextButton(onClick = { model.cancelImport() }) { Text("取消") }
                }
            }
        }
    }
    if (addMenu) {
        AlertDialog(
            onDismissRequest = { addMenu = false },
            containerColor = ConcatColors.launchRaised,
            title = { Text("添加什么", style = ConcatType.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    TextButton(onClick = { addMenu = false; insertAt = null; pickingMedia = true }) { Text("视频或图片") }
                    TextButton(onClick = { addMenu = false; pickAudio.launch(arrayOf("audio/*")) }) { Text("音频") }
                    TextButton(onClick = { addMenu = false; panel = Panel.TextNew }) { Text("文字") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { addMenu = false }) { Text("取消") } },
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
        IconAction(ConcatIcons.Redo, "重做", onRedo, enabled = canRedo, size = 20.dp, box = 36.dp)
        Box(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "重命名", onClick = onRename).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
            Text(name, style = ConcatType.heading, color = ConcatColors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = Spacing.sm).clearAndSetSemantics {})
        }
        if (resolution.isNotEmpty()) {
            Box(
                Modifier.height(28.dp).clip(RoundedCornerShape(Radii.sm)).border(1.dp, ConcatColors.lineStrong, RoundedCornerShape(Radii.sm))
                    .clickable(onClickLabel = "导出设置", onClick = onExport).semantics { contentDescription = "$resolution，导出设置" }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(resolution, style = ConcatType.badge.copy(fontSize = 11.sp), color = ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {})
                    ConcatIcon(ConcatIcons.ChevronDown, tint = ConcatColors.fgMuted, size = 14.dp)
                }
            }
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
        AccentButton("导出", onExport, enabled = canExport, height = 32.dp, modifier = Modifier.padding(end = Spacing.xs))
    }
}

@Composable
private fun Transport(
    position: Double,
    duration: Double,
    playing: Boolean,
    keyframe: Boolean?,
    fullscreen: Boolean,
    onPlay: () -> Unit,
    onSeek: (Double) -> Unit,
    onJump: () -> Unit,
    onKeyframe: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().height(Dimens.transport).padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(Radii.sm))
                .clickable(enabled = duration > 0, onClickLabel = "跳转时间", onClick = onJump)
                .semantics { contentDescription = "当前 ${position.toInt()} 秒，全长 ${duration.toInt()} 秒，跳转时间" }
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
        if (keyframe != null) {
            IconAction(
                if (keyframe) ConcatIcons.KeyframeFilled else ConcatIcons.Keyframe,
                "关键帧",
                onKeyframe,
                tint = if (keyframe) ConcatColors.accent else ConcatColors.fg,
                size = 18.dp,
                box = 36.dp,
            )
        }
        IconAction(ConcatIcons.Maximize, if (fullscreen) "退出全屏" else "全屏", onFullscreen, size = 18.dp, box = 36.dp,
            tint = if (fullscreen) ConcatColors.accent else ConcatColors.fg)
    }
}

/** One of the transport's seek buttons: a short label, 44dp tall. */
@Composable
private fun SeekButton(label: String, speak: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(Radii.sm))
            .clickable(enabled = enabled, onClickLabel = speak, onClick = onClick)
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
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md).padding(bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text("更多工具", style = ConcatType.heading, color = ConcatColors.fg)
            for (row in tools.chunked(4)) {
                Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    for (tool in row) {
                        ToolButton(
                            tool.icon,
                            tool.label,
                            { onPick(tool) },
                            modifier = Modifier.weight(1f),
                            active = tool.active,
                            enabled = tool.enabled,
                            width = null,
                        )
                    }
                    for (i in row.size until 4) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** Tools beside 返回 that show before 更多 takes the last cell. */
private const val TOOLBAR_CELLS = 5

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
        val shown = rest.take(TOOLBAR_CELLS)
        val overflow = rest.drop(TOOLBAR_CELLS)
        // Keyed by what is selected, not by the tools' states, so a tool
        // lighting up does not swap the row.
        Crossfade(targetState = key, animationSpec = Motion.tweenShort(), label = "toolbar") { _ ->
            Row(
                Modifier.fillMaxSize().padding(horizontal = Spacing.xs, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (back != null) {
                    Box(
                        Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(Radii.md)).clickable(onClickLabel = "返回", onClick = back.onClick).semantics { contentDescription = "返回" },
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
                            "更多",
                            { onMore(overflow) },
                            modifier = Modifier.weight(1f),
                            width = null,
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
    /** Opens the speech sheet for a title clip (null for free text). */
    val openSpeech: (String?) -> Unit,
    val setMenu: (Menu) -> Unit,
    val deselect: () -> Unit,
    val addMedia: () -> Unit,
    val addOverlay: () -> Unit,
    val addAudio: () -> Unit,
    /** Opens the denoise page, turning it on first when it is off. */
    val openDenoise: () -> Unit,
    /** A file picked to stand in for the selected clip's: a sound file when true. */
    val replace: (Boolean) -> Unit,
    /** The clip a reverse is being written for, and how far it is. */
    val reversing: Pair<String, Float>?,
    val selectMain: () -> Unit,
    val split: () -> Unit,
    val catalogue: (Shelf, Boolean) -> Unit,
    val model: EditorViewModel,
)

/** The toolbar for what is selected (or the menu open when nothing is): only what the engine does. */
private fun toolsFor(
    selected: Clip?,
    menu: Menu,
    mainTrackId: String?,
    captionLane: Boolean,
    panel: Panel?,
    actions: ToolActions,
): List<Tool> {
    val a = actions
    val m = a.model
    fun open(which: Panel) = { a.openPanel(which) }
    if (selected == null) {
        return when (menu) {
            Menu.Root -> listOf(
                Tool(ConcatIcons.Razor, "编辑", onClick = a.selectMain),
                Tool(ConcatIcons.Music, "音频") { a.setMenu(Menu.Audio) },
                Tool(ConcatIcons.TextMark, "文字") { a.setMenu(Menu.Text) },
                Tool(ConcatIcons.Sticker, "贴纸", active = panel == Panel.Stickers, onClick = open(Panel.Stickers)),
                Tool(ConcatIcons.Image, "叠加", onClick = a.addOverlay),
                Tool(ConcatIcons.Sparkle, "特效", active = panel == Panel.Effects) {
                    a.selectMain()
                    a.openPanel(Panel.Effects)
                },
                Tool(ConcatIcons.Filter, "滤镜", active = panel == Panel.Filters) {
                    a.selectMain()
                    a.openPanel(Panel.Filters)
                },
                Tool(ConcatIcons.Rows, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions)),
                Tool(ConcatIcons.Transition, "转场", active = panel == Panel.Transitions, onClick = open(Panel.Transitions)),
                Tool(ConcatIcons.Fit, "画幅", active = panel == Panel.Aspect, onClick = open(Panel.Aspect)),
                Tool(ConcatIcons.Slot, "背景", active = panel == Panel.Background, onClick = open(Panel.Background)),
                Tool(ConcatIcons.Sliders, "调整") {
                    a.selectMain()
                    a.catalogue(Shelf.Effects, true)
                },
                Tool(ConcatIcons.Import, "媒体", onClick = a.addMedia),
            )
            Menu.Audio -> listOf(
                Tool(ConcatIcons.ChevronLeft, "") { a.setMenu(Menu.Root) },
                Tool(ConcatIcons.Import, "音效", onClick = a.addAudio),
                Tool(ConcatIcons.Waveform, "降噪", active = m.denoiseLayer() != null) { a.openDenoise() },
                Tool(ConcatIcons.Mic, "配音", active = panel == Panel.Voiceover, onClick = open(Panel.Voiceover)),
                Tool(ConcatIcons.Waveform, "文字转语音", active = panel == Panel.Speech) { a.openSpeech(null) },
                Tool(ConcatIcons.Rows, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions)),
            )
            Menu.Text -> listOf(
                Tool(ConcatIcons.ChevronLeft, "") { a.setMenu(Menu.Root) },
                Tool(ConcatIcons.Plus, "添加文字", active = panel == Panel.TextNew, onClick = open(Panel.TextNew)),
                Tool(ConcatIcons.Rows, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions)),
                Tool(ConcatIcons.Waveform, "文字转语音", active = panel == Panel.Speech) { a.openSpeech(null) },
            )
        }
    }
    val back = Tool(ConcatIcons.ChevronLeft, "", onClick = a.deselect)
    if (selected.kind == ClipKind.Transition) {
        return listOf(
            back,
            Tool(ConcatIcons.Transition, "更换", active = panel == Panel.Transitions, onClick = open(Panel.Transitions)),
            Tool(ConcatIcons.Sliders, "调整") { a.catalogue(Shelf.Transitions, true) },
            Tool(ConcatIcons.Copy, "复制", onClick = m::duplicate),
            Tool(ConcatIcons.Trash, "删除", onClick = m::delete),
        )
    }
    val picture = selected.kind == ClipKind.Video || selected.kind == ClipKind.Image
    val sound = selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio
    val moved = selected.scale != 1.0 || selected.offsetX != 0.0 || selected.offsetY != 0.0 || selected.rotation != 0.0
    return buildList {
        add(back)
        if (selected.kind == ClipKind.Text) add(Tool(ConcatIcons.TextMark, "编辑", active = panel == Panel.TextEdit, onClick = open(Panel.TextEdit)))
        if (selected.kind == ClipKind.Text && captionLane) add(Tool(ConcatIcons.Rows, "字幕列表", active = panel == Panel.Captions, onClick = open(Panel.Captions)))
        if (selected.kind == ClipKind.Text) add(Tool(ConcatIcons.Mic, "朗读", active = panel == Panel.Speech) { a.openSpeech(selected.id) })
        add(Tool(ConcatIcons.Split, "分割", onClick = a.split))
        // Speed is a property of moving footage and recorded sound, not of
        // pictures, titles or effects.
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) add(Tool(ConcatIcons.SpeedConstant, "速度", active = panel == Panel.Speed, onClick = open(Panel.Speed)))
        if (sound) add(Tool(ConcatIcons.Volume, "音量", active = panel == Panel.Volume, onClick = open(Panel.Volume)))
        if (sound) add(Tool(ConcatIcons.Curves, "淡入淡出", active = panel == Panel.Fade, onClick = open(Panel.Fade)))
        add(Tool(ConcatIcons.Trash, "删除", onClick = m::delete))
        add(Tool(ConcatIcons.Copy, "复制", onClick = m::duplicate))
        add(Tool(ConcatIcons.Sparkle, "特效", active = panel == Panel.Effects, onClick = open(Panel.Effects)))
        if (selected.kind != ClipKind.Audio) add(Tool(ConcatIcons.Filter, "滤镜", active = panel == Panel.Filters, onClick = open(Panel.Filters)))
        add(Tool(ConcatIcons.Sliders, "调整") { a.catalogue(Shelf.Effects, true) })
        if (selected.kind != ClipKind.Audio) add(Tool(ConcatIcons.Eye, "不透明度", active = panel == Panel.Opacity, onClick = open(Panel.Opacity)))
        if (picture) add(Tool(ConcatIcons.FlipH, "翻转", active = selected.flipH, onClick = m::flip))
        if (selected.placeable) add(Tool(ConcatIcons.Wand, "动画", active = panel == Panel.Animation, onClick = open(Panel.Animation)))
        if (selected.placeable) add(Tool(ConcatIcons.Keyframe, "关键帧", active = panel == Panel.Keyframes, onClick = open(Panel.Keyframes)))
        if (picture) add(Tool(ConcatIcons.Frame, "裁剪", active = panel == Panel.Crop, onClick = open(Panel.Crop)))
        if (picture) add(Tool(ConcatIcons.MaskCircle, "蒙版", active = panel == Panel.Mask, onClick = open(Panel.Mask)))
        if (picture) add(Tool(ConcatIcons.Cutout, "抠像", active = panel == Panel.Cutout, onClick = open(Panel.Cutout)))
        if (picture) add(Tool(ConcatIcons.Pause, "定格", active = panel == Panel.Freeze, onClick = open(Panel.Freeze)))
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) {
            val running = a.reversing
            when {
                running?.first == selected.id ->
                    add(Tool(ConcatIcons.Reverse, "正在倒放 ${(running.second * 100).toInt()}%", active = true, onClick = m::cancelReverse))
                else -> add(Tool(ConcatIcons.Reverse, "倒放", enabled = running == null, onClick = m::reverse))
            }
        }
        if (picture || selected.kind == ClipKind.Audio) add(Tool(ConcatIcons.Import, "替换") { a.replace(selected.kind == ClipKind.Audio) })
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) add(Tool(if (selected.muted) ConcatIcons.VolumeOff else ConcatIcons.Volume, if (selected.muted) "取消静音" else "静音", onClick = m::toggleMute))
        if (selected.placeable) add(Tool(ConcatIcons.Reset, "重置", enabled = moved, onClick = m::resetTransform))
        if (selected.kind.hasSound) add(Tool(ConcatIcons.Rows, "字幕", active = panel == Panel.Captions, onClick = open(Panel.Captions)))
        if (picture && selected.trackId == mainTrackId) add(Tool(ConcatIcons.Transition, "转场", active = panel == Panel.Transitions, onClick = open(Panel.Transitions)))
    }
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
