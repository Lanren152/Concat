// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.concat.editor.api.ApiEvent
import app.concat.editor.api.AppliedEffect
import app.concat.editor.api.ClipBounds
import app.concat.editor.api.ClipKind
import app.concat.editor.api.Commands
import app.concat.editor.api.JobTracker
import app.concat.editor.api.MediaItem
import app.concat.editor.api.ProjectView
import app.concat.editor.api.ShapeCard
import app.concat.editor.api.errorMessage
import app.concat.editor.api.wasCancelled
import app.concat.editor.concat
import app.concat.editor.engine.PreviewBridge
import app.concat.editor.export.ExportPreset
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class Importing(val done: Int, val total: Int, val name: String)

data class EditorUi(
    val view: ProjectView? = null,
    val selected: String? = null,
    val position: Double = 0.0,
    val playing: Boolean = false,
    /** The preview draws the slower way: the phone's graphics failed under it. */
    val previewSlower: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    /** The import in flight: how many are done, how many in all, the file being read. */
    val importing: Importing? = null,
    /** The clip a reverse is being written for, and how far it is (0..1). */
    val reversing: Pair<String, Float>? = null,
    /** Each title's and shape's block as the engine painted it, for the transform box. */
    val bounds: Map<String, ClipBounds> = emptyMap(),
    /** The Stickers page's cards, once the engine has said them. */
    val stickers: List<ShapeCard> = emptyList(),
    /** The cover the project names, painted; none while it names none (the timeline shows its first frame). */
    val cover: Bitmap? = null,
)

/**
 * One open project: its state as the API last replied, the playhead, the
 * selection and the preview. Every edit is `edit.apply` (or undo/redo),
 * then `preview.refresh()`, and the reply is the new state, so the screen
 * never guesses. Engine calls run on the IO dispatcher, one edit at a time.
 */
class EditorViewModel(application: Application, val path: String) : AndroidViewModel(application) {
    private val app = application.concat
    private val api = app.api
    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui
    val exports get() = app.exports
    val models get() = app.models

    @Volatile private var preview: PreviewBridge? = null
    /** The surface waiting for the preview, when it came first. */
    private var pending: Triple<Surface, Int, Int>? = null
    private val edits = Mutex()
    private val seeks = Channel<Double>(Channel.CONFLATED)
    @Volatile private var scrubbedAt = 0L
    private var closed = false
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val view = api.open(path)
                _ui.update { it.copy(view = view) }
                val made = withContext(Dispatchers.IO) { api.engine.preview(path).also { it.refresh() } }
                preview = made
                pending?.let { (surface, width, height) -> made.attachSurface(surface, width, height, MODE) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "could not open $path", error)
                say(error.message ?: "项目无法打开。")
            }
        }
        // The painted blocks of the titles and shapes, again whenever the
        // project changes, so the transform box sits on what is drawn.
        viewModelScope.launch {
            ui.map { it.view }.distinctUntilChanged().collectLatest { view ->
                if (view == null) return@collectLatest
                try {
                    val bounds = api.bounds(path)
                    _ui.update { it.copy(bounds = bounds) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "clips.bounds failed", error)
                }
            }
        }
        // The cover, painted again when the document names another.
        viewModelScope.launch {
            ui.map { it.view?.cover?.toString() }.distinctUntilChanged().collectLatest { named ->
                if (named == null) {
                    _ui.update { it.copy(cover = null) }
                    return@collectLatest
                }
                try {
                    val file = File(getApplication<Application>().cacheDir, "cover-${path.hashCode()}.png")
                    api.projectCover(path, file.absolutePath, COVER_SIDE, COVER_SIDE)
                    val painted = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.absolutePath) }
                    _ui.update { it.copy(cover = painted) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "project.cover failed", error)
                }
            }
        }
        viewModelScope.launch {
            try {
                val cards = api.shapes()
                _ui.update { it.copy(stickers = cards) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "shapes.list failed", error)
            }
        }
        // Scrubs, the latest one only: a drag sends far more than a frame can show.
        viewModelScope.launch(Dispatchers.IO) {
            for (seconds in seeks) preview?.seek(seconds)
        }
        // The playhead, from the engine's clock while it plays.
        viewModelScope.launch {
            while (true) {
                val shown = preview
                if (shown != null && SystemClock.uptimeMillis() - scrubbedAt > 300) {
                    val (at, playing, slower) = withContext(Dispatchers.IO) {
                        Triple(shown.position(), shown.isPlaying(), shown.slower())
                    }
                    _ui.update { it.copy(position = at, playing = playing, previewSlower = slower) }
                }
                delay(if (_ui.value.playing) 33 else 250)
            }
        }
    }

    // -- the preview's surface, from the SurfaceHolder callbacks (main thread) --

    fun surfaceChanged(surface: Surface, width: Int, height: Int) {
        pending = Triple(surface, width, height)
        preview?.attachSurface(surface, width, height, MODE)
    }

    fun surfaceDestroyed() {
        pending = null
        // Must return only once nothing draws on it.
        preview?.detachSurface()
    }

    // -- transport --

    fun togglePlay() {
        val shown = preview ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (shown.isPlaying()) shown.pause() else shown.play()
            _ui.update { it.copy(playing = shown.isPlaying()) }
        }
    }

    fun pause() {
        val shown = preview ?: return
        viewModelScope.launch(Dispatchers.IO) {
            shown.pause()
            _ui.update { it.copy(playing = false) }
        }
    }

    /** Moves the playhead to [seconds] at once, the frame as soon as the engine can. */
    fun scrubTo(seconds: Double) {
        val duration = _ui.value.view?.duration ?: 0.0
        val at = seconds.coerceIn(0.0, duration)
        scrubbedAt = SystemClock.uptimeMillis()
        if (_ui.value.playing) pause()
        _ui.update { it.copy(position = at) }
        seeks.trySend(at)
    }

    fun select(clipId: String?) = _ui.update { it.copy(selected = clipId) }

    // -- edits --

    private fun change(label: String, body: suspend () -> ProjectView?) {
        viewModelScope.launch {
            edits.withLock {
                _ui.update { it.copy(busy = true) }
                try {
                    val view = body()
                    if (view != null) {
                        withContext(Dispatchers.IO) { preview?.refresh() }
                        _ui.update { ui ->
                            ui.copy(
                                view = view,
                                selected = ui.selected?.takeIf { view.clip(it) != null },
                                position = ui.position.coerceAtMost(view.duration),
                            )
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "$label failed", error)
                    say(error.message ?: "${label}未成功。")
                } finally {
                    _ui.update { it.copy(busy = false) }
                }
            }
        }
    }

    private suspend fun apply(command: JSONObject) = api.apply(path, command)

    /**
     * An edit another screen's model makes (captions placed, a file read
     * aloud): run in turn with every other edit, its reply shown and the
     * preview refreshed, as [change] does.
     */
    fun edit(label: String, body: suspend () -> ProjectView?) = change(label, body)

    /**
     * A clip dragged to [start] on [target]: `moveClips`, or onto a new lane
     * `moveClipsToNewTrack`, which makes the lane and moves the clip in one
     * undo step.
     */
    fun move(clipId: String, start: Double, target: LaneTarget) {
        val at = start.coerceAtLeast(0.0)
        change("移动") {
            when (target) {
                is LaneTarget.Existing -> apply(Commands.moveClips(listOf(Triple(clipId, at, target.trackId))))
                LaneTarget.NewTop, LaneTarget.NewBottom ->
                    apply(Commands.moveClipsToNewTrack(listOf(clipId to at), bottom = target == LaneTarget.NewBottom))
            }
        }
    }

    /** One end of a clip dragged by [delta] seconds: `trimClip`, the lane left as it is. */
    fun trim(clipId: String, edge: String, delta: Double) {
        change("裁剪") { apply(Commands.trimClip(clipId, edge, delta, ripple = false)) }
    }

    /** A sound file (read aloud, recorded) into the bin and onto the timeline at [at]. */
    fun placeSound(file: String, at: Double, label: String) {
        change(label) {
            val after = api.import(path, file)
            val id = after.createdId ?: after.media.firstOrNull { it.path == file || File(it.path).name == File(file).name }?.id
                ?: return@change after
            val view = apply(Commands.addClipsInSequence(listOf(id), at))
            view.createdId?.let { created -> _ui.update { it.copy(selected = created) } }
            view
        }
    }

    // -- effects, filters, transitions --

    /**
     * A package from the catalogue onto the selected clip: an effect or a
     * filter at the end of its picture chain (`updateClip` with the whole
     * `videoEffects`), a sound effect at the end of its sound chain
     * (`filters`). A transition is a clip of its own, centred on the cut
     * into the selected clip, or at the playhead with nothing selected.
     */
    fun applyPackage(kind: String, packageId: String, name: String) {
        if (kind == "transition") {
            val clip = selectedClip()
            if (clip?.kind == ClipKind.Transition) {
                // A transition clip selected: this one in its place, at its
                // defaults, one undo step. A transition's package is the clip.
                change("转场") {
                    val view = apply(
                        Commands.batch(
                            listOf(
                                Commands.removeClips(listOf(clip.id), ripple = false),
                                Commands.addTransitionClip(packageId, name, clip.start, clip.duration, clip.trackId),
                            ),
                        ),
                    )
                    view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
                    view
                }
                return
            }
            val at = clip?.start ?: _ui.value.position
            val start = (at - 0.5).coerceAtLeast(0.0)
            change("转场") {
                val view = apply(Commands.addTransitionClip(packageId, name, start, duration = 1.0))
                view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
                view
            }
            return
        }
        val clip = selectedClip() ?: return say("请先选中一个片段。")
        val field = if (kind == "audio") "filters" else "videoEffects"
        val chain = (if (kind == "audio") clip.filters else clip.videoEffects).map { it.raw }
        change(name) { apply(Commands.setChain(clip.id, field, chain + AppliedEffect.fresh(packageId))) }
    }

    private val liveChains = Channel<Triple<String, String, List<JSONObject>>>(Channel.CONFLATED)

    init {
        viewModelScope.launch {
            for ((clipId, field, chain) in liveChains) {
                edits.withLock {
                    try {
                        val view = apply(Commands.setChain(clipId, field, chain))
                        withContext(Dispatchers.IO) { preview?.refresh() }
                        _ui.update { it.copy(view = view) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(TAG, "live parameter failed", error)
                    }
                }
            }
        }
    }

    /**
     * One link of a chain changed as a slider moves: the newest whole chain
     * wins, so a drag sends only what the engine can keep up with.
     */
    fun setLink(clipId: String, field: String, index: Int, link: JSONObject) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        // A transition's package and knobs are the clip itself, not a chain an edit replaces.
        if (clip.kind == ClipKind.Transition) return
        val chain = (if (field == "filters") clip.filters else clip.videoEffects).map { it.raw }.toMutableList()
        if (index !in chain.indices) return
        chain[index] = link
        liveChains.trySend(Triple(clipId, field, chain))
    }

    fun removeLink(clipId: String, field: String, index: Int) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        val chain = (if (field == "filters") clip.filters else clip.videoEffects).map { it.raw }.toMutableList()
        if (index !in chain.indices) return
        chain.removeAt(index)
        change("移除") { apply(Commands.setChain(clipId, field, chain)) }
    }

    /** Several links off one clip at once, (field, index) each: one undo step. */
    fun removeLinks(clipId: String, links: List<Pair<String, Int>>) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        if (links.isEmpty()) return
        val commands = listOf("videoEffects", "filters").mapNotNull { field ->
            val gone = links.filter { it.first == field }.map { it.second }.toSet()
            if (gone.isEmpty()) return@mapNotNull null
            val chain = (if (field == "filters") clip.filters else clip.videoEffects).map { it.raw }
            Commands.setChain(clipId, field, chain.filterIndexed { i, _ -> i !in gone })
        }
        change("移除") { apply(if (commands.size == 1) commands[0] else Commands.batch(commands)) }
    }

    /** On the main lane, swaps a clip with its neighbour and repacks the lane from its start. */
    fun swapWithNeighbor(clipId: String, up: Boolean) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return
        if (clip.trackId != mainId) return
        val lane = view.clips.filter { it.trackId == mainId }.sortedBy { it.start }
        val index = lane.indexOfFirst { it.id == clipId }
        if (index < 0) return
        val target = if (up) index - 1 else index + 1
        if (target !in lane.indices) return
        val reordered = lane.toMutableList().apply { add(target, removeAt(index)) }
        change("交换位置") {
            var at = lane.first().start
            val moves = reordered.map { c ->
                val start = at
                at += c.duration
                Triple(c.id, start, mainId)
            }
            apply(Commands.moveClips(moves))
        }
    }

    /** Media no clip uses any more: the files that can be freed. */
    fun unusedMedia(): List<MediaItem> {
        val view = _ui.value.view ?: return emptyList()
        val used = view.clips.mapNotNull { it.mediaId.ifBlank { null } }.toSet()
        return view.media.filter { it.id !in used }
    }

    /** Removes unused files from the bin and deletes their copies from the app's storage. */
    fun purgeMedia(items: List<MediaItem>) {
        if (items.isEmpty()) return
        change("清理素材") {
            var view: ProjectView? = null
            for (item in items) {
                view = apply(Commands.removeMedia(item.id))
                withContext(Dispatchers.IO) { runCatching { File(item.path).delete() } }
            }
            view
        }
    }

    /** Re-encodes a big file through the engine's own export at 1080p; null when it fails. */
    private suspend fun compressVideo(source: File): File? {
        var width = 1080
        var height = 1920
        try {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(source.absolutePath)
                val w = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (w > 0 && h > 0) {
                    val shownW = if (rotation == 90 || rotation == 270) h else w
                    val shownH = if (rotation == 90 || rotation == 270) w else h
                    val scale = minOf(1.0, 1080.0 / minOf(shownW, shownH))
                    width = ((shownW * scale).toInt() and -2).coerceAtLeast(2)
                    height = ((shownH * scale).toInt() and -2).coerceAtLeast(2)
                }
            } finally {
                runCatching { retriever.release() }
            }
        } catch (_: Exception) {
        }
        val stamp = System.currentTimeMillis()
        val folder = File(getApplication<Application>().filesDir, "compress/$stamp").apply { mkdirs() }
        val output = File(getApplication<Application>().filesDir, "media/compressed-$stamp.mp4")
        output.parentFile?.mkdirs()
        var projectPath: String? = null
        return try {
            projectPath = api.createProject(folder.absolutePath, "c$stamp", width, height, 30)
            val imported = api.import(projectPath, source.absolutePath)
            val mediaId = imported.createdId ?: imported.media.lastOrNull()?.id ?: return null
            api.apply(projectPath, Commands.addClipsInSequence(listOf(mediaId), 0.0))
            val job = api.exportRun(projectPath, output.absolutePath, width, height, 23, "veryfast")
            val finished = CompletableDeferred<Boolean>()
            val watcher = viewModelScope.launch {
                api.events.collect { event ->
                    if (event.job != job) return@collect
                    when (event) {
                        is ApiEvent.Done -> finished.complete(File(event.output).exists())
                        is ApiEvent.Failed -> finished.complete(false)
                        else -> Unit
                    }
                }
            }
            val ok = withTimeoutOrNull(30 * 60_000L) { finished.await() } ?: false
            watcher.cancel()
            if (ok && output.length() > 0) output else null
        } catch (_: Exception) {
            null
        } finally {
            projectPath?.let { runCatching { api.close(it, save = false) } }
            runCatching { folder.deleteRecursively() }
        }
    }

    /** Files past this size are re-encoded on import; smaller ones are copied as they are. */
    private val compressOverBytes = 200L * 1024 * 1024

    /** A clip's name, the one the list and the reader say. */
    fun renameClip(clipId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        change("重命名") { apply(Commands.updateClip(clipId, JSONObject().put("name", trimmed))) }
    }

    fun undo() = change("撤销") { api.undo(path).also { say("已撤销") } }
    fun redo() = change("重做") { api.redo(path).also { say("已重做") } }

    fun split() {
        val clip = selectedClip() ?: return
        change("分割") { apply(Commands.splitClips(listOf(clip.id), _ui.value.position)) }
    }

    fun delete() {
        val clip = selectedClip() ?: return
        _ui.update { it.copy(selected = null) }
        change("删除") { apply(Commands.removeClips(listOf(clip.id), ripple = true)) }
    }

    /**
     * A copy of the whole clip right after it, on its lane, in one undo
     * step: the edit model's own `duplicateClips`.
     */
    fun duplicate() {
        val clip = selectedClip() ?: return
        change("复制") {
            val view = apply(Commands.duplicateClips(listOf(clip.id)))
            view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
            view
        }
    }

    /**
     * The picture under the playhead held for a second: `clips.freeze`, the
     * hold left selected. The playhead has to be inside the clip.
     */
    fun freeze() {
        val clip = selectedClip() ?: return
        val at = _ui.value.position
        val edge = 1.0 / (_ui.value.view?.fps ?: 30.0)
        if (at <= clip.start + edge || at >= clip.end - edge) return say("把播放头移到片段内部再定格。")
        change("定格") {
            val view = api.clipsFreeze(path, clip.id, at)
            view.clips.firstOrNull { it.trackId == clip.trackId && kotlin.math.abs(it.start - at) < 1e-6 }
                ?.let { hold -> _ui.update { it.copy(selected = hold.id) } }
            view
        }
    }

    /** A picked file in place of the selected clip's, its place, length and look kept. */
    fun replace(uri: Uri?) {
        val clip = selectedClip() ?: return
        if (uri == null) return
        change("替换") {
            val file = withContext(Dispatchers.IO) { copyIn(uri) }
            api.clipsReplace(path, clip.id, file.absolutePath)
        }
    }

    private val reverses = JobTracker("reverse", ::onReverse)

    init {
        viewModelScope.launch { api.rawEvents.collect { reverses.offer(it) } }
    }

    /**
     * The selected clip's span written backwards (`clips.reverse`, a job),
     * then shown from the copy (`clips.useReversed`) as one undo step.
     */
    fun reverse() {
        val clip = selectedClip() ?: return
        if (_ui.value.reversing != null) return say("已有倒放在进行。")
        _ui.update { it.copy(reversing = clip.id to 0f) }
        reverses.expect()
        viewModelScope.launch {
            try {
                reverses.start(api.clipsReverse(path, clip.id))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reverses.stop()
                _ui.update { it.copy(reversing = null) }
                say(error.message ?: "倒放没有启动。")
            }
        }
    }

    fun cancelReverse() {
        val job = reverses.job ?: return
        viewModelScope.launch {
            try {
                api.reverseCancel(job)
            } catch (error: Exception) {
                Log.w(TAG, "reverse cancel failed", error)
            }
        }
    }

    private fun onReverse(event: JSONObject) {
        when (event.optString("event")) {
            "reverse.progress" -> _ui.update { ui ->
                ui.copy(reversing = ui.reversing?.copy(second = event.optDouble("fraction", 0.0).toFloat()))
            }
            "reverse.done" -> {
                reverses.stop()
                _ui.update { it.copy(reversing = null) }
                change("倒放") { api.clipsUseReversed(path, event) }
            }
            "reverse.failed" -> {
                reverses.stop()
                _ui.update { it.copy(reversing = null) }
                if (!event.wasCancelled()) say(event.errorMessage())
            }
        }
    }

    fun setSpeed(speed: Double) {
        val clip = selectedClip() ?: return
        change("速度") { apply(Commands.setClipSpeed(clip.id, speed)) }
    }

    fun setVolume(volume: Double) {
        val clip = selectedClip() ?: return
        change("音量") { apply(Commands.updateClip(clip.id, JSONObject().put("volume", volume))) }
    }

    fun setOpacity(opacity: Double) {
        val clip = selectedClip() ?: return
        change("不透明度") { apply(Commands.updateClip(clip.id, JSONObject().put("opacity", opacity.coerceIn(0.0, 1.0)))) }
    }

    fun setFades(fadeIn: Double, fadeOut: Double) {
        val clip = selectedClip() ?: return
        change("淡入淡出") { apply(Commands.updateClip(clip.id, JSONObject().put("fadeIn", fadeIn).put("fadeOut", fadeOut))) }
    }

    /** A crop, mask or animation patch ([ClipLook.kt]) onto the selected clip: one undo step. */
    fun setLook(label: String, patch: JSONObject) {
        val clip = selectedClip() ?: return
        change(label) { apply(Commands.updateClip(clip.id, patch)) }
    }

    fun toggleMute() {
        val clip = selectedClip() ?: return
        change(if (clip.muted) "取消静音" else "静音") { apply(Commands.updateClip(clip.id, JSONObject().put("muted", !clip.muted))) }
    }

    /** The main track's own sound off or on, every clip on it in one undo step. */
    fun setTrackSoundMuted(trackId: String, muted: Boolean) {
        val clips = _ui.value.view?.clips?.filter { it.trackId == trackId && it.kind == ClipKind.Video }.orEmpty()
        if (clips.isEmpty()) return
        change(if (muted) "静音" else "取消静音") {
            apply(Commands.batch(clips.map { Commands.updateClip(it.id, JSONObject().put("muted", muted)) }))
        }
    }

    /** A lane's picture shown or hidden: `setTrackFlag`, its sound untouched. */
    fun setTrackVisible(trackId: String, visible: Boolean) {
        change(if (visible) "显示轨道" else "隐藏轨道") { apply(Commands.setTrackFlag(trackId, "visible", visible)) }
    }

    /** A lane's sound muted or not: `setTrackFlag`, its picture untouched. */
    fun setTrackMuted(trackId: String, muted: Boolean) {
        change(if (muted) "静音轨道" else "取消静音轨道") { apply(Commands.setTrackFlag(trackId, "muted", muted)) }
    }

    fun flip() {
        val clip = selectedClip() ?: return
        change("翻转") { apply(Commands.updateClip(clip.id, JSONObject().put("flipH", !clip.flipH))) }
    }

    /**
     * A picture placed on the preview: `setClipTransform`, one undo step
     * at the end of the gesture. Scale over the fitted size, offsets as
     * fractions of the frame, clockwise degrees.
     */
    fun setTransform(clipId: String, scale: Double, offsetX: Double, offsetY: Double, rotation: Double) {
        change("移动") { apply(Commands.setClipTransform(clipId, scale, offsetX, offsetY, rotation)) }
    }

    fun resetTransform() {
        val clip = selectedClip() ?: return
        setTransform(clip.id, 1.0, 0.0, 0.0, 0.0)
    }

    /**
     * The keyframe diamond: the selected clip's placement and opacity keyed
     * where the playhead is, or those keys taken off when it already sits
     * on one.
     */
    fun toggleKeyframe() {
        val clip = selectedClip() ?: return
        if (clip.duration <= 0) return
        val at = ((_ui.value.position - clip.start) / clip.duration).coerceIn(0.0, 1.0)
        val tolerance = 0.5 / ((_ui.value.view?.fps ?: 30.0) * clip.duration)
        val properties = listOf(
            "scale" to clip.scale, "offsetX" to clip.offsetX, "offsetY" to clip.offsetY,
            "rotation" to clip.rotation, "opacity" to clip.opacity,
        )
        if (clip.keyedAt(at, tolerance)) {
            val commands = clip.keys.flatMap { (property, ats) ->
                ats.filter { kotlin.math.abs(it - at) <= tolerance }.map { Commands.clearClipKey(clip.id, property, it) }
            }
            change("关键帧") { apply(Commands.batch(commands)) }
        } else {
            change("关键帧") { apply(Commands.batch(properties.map { (name, value) -> Commands.setClipKey(clip.id, name, at, value) })) }
        }
    }

    /** The frame's shape: `project.setVideo`, the rate kept. */
    fun setAspect(width: Int, height: Int) {
        val view = _ui.value.view ?: return
        if (view.width == width && view.height == height) return
        change("画幅") { api.setVideo(path, width, height, view.rateNum, view.rateDen) }
    }

    fun setBackground(background: JSONObject) {
        val view = _ui.value.view ?: return
        change("背景") { apply(Commands.setTimelineBackground(view.timelineId, background)) }
    }

    fun rename(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        change("重命名") {
            api.rename(path, clean)
            api.get(path)
        }
    }

    /** The clip under the playhead on [trackId], selected: the Edit tool. */
    fun selectAtPlayhead(trackId: String?) {
        val view = _ui.value.view ?: return
        val at = _ui.value.position
        val clip = view.clips.firstOrNull { (trackId == null || it.trackId == trackId) && at >= it.start && at < it.end }
            ?: view.clips.filter { trackId == null || it.trackId == trackId }.minByOrNull { kotlin.math.abs(it.start - at) }
        select(clip?.id)
    }

    /** A new title at the playhead, or the selected one restyled when [clipId] names it. */
    fun saveText(clipId: String?, content: String, fontSize: Double, color: String, fontWeight: Double? = null) {
        if (content.isBlank()) return
        val existing = _ui.value.view?.clip(clipId)
        val lane = existing?.let { clip -> _ui.value.view?.tracks?.firstOrNull { it.id == clip.trackId } }
        val captions = lane?.captions
        change("文字") {
            if (existing != null && lane != null && captions != null) {
                // A caption: its words are its own, its look is the lane's,
                // and the lane's look restyles every caption on it - one edit.
                val words = Commands.updateClip(existing.id, JSONObject().put("text", Commands.textStyle(content, fontSize, color, existing.text, fontWeight)))
                val style = Commands.textStyle("", fontSize, color, captions.optJSONObject("style"), fontWeight)
                val look = JSONObject(captions.toString()).put("style", style)
                apply(Commands.batch(listOf(words, Commands.setCaptionLook(lane.id, look))))
            } else if (existing != null) {
                apply(Commands.updateClip(existing.id, JSONObject().put("text", Commands.textStyle(content, fontSize, color, existing.text, fontWeight))))
            } else {
                // A new title goes on a text lane: the one that already holds titles, or a new one.
                val snapshot = _ui.value.view
                val textTrack = snapshot?.tracks?.firstOrNull { track ->
                    val clips = snapshot.clips.filter { it.trackId == track.id }
                    track.captions == null && clips.isNotEmpty() && clips.all { it.kind == ClipKind.Text }
                }
                val trackId = textTrack?.id ?: apply(Commands.addTrack(bottom = false)).createdId
                val view = apply(Commands.addTextClip(_ui.value.position, Commands.textStyle(content, fontSize, color, fontWeight = fontWeight), trackId = trackId))
                view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
                view
            }
        }
    }

    // -- cover --

    /** The frame under the playhead as the cover. */
    fun setCoverFrame() {
        val at = _ui.value.position
        change("封面") { apply(Commands.setCover(time = at)) }
    }

    /** A picture from the phone as the cover, copied in so the project keeps it. */
    fun setCoverPicture(uri: Uri?) {
        if (uri == null) return
        change("封面") {
            val file = withContext(Dispatchers.IO) { copyIn(uri) }
            apply(Commands.setCover(picture = file.absolutePath))
        }
    }

    /** Back to a frame early in the edit. */
    fun resetCover() {
        if (_ui.value.view?.cover == null) return
        change("封面") { apply(Commands.setCover()) }
    }

    /** A sticker from the Stickers page at the playhead, over the picture, and selected. */
    fun addSticker(card: ShapeCard, name: String) {
        change("贴纸") {
            val view = apply(Commands.addShapeClip(_ui.value.position, card.style, name))
            view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
            view
        }
    }

    /**
     * Picked files copied into the app's storage (the engine reads paths),
     * imported one by one in the order picked, then laid down as one run:
     * pictures after the last picture, sound at the playhead.
     */
    fun import(uris: List<Uri>, audio: Boolean, original: Boolean = false) {
        if (uris.isEmpty()) return
        importJob?.cancel()
        importJob = viewModelScope.launch {
            _ui.update { it.copy(importing = Importing(0, uris.size, "")) }
            var done = 0
            try {
                edits.withLock {
                    var view: ProjectView? = null
                    val ids = mutableListOf<String>()
                    for ((index, uri) in uris.withIndex()) {
                        ensureActive()
                        var file = withContext(Dispatchers.IO) { copyIn(uri) }
                        if (!audio && !original && file.length() > compressOverBytes) {
                            _ui.update { it.copy(importing = Importing(done, uris.size, "正在压缩 ${file.name}")) }
                            val small = compressVideo(file)
                            if (small != null) {
                                runCatching { file.delete() }
                                file = small
                            }
                        }
                        _ui.update { it.copy(importing = Importing(done, uris.size, file.name)) }
                        val after = api.import(path, file.absolutePath)
                        view = after
                        val id = after.createdId ?: after.media.firstOrNull { it.path == file.absolutePath || File(it.path).name == file.name }?.id
                        if (id != null) {
                            ids += id
                            done = index + 1
                        }
                        _ui.update { it.copy(importing = Importing(done, uris.size, file.name)) }
                    }
                    if (ids.isEmpty()) {
                        _ui.update { it.copy(importing = null) }
                        return@withLock
                    }
                    val start = if (audio) _ui.value.position else view?.pictureEnd ?: 0.0
                    val landed = apply(Commands.addClipsInSequence(ids, start))
                    withContext(Dispatchers.IO) { preview?.refresh() }
                    _ui.update { it.copy(view = landed, importing = null, message = "已导入 ${ids.size} 个素材") }
                }
            } catch (error: CancellationException) {
                _ui.update { it.copy(importing = null, message = "已取消，已导入 $done 个") }
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "import failed", error)
                _ui.update { it.copy(importing = null) }
                say(error.message ?: "导入未成功。")
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    /**
     * Picked pictures over the main track: each onto a new lane on top, at
     * the playhead.
     */
    fun importOverlay(uris: List<Uri>) {
        if (uris.isEmpty()) return
        change("叠加") {
            var view: ProjectView? = null
            for (uri in uris) {
                val file = withContext(Dispatchers.IO) { copyIn(uri) }
                val after = api.import(path, file.absolutePath)
                val id = after.createdId ?: after.media.firstOrNull { it.path == file.absolutePath || File(it.path).name == file.name }?.id
                    ?: continue
                val lane = apply(Commands.addTrack(bottom = false))
                val trackId = lane.createdId ?: lane.tracks.last().id
                view = apply(Commands.addClip(id, trackId, _ui.value.position, ripple = false))
                view.createdId?.let { created -> _ui.update { it.copy(selected = created) } }
            }
            view
        }
    }

    private fun copyIn(uri: Uri): File {
        val resolver = getApplication<Application>().contentResolver
        var name = "picked-${System.currentTimeMillis()}"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        // Each pick its own file: two picks of one name are two files.
        val target = File(app.mediaDir, "${System.currentTimeMillis()}-${name.replace('/', '_')}")
        val input = resolver.openInputStream(uri) ?: throw IOException("无法打开文件 $uri")
        input.use { stream -> target.outputStream().use { stream.copyTo(it, 1 shl 20) } }
        return target
    }

    // -- export --

    fun export(preset: ExportPreset) {
        val view = _ui.value.view ?: return
        pause()
        viewModelScope.launch {
            // The document on disk first: what renders is what was saved.
            try {
                api.save(path)
            } catch (error: Exception) {
                Log.w(TAG, "save before export failed", error)
            }
            exports.start(path, view.name.ifBlank { "Concat" }, view.width, view.height, preset)
                .onFailure { say(it.message ?: "导出没有启动。") }
        }
    }

    // -- lifecycle --

    fun save() {
        if (closed) return
        app.scope.launch {
            try {
                api.save(path)
            } catch (error: Exception) {
                Log.w(TAG, "save failed", error)
            }
        }
    }

    /** Back: save, close the project, let the preview go, then [done]. */
    fun close(done: () -> Unit) {
        if (closed) return done()
        closed = true
        val shown = preview
        preview = null
        viewModelScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    shown?.pause()
                    shown?.release()
                    writeCard()
                    api.close(path, save = true)
                } catch (error: Exception) {
                    Log.w(TAG, "close failed", error)
                }
            }
            done()
        }
    }

    /**
     * The projects screen's card for this project: a frame from the edit
     * (`preview.frame` to a PNG in the folder) and its length, written as
     * the editor closes.
     */
    private suspend fun writeCard() {
        val view = _ui.value.view ?: return
        val folder = File(path)
        try {
            File(folder, CARD).writeText(
                JSONObject().put("duration", view.duration).put("clips", view.clips.size)
                    .put("savedAt", System.currentTimeMillis()).toString(),
            )
        } catch (error: Exception) {
            Log.w(TAG, "no card for $path", error)
        }
        if (view.clips.isEmpty()) {
            File(folder, THUMBNAIL).delete()
            return
        }
        val tall = view.height >= view.width
        val width = if (tall) 270 else 480
        val height = (width * view.height.toDouble() / view.width.coerceAtLeast(1)).toInt()
        try {
            api.projectCover(path, File(folder, THUMBNAIL).absolutePath, width, height)
        } catch (error: Exception) {
            Log.w(TAG, "no thumbnail for $path: ${error.message}")
        }
    }

    override fun onCleared() {
        val shown = preview
        preview = null
        if (shown != null) app.scope.launch(Dispatchers.IO) { shown.release() }
    }

    fun dismissMessage() = _ui.update { it.copy(message = null) }
    private fun say(message: String) = _ui.update { it.copy(message = message) }
    private fun selectedClip() = _ui.value.view?.clip(_ui.value.selected)

    companion object {
        private const val TAG = "concat-editor"
        /** Vulkan, falling back to OpenGL ES inside the engine. */
        private const val MODE = "vulkan"
        /** The projects screen's card for a project: its frame and its facts, in its folder. */
        const val THUMBNAIL = ".concat-thumb.png"
        const val CARD = ".concat-card.json"
        /** The timeline's cover square, painted at this many pixels a side. */
        private const val COVER_SIDE = 160
    }
}
