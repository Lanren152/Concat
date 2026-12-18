// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.compose.runtime.mutableStateOf
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.Surface
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.concat.editor.api.ApiEvent
import app.concat.editor.api.AppliedEffect
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipBounds
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ClipMarker
import app.concat.editor.api.Commands
import app.concat.editor.api.EditLabels
import app.concat.editor.api.JobTracker
import app.concat.editor.api.MediaItem
import app.concat.editor.api.Peaks
import app.concat.editor.api.ProjectView
import app.concat.editor.api.ShapeCard
import app.concat.editor.api.errorMessage
import app.concat.editor.api.wasCancelled
import app.concat.editor.ConcatNative
import app.concat.editor.EditorPrefs
import app.concat.editor.concat
import app.concat.editor.engine.PreviewBridge
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.export.ExportOptions
import app.concat.editor.export.ExportPreset
import app.concat.editor.media.AudioAssist
import app.concat.editor.media.ImportRules
import app.concat.editor.media.Silence
import app.concat.editor.media.TalkCut
import app.concat.editor.media.SilenceFound
import app.concat.editor.models.sizeLabel
import app.concat.editor.presets.Preset
import app.concat.editor.models.SherpaModels
import app.concat.editor.presets.Presets
import app.concat.editor.ui.spokenSeconds
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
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
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

data class Importing(val done: Int, val total: Int, val name: String, val fraction: Float? = null)

data class EditorUi(
    val view: ProjectView? = null,
    val selected: String? = null,
    val position: Double = 0.0,
    val playing: Boolean = false,
    /** The preview draws the slower way: the phone's graphics failed under it. */
    val previewSlower: Boolean = false,
    /** Sound under a sound layer (denoise) is still being mixed: it plays untreated until the mix lands. */
    val soundMixing: Boolean = false,
    val busy: Boolean = false,
    /** The import in flight: how many are done, how many in all, the file being read. */
    val importing: Importing? = null,
    /** The clip a reverse is being written for, and how far it is (0..1). */
    val reversing: Pair<String, Float>? = null,
    /** Active voice isolation job: clipId, fetchingModel, progress 0..1. */
    val isolating: Triple<String, Boolean, Float>? = null,
    /** Active AI enhance job: clipId, fetchingModel, progress 0..1. */
    val enhancing: Triple<String, Boolean, Float>? = null,
    /** Each title's and shape's block as the engine painted it, for the transform box. */
    val bounds: Map<String, ClipBounds> = emptyMap(),
    /** The Stickers page's cards, once the engine has said them. */
    val stickers: List<ShapeCard> = emptyList(),
    /** Non-null if `shapes.list` failed, so StickersPanel can show a retry button. */
    val stickersError: String? = null,
    /** The cover the project names, painted; none while it names none (the timeline shows its first frame). */
    val cover: Bitmap? = null,
)

/** The denoise package an older project may carry; DeepFilterNet3 answers for all of them. */
private val DENOISE_IDS = setOf("concat.denoise", "concat.denoise-general", "concat.denoise-noisy")

/** The voice-change filters the 音色 row owns; anything else in the chain is left alone. */
private val VOICE_IDS = setOf("concat.chipmunk", "concat.deep", "concat.robot", "concat.telephone", "concat.radio", "concat.pitch")

private val VOICE_NAMES = mapOf(
    "concat.chipmunk" to "花栗鼠",
    "concat.deep" to "低沉",
    "concat.robot" to "机器人",
    "concat.telephone" to "电话",
    "concat.radio" to "广播",
    "concat.pitch" to "变调",
)

/** What the preview answers at a tick: where it is, whether it plays, how it draws, whether a mix is still coming. */
private data class Tick(val at: Double, val playing: Boolean, val slower: Boolean, val mixing: Boolean)

/** A seek for the preview, marked with the play-turn it was asked in (see [EditorViewModel.seekEpoch]). */
private data class SeekReq(val seconds: Double, val epoch: Long)

/**
 * The timeline as the editor shows it: global sound layers (denoise) are
 * settings over the whole mix, so their lanes are not tracks and are left
 * out of the list and the picture. The engine still holds them.
 */
internal fun ProjectView.withoutSoundLayers(): ProjectView {
    val hidden = clips.groupBy { it.trackId }
        .filterValues { lane -> lane.isNotEmpty() && lane.all { it.kind == ClipKind.SoundLayer } }
        .keys
    if (hidden.isEmpty()) return this
    return copy(tracks = tracks.filter { it.id !in hidden }, clips = clips.filter { it.trackId !in hidden })
}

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
    val highRam: Boolean = SherpaModels.isHighRamDevice(application)

    @Volatile private var preview: PreviewBridge? = null
    /** The surface waiting for the preview, when it came first. */
    private var pending: Triple<Surface, Int, Int>? = null
    private val edits = Mutex()
    private val toastHandler = Handler(Looper.getMainLooper())
    private var shownToast: Toast? = null
    /** Play and pause run one at a time, so a quick double tap cannot interleave. */
    private val transport = Mutex()
    /** The pending write: a change starts it, a pause in the edits lets it land. */
    private var saveJob: Job? = null
    private var dirtySince = 0L
    private var lastAutoSave = 0L
    private var autoSaveFailures = 0
    /**
     * Where the playhead is, read by the timeline's draw: a tick redraws the
     * playhead and the picture strip, not the whole screen.
     */
    val playhead = mutableStateOf(0.0)
    /** Messages for the screen reader, said in the app so no toast shows. */
    private val _announcements = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val announcements: SharedFlow<String> = _announcements
    /** Where the last play began on the timeline, for "从 X 播放到 Y". */
    @Volatile private var playStartedAt = 0.0
    /** The last play or pause asked for, until the engine agrees or gives up. */
    @Volatile private var wantedPlay: Boolean? = null
    private var wantedAt = 0L
    /** The engine has agreed with the latest tap at least once. */
    @Volatile private var seenPlay = false
    /** When a play was last asked for, and whether the stop after it was already answered. */
    private var playAskedAt = 0L
    private var resumedAfterStop = false
    private var uiPositionAt = 0L
    private val seeks = Channel<SeekReq>(Channel.CONFLATED)
    /**
     * Bumped under [transport] every time playback starts. A seek asked for
     * before the tap was drawn for a playhead the tap has left behind; one
     * that lands after the engine started pulls playback to the old place
     * (0.2.86 log: play at 68.42, a seek from the drag before it drew 71.96).
     */
    @Volatile private var seekEpoch = 0L
    /** When a seek last went out, and the one that waits for the drag to rest. */
    private var lastSeekAt = 0L
    private var seekTrail: Job? = null
    @Volatile private var scrubbedAt = 0L
    @Volatile private var transportAt = 0L
    /** Sound failures already spoken about; the engine's count only grows. */
    @Volatile private var seenAudioTrouble = 0L
    /** Media keys reach the preview through this: TalkBack's play/pause gesture and headset buttons. */
    private val mediaSession = MediaSession(getApplication(), "Concat,preview").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = setPlaying(true, announce = true)
            override fun onPause() = setPlaying(false, announce = true)
            override fun onStop() = setPlaying(false)
            override fun onSeekTo(pos: Long) = scrubTo(pos / 1000.0)
        })
    }
    private var lastPublished = ""
    /**
     * The phone's media focus. Asking for it keeps other players from
     * quieting the preview, and losing it (a call, a voice message) stops
     * playback instead of playing into a shut door.
     */
    private val audioManager by lazy {
        getApplication<Application>().getSystemService(AudioManager::class.java)
    }
    private var focusRequest: android.media.AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        note("audio focus change $change")
        when (change) {
            // A duck keeps playing, quieter; permanent loss or a real transient
            // interruption (a phone call, WeChat voice message, alarm) pauses
            // playback instead of talking over it.
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> if (_ui.value.playing) setPlaying(false)
            else -> Unit
        }
    }

    private fun requestAudioFocus() {
        runCatching {
            val attributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val request = focusRequest ?: android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
                .also { focusRequest = it }
            audioManager?.requestAudioFocus(request)
        }
    }

    private fun abandonAudioFocus() {
        runCatching { focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) } }
    }
    /** The edit's end, for the view it was counted on: the loop check runs every tick. */
    private var mainEndView: ProjectView? = null
    private var mainEnd = 0.0
    private var closed = false
    private var manualAspect = false
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val view = api.open(path)
                _ui.update { it.copy(view = view) }
                ensureProxiesIfEnabled()
                val made = withContext(Dispatchers.IO) { api.engine.preview(path) }
                preview = made
                // The transport is the app's one: failures from the last
                // project must not be announced again in this one.
                seenAudioTrouble = runCatching { made.audioTrouble() }.getOrDefault(0L)
                pending?.let { (surface, width, height) -> made.attachSurface(surface, width, height, MODE) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "could not open $path", error)
                say(error.message ?: "项目无法打开。")
            }
        }
        // The painted blocks of the titles and shapes, only when canvas size
        // or text/shape content changes (P-03: skip unrelated video/audio edits).
        viewModelScope.launch {
            ui.map { st ->
                val v = st.view ?: return@map null
                Triple(
                    v.width,
                    v.height,
                    v.clips
                        .filter { it.kind == ClipKind.Text || it.kind == ClipKind.Shape }
                        .map { listOf(it.id, it.kind.name, it.name, it.text?.toString()) },
                )
            }.distinctUntilChanged().collectLatest { key ->
                if (key == null) return@collectLatest
                if (key.third.isEmpty()) {
                    _ui.update { if (it.bounds.isEmpty()) it else it.copy(bounds = emptyMap()) }
                    return@collectLatest
                }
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
        reloadStickers()
        // Scrubs, the latest one only: a drag sends far more than a frame can
        // show. Each seek answers to the transport lock and carries the
        // play-turn it was asked in: one asked for before a tap on play is
        // stale and dropped, and no seek lands in the middle of the engine
        // being started or stopped.
        viewModelScope.launch(Dispatchers.IO) {
            for (request in seeks) {
                transport.withLock {
                    if (request.epoch == seekEpoch) preview?.seek(request.seconds)
                }
            }
        }
        // The playhead, from the engine's clock while it plays.
        viewModelScope.launch {
            while (true) {
                val shown = preview
                val currentlyPlaying = _ui.value.playing
                if (shown != null && currentlyPlaying) {
                    // Sound the engine could not read is otherwise silence
                    // with no reason: say it once per failure. Only check
                    // while playing to avoid idle JNI churn (P-06).
                    val (trouble, said) = withContext(Dispatchers.IO) {
                        val count = runCatching { shown.audioTrouble() }.getOrDefault(0L)
                        val text = if (count > seenAudioTrouble) {
                            runCatching { shown.audioTroubleText() }.getOrDefault("")
                        } else {
                            ""
                        }
                        count to text
                    }
                    if (trouble > seenAudioTrouble) {
                        seenAudioTrouble = trouble
                        Log.w(TAG, "sound trouble: $said")
                        val what = if (said.startsWith("audio decode failed")) {
                            "有一段音频没能读出来。"
                        } else {
                            "声音输出出了问题。"
                        }
                        say("声音出了问题：$what")
                    }
                }
                if (shown != null && SystemClock.uptimeMillis() - scrubbedAt > 300) {
                    val (at, playing, slower, mixing) = withContext(Dispatchers.IO) {
                        Tick(shown.position(), shown.isPlaying(), shown.slower(), shown.soundMixing())
                    }
                    playhead.value = at
                    val now = SystemClock.uptimeMillis()
                    val loopAt = editEnd()
                    if (playing && loopAt > 0.05 && at >= loopAt - 0.03) {
                        note("end reached at $at of $loopAt")
                        withContext(Dispatchers.IO) { shown.pause() }
                        playhead.value = loopAt
                        uiPositionAt = now
                        wantedPlay = null
                        _ui.update {
                            it.copy(position = loopAt, playing = false, previewSlower = slower, soundMixing = mixing)
                        }
                        say(
                            if (playStartedAt < loopAt - 0.05) "已到结尾，从 ${spokenSeconds(playStartedAt)} 到 ${spokenSeconds(loopAt)}"
                            else "已到结尾，${spokenSeconds(loopAt)}",
                        )
                    } else {
                        if (wantedPlay == true && playing) seenPlay = true
                        if (wantedPlay == true && seenPlay && !playing &&
                            now - playAskedAt < 2500 && at < loopAt - 0.2
                        ) {
                            if (!resumedAfterStop) {
                                resumedAfterStop = true
                                note("engine stopped ${now - playAskedAt}ms after play at $at of $loopAt; resuming once")
                                withContext(Dispatchers.IO) {
                                    runCatching { shown.refresh() }
                                    runCatching { shown.play() }
                                }
                                wantedAt = now
                                uiPositionAt = now
                                _ui.update { it.copy(playing = true) }
                                publishPlayback()
                            } else {
                                note("engine stopped again ${now - playAskedAt}ms after play at $at of $loopAt")
                                say("播放又停了，位置 ${spokenSeconds(at)}，全长 ${spokenSeconds(loopAt)}。")
                                wantedPlay = null
                                seenPlay = false
                                _ui.update { it.copy(position = at, playing = false) }
                                publishPlayback()
                            }
                        }
                        val agreeing = wantedPlay == null || wantedPlay == playing || seenPlay || now - wantedAt > 800
                        if (agreeing) wantedPlay = null
                        val shownPlaying = if (agreeing) playing else _ui.value.playing
                        // P-01: Do not push high-frequency `position` into `_ui` during playback;
                        // only push state changes (playing/slower/mixing) so EditorScreen stays 0-recomposition.
                        val currentUi = _ui.value
                        if (shownPlaying != currentUi.playing || slower != currentUi.previewSlower || mixing != currentUi.soundMixing) {
                            uiPositionAt = now
                            _ui.update {
                                it.copy(
                                    position = if (!shownPlaying) at else it.position,
                                    playing = shownPlaying,
                                    previewSlower = slower,
                                    soundMixing = mixing,
                                )
                            }
                        }
                    }
                    publishPlayback()
                }
                val st = _ui.value
                delay(if (st.playing) 33L else if (st.soundMixing) 250L else 500L)
            }
        }
    }

    // -- the preview's surface, from the SurfaceHolder callbacks (main thread) --

    fun surfaceChanged(surface: Surface, width: Int, height: Int) {
        pending = Triple(surface, width, height)
        preview?.attachSurface(surface, width, height, MODE)
        // While the preview is on screen its media keys are ours.
        mediaSession.isActive = true
        publishPlayback()
    }

    fun surfaceDestroyed() {
        pending = null
        mediaSession.isActive = false
        // Must return only once nothing draws on it.
        preview?.detachSurface()
    }

    // -- transport --

    fun togglePlay() = setPlaying(!_ui.value.playing, announce = true)

    fun pause() = setPlaying(false)

    /** Plays or pauses without TalkBack announcements (used during voiceover and TalkCut audition). */
    fun setPlayingSilent(playing: Boolean) = setPlaying(playing, announce = false)

    /**
     * Whether the phone would play the preview into silence: the media
     * stream muted, or its volume at zero. Screen readers that quiet media
     * while they talk can leave it that way.
     */
    private fun mediaVolumeIsZero(): Boolean = runCatching {
        val audio = getApplication<Application>().getSystemService(AudioManager::class.java)
        audio != null &&
            (audio.isStreamMute(AudioManager.STREAM_MUSIC) ||
                audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
    }.getOrDefault(false)

    /** Play or pause, answering at once; the engine catches up in order. */
    private fun setPlaying(target: Boolean, announce: Boolean = false) {
        if (preview == null) {
            note("play $target ignored: the preview is not open")
            return
        }
        note("play $target (announce=$announce)")
        transportAt = SystemClock.uptimeMillis()
        wantedPlay = target
        wantedAt = transportAt
        seenPlay = false
        if (target) {
            playAskedAt = transportAt
            resumedAfterStop = false
        }
        _ui.update { it.copy(playing = target) }
        if (target) requestAudioFocus() else abandonAudioFocus()
        publishPlayback()
        viewModelScope.launch(Dispatchers.IO) {
            transport.withLock {
                val shown = preview ?: return@withLock
                // Bump seekEpoch on both play and pause so a stale seek queued
                // before the tap cannot drag the paused or just-started frame away.
                seekEpoch++
                if (target) {
                    // Play at the end of the edit starts from the top.
                    val end = editEnd()
                    val at = playhead.value
                    if (end > 0.05 && at >= end - 0.05) {
                        runCatching { shown.seek(0.0) }
                        playhead.value = 0.0
                        _ui.update { it.copy(position = 0.0) }
                    } else {
                        // Start where the playhead is on screen: the engine can
                        // lag behind it (a seek just dropped as stale, or a
                        // drag outran the seek throttle), and starting from
                        // the engine's older place makes the picture jump the
                        // moment playback begins.
                        val here = runCatching { shown.position() }.getOrDefault(at)
                        if (kotlin.math.abs(here - at) > 0.05) {
                            note("play starts at $at, preview was at $here")
                            runCatching { shown.seek(at) }
                        }
                    }
                    playStartedAt = playhead.value
                }
                runCatching { if (target) shown.play() else shown.pause() }
                    .onSuccess {
                        note("engine ${if (target) "playing" else "paused"}")
                        if (announce) {
                            if (target) {
                                // The engine can be playing perfectly into a
                                // phone whose media stream is muted or at
                                // zero; say that, or the sound looks lost.
                                val quiet = mediaVolumeIsZero()
                                val start = playStartedAt
                                val end = editEnd()
                                val range = if (end - start > 0.05) {
                                    "从 ${spokenSeconds(start)} 播放到 ${spokenSeconds(end)}"
                                } else {
                                    "从 ${spokenSeconds(start)} 播放"
                                }
                                say(if (quiet) "$range，手机媒体音量是零，按音量键调大" else range)
                            } else {
                                // The engine stops a frame or two after the tap:
                                // speak where it actually stopped, not where it was.
                                val at = runCatching { shown.position() }.getOrDefault(playhead.value)
                                playhead.value = at
                                _ui.update { it.copy(position = at) }
                                val from = playStartedAt
                                say(
                                    if (from <= at - 0.05) "已暂停，从 ${spokenSeconds(from)} 到 ${spokenSeconds(at)}"
                                    else "已暂停，${spokenSeconds(at)}",
                                )
                            }
                        }
                    }
                    .onFailure { error ->
                        // A refused play must not leave the button lying.
                        Log.w(TAG, "preview ${if (target) "play" else "pause"} failed", error)
                        note("engine ${if (target) "play" else "pause"} failed: ${error.message}")
                        wantedPlay = null
                        _ui.update { it.copy(playing = !target) }
                        publishPlayback()
                    }
            }
        }
    }

    /** Tells media controllers, TalkBack's media gesture among them, what the preview is doing. */
    private fun publishPlayback() {
        val ui = _ui.value
        val position = playhead.value
        // Whole seconds: the controller extrapolates between reports, so a
        // binder call a tick would be waste.
        val key = "${ui.playing}:${position.toInt()}"
        if (key == lastPublished) return
        lastPublished = key
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (ui.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    (position * 1000).toLong(),
                    if (ui.playing) 1f else 0f,
                )
                .build(),
        )
    }

    /** Where the edit ends: every lane but the hidden treatments. The preview plays to here. */
    private fun editEnd(): Double {
        val view = _ui.value.view ?: return 0.0
        if (view !== mainEndView) {
            mainEnd = view.clips
                .filter { it.kind != ClipKind.SoundLayer }
                .maxOfOrNull { it.end } ?: 0.0
            mainEndView = view
        }
        return mainEnd
    }

    /** Moves the playhead to [seconds] at once, the frame as soon as the engine can. */
    fun scrubTo(seconds: Double) = scrubTo(seconds, live = true)

    /**
     * A scrub moves the playhead and seeks the preview; playback, when it is
     * running, goes on from the new place. Moving the playhead never stops
     * the sound: up to 0.2.86 a drag during playback paused it, and anyone
     * dragging while listening read that as the video stopping by itself.
     *
     * [live] is a finger on the timeline, or a deliberate seek. The tail of a
     * fling is not live: it lands right after a tap on play, and the tap
     * outranks it (0.2.84 log: play true, a fling scrub 4ms later).
     */
    fun scrubTo(seconds: Double, live: Boolean, pauseIfPlaying: Boolean = false) {
        if (!live && _ui.value.playing) return
        if (live && pauseIfPlaying && _ui.value.playing) {
            setPlaying(false, announce = false)
        }
        val duration = _ui.value.view?.duration ?: 0.0
        val at = seconds.coerceIn(0.0, duration)
        scrubbedAt = SystemClock.uptimeMillis()
        playhead.value = at
        uiPositionAt = SystemClock.uptimeMillis()
        // P-01: Timeline, Transport, PreviewOverlay and AccessibleTimeline read [playhead]
        // directly; avoid pushing `_ui.position` per scrub frame so the editor scaffold does not recompose.
        val now = SystemClock.uptimeMillis()
        val epoch = seekEpoch
        if (now - lastSeekAt >= 150) {
            lastSeekAt = now
            seeks.trySend(SeekReq(at, epoch))
        }
        seekTrail?.cancel()
        seekTrail = viewModelScope.launch {
            delay(110)
            lastSeekAt = SystemClock.uptimeMillis()
            seeks.trySend(SeekReq(playhead.value, epoch))
        }
    }

    /**
     * Shows a preview frame at [seconds] without moving the timeline playhead
     * (used while dragging a trim handle so the timeline stays steady under the finger).
     * Pass `null` when the drag ends without a commit to restore the playhead frame.
     */
    fun previewFrame(seconds: Double?) {
        if (seconds == null) {
            seekTrail?.cancel()
            seeks.trySend(SeekReq(playhead.value, seekEpoch))
            return
        }
        if (_ui.value.playing) setPlaying(false, announce = false)
        val duration = _ui.value.view?.duration ?: 0.0
        val at = seconds.coerceIn(0.0, duration)
        val now = SystemClock.uptimeMillis()
        val epoch = seekEpoch
        if (now - lastSeekAt >= 120) {
            lastSeekAt = now
            seeks.trySend(SeekReq(at, epoch))
        }
        seekTrail?.cancel()
        seekTrail = viewModelScope.launch {
            delay(90)
            lastSeekAt = SystemClock.uptimeMillis()
            seeks.trySend(SeekReq(at, epoch))
        }
    }

    /** Picks a clip without moving the playhead or timeline viewport. */
    fun select(clipId: String?) {
        _ui.update { it.copy(selected = clipId) }
    }

    // -- edits --

    /** Redraws the preview where it stands, after masks it reads arrived. */
    fun refreshPreview() {
        viewModelScope.launch {
            // A refresh that fails must not take the screen with it; the
            // next seek redraws anyway.
            runCatching { withContext(Dispatchers.IO) { preview?.refresh() } }
            seeks.trySend(SeekReq(playhead.value, seekEpoch))
        }
    }

    private fun change(
        label: String,
        seekTo: Double? = null,
        pauseAfter: Boolean = false,
        onResult: ((Boolean) -> Unit)? = null,
        body: suspend () -> ProjectView?,
    ) {
        viewModelScope.launch {
            var succeeded = false
            edits.withLock {
                _ui.update { it.copy(busy = true) }
                try {
                    val view = body()
                    if (view != null) {
                        val prevAt = playhead.value
                        val at = (seekTo ?: prevAt).coerceIn(0.0, view.duration)
                        // The reply carries the new document: show it at once,
                        // and let the preview catch up behind it. Reading the
                        // edit through the API already happened, so nothing
                        // on screen waits for the refresh to finish.
                        _ui.update { ui ->
                            ui.copy(
                                view = view,
                                selected = ui.selected?.takeIf { view.clip(it) != null },
                                position = at,
                            )
                        }
                        // The playhead follows the screen's copy, so a tap on
                        // play before the next tick starts from here.
                        playhead.value = at
                        withContext(Dispatchers.IO) { preview?.refresh() }
                        scheduleAutoSave()
                        if (seekTo != null || abs(at - prevAt) > 1e-3) {
                            scrubbedAt = SystemClock.uptimeMillis()
                            seeks.trySend(SeekReq(at, seekEpoch))
                        }
                        // The switch in Settings: moving a clip can stop the
                        // sound where it stands instead of playing on.
                        if (pauseAfter && _ui.value.playing && !EditorPrefs.continuePlayAfterMove(getApplication<Application>())) {
                            setPlaying(false)
                        }
                        succeeded = true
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
            onResult?.invoke(succeeded)
        }
    }

    private suspend fun apply(command: JSONObject) = api.apply(path, command)

    /**
     * An edit another screen's model makes (captions placed, a file read
     * aloud): run in turn with every other edit, its reply shown and the
     * preview refreshed, as [change] does.
     */
    fun edit(label: String, body: suspend () -> ProjectView?) = change(label, body = body)

    /** Applies a cutout, then starts its analysis once the edit is in the document. */
    fun setCutout(clipId: String, cutout: JSONObject?, force: Boolean = false, onJob: (Result<String?>) -> Unit) {
        change("抠像") {
            val view = api.apply(path, Commands.setClipCutout(clipId, cutout))
            // Only this clip's media: a re-analysis must not clear the masks
            // the other clips already have.
            val media = _ui.value.view?.let { shown -> shown.clip(clipId)?.let(shown::mediaOf) }?.path
            onJob(if (cutout == null) Result.success(null) else runCatching { api.cutoutAnalyse(path, force, media) })
            view
        }
    }

    /**
     * A cutout's look changed (the edge's softness, a brush stroke): the
     * masks stay, only the drawing changes, so no analysis runs.
     */
    fun updateCutout(clipId: String, cutout: JSONObject) {
        change("抠像") { apply(Commands.setClipCutout(clipId, cutout)) }
    }

    /** One edge softness across the scoped clips that already have a cutout, one undo. */
    fun setCutoutFeather(clipIds: List<String>, feather: Double) {
        val view = _ui.value.view ?: return
        val commands = clipIds.mapNotNull { id ->
            view.clip(id)?.cutout?.let { current ->
                Commands.setClipCutout(id, JSONObject(current.toString()).put("feather", feather))
            }
        }
        if (commands.isEmpty()) return
        change("边缘羽化") { apply(if (commands.size == 1) commands[0] else Commands.batch(commands)) }
    }

    /**
     * Writes a cutout, then reads the regions under its smart strokes in
     * the same turn: the job must see the strokes, so it cannot race the
     * write. `seedOnly` reads just each stroke's own frame, which is what
     * the brush dialog wants after every stroke; the whole run is left to
     * the asking that follows "完成".
     */
    fun applyCutoutAndRead(
        cutout: JSONObject,
        clipId: String,
        media: String?,
        seedOnly: Boolean = false,
        onJob: (String) -> Unit,
    ) {
        edit("画笔修正") {
            val view = apply(Commands.setClipCutout(clipId, cutout))
            onJob(api.cutoutBrush(path, media, seedOnly))
            view
        }
    }

    /** `cutout.mask`: the cutout's mask at [at] seconds of the source, as PNG bytes. */
    suspend fun cutoutMaskPng(clipId: String, at: Double): ByteArray = api.cutoutMask(path, clipId, at)

    /**
     * Reads the regions under the document's smart strokes without
     * writing anything: the seed-only ask after a stroke has just been
     * written, and the whole run when the brush dialog is done. `after`
     * names a job to let finish first: the engine runs one brush reading
     * at a time.
     */
    fun readCutoutRegions(
        media: String?,
        seedOnly: Boolean = false,
        after: String? = null,
        onJob: (String) -> Unit,
    ) {
        viewModelScope.launch {
            if (after != null) {
                var waited = 0
                while (waited < 300) {
                    val state = runCatching { api.jobState(after) }.getOrDefault("done")
                    if (state != "running") break
                    delay(400)
                    waited++
                }
            }
            edit("画笔修正") {
                onJob(api.cutoutBrush(path, media, seedOnly))
                null
            }
        }
    }

    /** How a job stands: "running", "done", "cancelled" or "failed". */
    suspend fun jobState(job: String): String = api.jobState(job)

    /** One brush stroke correcting [clipId]'s cutout; points and size are shares of the source picture. */
    fun addCutoutStroke(
        clipId: String,
        tool: String,
        size: Double,
        points: List<Pair<Double, Double>>,
        at: Double?,
    ) {
        if (points.isEmpty()) return
        change("画笔修正") { apply(Commands.addCutoutStroke(clipId, tool, size, points, at)) }
    }

    /**
     * A clip dragged to [start] on [target]: `moveClips`, or onto a new lane
     * `moveClipsToNewTrack`, which makes the lane and moves the clip in one
     * undo step. The main lane stays packed: a picture dragged along it keeps
     * its slot between its neighbours, a picture dropped onto it goes to the
     * nearest cut and what follows there moves right to make room, and a
     * picture leaving it closes the gap behind. All one undo step.
     */
    fun move(clipId: String, start: Double, target: LaneTarget) {
        val view = _ui.value.view
        val clip = view?.clip(clipId) ?: return
        if (!laneAllows(view, clip, target)) return
        var at = start.coerceAtLeast(0.0)
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
        val picture = clip.kind == ClipKind.Video || clip.kind == ClipKind.Image
        val onMain = picture && mainId != null && clip.trackId == mainId
        val toMain = target is LaneTarget.Existing && mainId != null && target.trackId == mainId
        // Ripple moves every clip after the cut on the lane; an older
        // project's sound there must not be dragged along.
        val soundOnMain = mainId != null && view.clips.any {
            it.trackId == mainId && it.kind == ClipKind.Audio
        }
        var ripple = false
        if (mainId != null) {
            if (toMain) {
                if (onMain) {
                    val free = mainFreeStart(view, clip, at)
                    if (abs(free - at) > 1e-4) say("主轨上的片段必须紧挨着；要调顺序可用「换前一个 / 换后一个」，或先移到画中画。")
                    at = free
                } else if (picture) {
                    ripple = true
                    at = mainInsertStart(view, at, clip.id)
                }
            } else if (onMain) {
                ripple = !soundOnMain
            }
        }
        if (target is LaneTarget.Existing && target.trackId == clip.trackId && abs(at - clip.start) <= 1e-4) return
        change("移动", pauseAfter = true) {
            when (target) {
                is LaneTarget.Existing -> apply(Commands.moveClips(listOf(Triple(clipId, at, target.trackId)), ripple = ripple))
                LaneTarget.NewTop -> apply(Commands.moveClipsToNewTrack(listOf(clipId to at), bottom = false, ripple = ripple))
            }
        }
    }

    /**
     * Whether a clip may land where it is dragged: sound stays on sound
     * lanes above the pictures, a picture away from sound-only lanes, and
     * a caption on its own lane. Says why when it may not.
     */
    private fun laneAllows(view: ProjectView, clip: Clip, target: LaneTarget): Boolean {
        val caption = view.tracks.firstOrNull { it.id == clip.trackId }?.captions != null
        val sound = clip.kind == ClipKind.Audio
        when (target) {
            LaneTarget.NewTop -> {
                if (caption) {
                    say("字幕不能拖出字幕轨。")
                    return false
                }
                return true
            }
            is LaneTarget.Existing -> {
                // Along its own lane a clip only moves in time: no type
                // rule applies, and an old project's sound can still be
                // nudged without being lifted out first.
                if (target.trackId == clip.trackId) return true
                val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
                val mainIndex = view.tracks.indexOfFirst { it.id == mainId }
                val index = view.tracks.indexOfFirst { it.id == target.trackId }
                val lane = view.clips.filter { it.trackId == target.trackId }
                val laneCaptions = view.tracks.firstOrNull { it.id == target.trackId }?.captions != null
                val laneSound = lane.any { it.kind == ClipKind.Audio }
                val lanePicture = lane.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image }
                if (caption && !laneCaptions) {
                    say("字幕不能拖出字幕轨。")
                    return false
                }
                if (!caption && laneCaptions) {
                    say("这条轨只放字幕。")
                    return false
                }
                if (sound && (index < 0 || (mainIndex >= 0 && index <= mainIndex))) {
                    say("音频只能放在画面之上的音频轨。")
                    return false
                }
                if (sound && lanePicture) {
                    say("音频不能放到画面轨上。")
                    return false
                }
                if (!sound && laneSound && !lanePicture) {
                    say("画面不能放到纯音频轨上。")
                    return false
                }
                return true
            }
        }
    }

    /**
     * One end of a clip dragged by [delta] seconds: `trimClip`. On the main
     * lane the trim ripples — the clip keeps its start, and what starts at
     * or after its old end moves by the same amount, so a split clip can be
     * lengthened from its own source spare without shortening or covering
     * the clip beside it. Elsewhere the trim stops at the neighbour.
     */
    fun trim(clipId: String, edge: String, delta: Double) {
        change("裁剪") {
            val view = _ui.value.view ?: return@change null
            val clip = view.clip(clipId) ?: return@change null
            val plan = MainTrim.plan(view, clip, edge)
            val step = plan.steps(clip, edge, delta).firstOrNull() ?: return@change null
            apply(Commands.trimClip(step.clipId, step.edge, step.delta, ripple = plan.ripple))
        }
    }

    /**
     * F-W4: One-tap cut left/right of the playhead on the selected clip.
     * On the main lane the lane ripples closed; elsewhere neighbors stay put.
     */
    fun trimToPlayhead(side: String) {
        val view = _ui.value.view ?: return
        val clip = selectedClip() ?: return say("请先选中一个片段。")
        val at = playhead.value
        val edgeMargin = maxOf(MIN_CLIP_LENGTH, 1.0 / view.fps)
        if (at <= clip.start + edgeMargin || at >= clip.end - edgeMargin) {
            return say("把播放位置移到片段内部再操作。")
        }
        val edge = if (side == "left") "start" else "end"
        val delta = if (side == "left") at - clip.start else -(clip.end - at)
        val plan = MainTrim.plan(view, clip, edge)
        val step = plan.steps(clip, edge, delta).firstOrNull() ?: return say("无法裁剪到当前位置。")
        val cutSeconds = kotlin.math.abs(step.delta)
        val seekTo = if (side == "left" && plan.ripple) clip.start else at
        val label = if (side == "left") "删左侧" else "删右侧"
        change(label, seekTo = seekTo) {
            apply(Commands.trimClip(step.clipId, step.edge, step.delta, ripple = plan.ripple)).also {
                say(if (side == "left") "已剪掉左侧 %.1f 秒。".format(cutSeconds) else "已剪掉右侧 %.1f 秒。".format(cutSeconds))
            }
        }
    }

    /**
     * Puts a run of sound files into the bin and onto a sound lane under
     * [label] in one engine request: the engine picks (or makes) the lane,
     * never ripples and names the clips, and one undo takes the whole
     * placement and its files back.
     */
    private suspend fun placeAudio(files: List<String>, at: Double, label: String?): ProjectView =
        api.placeSoundFiles(path, files, at, label)

    /** A sound file (read aloud, recorded) into the bin and onto the timeline at [at]. */
    fun placeSound(file: String, at: Double, label: String) {
        change(label) {
            val landed = placeAudio(listOf(file), at, label)
            landed.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
            landed
        }
    }

    /** Sound made in the app itself (a voice): written beside the picks, then placed; answers its seconds. */
    fun placeSoundBytes(bytes: ByteArray, extension: String, at: Double, label: String, stem: String = "cloud"): Double {
        val file = File(app.mediaDir, "${System.currentTimeMillis()}-$stem.$extension")
        file.writeBytes(bytes)
        placeSound(file.absolutePath, at, label)
        return soundSeconds(file)
    }

    private fun soundSeconds(file: File): Double = runCatching {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDouble()?.div(1000.0) ?: 0.0
        } finally {
            retriever.release()
        }
    }.getOrDefault(0.0)

    /** The sound last read aloud for a title, if any. */
    fun speechLink(textId: String): SpeechLinks.Link? = SpeechLinks.get(app, path, textId)

    /**
     * Reads [file] aloud for a title: the sound it already has is replaced
     * in place, or a new one is laid at the title's start. Either way the
     * title and the sound stay linked, so the next voice replaces this one.
     */
    fun placeSpeechForText(textId: String, file: File, source: String, voice: String, words: String): Double {
        val seconds = soundSeconds(file)
        val textClip = _ui.value.view?.clip(textId)
        val keyedSound = _ui.value.view?.clip(textId.removePrefix("audio:").takeIf { textId.startsWith("audio:") })
        val existing = speechLink(textId)?.audioId?.let { _ui.value.view?.clip(it) } ?: keyedSound
        if (existing != null) {
            SpeechLinks.put(app, path, textId, SpeechLinks.Link(existing.id, source, voice, words))
            change("朗读") {
                val delta = seconds - existing.duration
                val commands = buildList {
                    add(Commands.replaceClipMedia(existing.id, file.absolutePath, seconds))
                    if (kotlin.math.abs(delta) > 0.02) add(Commands.trimClip(existing.id, "end", delta, ripple = false))
                }
                apply(Commands.batch(commands))
            }
        } else {
            val start = textClip?.start ?: playhead.value
            change("朗读") {
                val landed = placeAudio(listOf(file.absolutePath), start, "朗读")
                landed.createdId?.let { audioId ->
                    SpeechLinks.put(app, path, textId, SpeechLinks.Link(audioId, source, voice, words))
                }
                landed
            }
        }
        return seconds
    }

    /** Sound made in the speech sheet for a title, written beside the picks and then placed or swapped in. */
    fun placeSpeechBytes(textId: String, bytes: ByteArray, extension: String, stem: String, source: String, voice: String, words: String): Double {
        val file = File(app.mediaDir, "${System.currentTimeMillis()}-$stem.$extension")
        file.writeBytes(bytes)
        return placeSpeechForText(textId, file, source, voice, words)
    }

    /** The link a sound on the timeline was made under, found from the sound itself. */
    fun speechLinkOfSound(audioId: String): Pair<String, SpeechLinks.Link>? =
        SpeechLinks.byAudio(app, path, audioId)

    /** Whether speech made for [key] would replace a sound already there. */
    fun speechWillReplace(key: String): Boolean {
        val view = _ui.value.view ?: return false
        if (speechLink(key)?.audioId?.let { view.clip(it) } != null) return true
        return key.startsWith("audio:") && view.clip(key.removePrefix("audio:")) != null
    }

    /**
     * The same, with a fallback for sounds made before links were kept:
     * the speech sheet names its clips, so a name is enough to offer
     * another voice, and the first one sets the link.
     */
    fun speechForSound(clip: Clip): Pair<String, SpeechLinks.Link>? =
        speechLinkOfSound(clip.id)
            ?: if (clip.name in SPEECH_CLIP_NAMES) clip.id.let { "audio:$it" to SpeechLinks.Link(it, "", "", "") } else null

    /** The same words as [placeSpeechFree], from bytes a voice engine returned. */
    fun placeSpeechFree(bytes: ByteArray, extension: String, at: Double, source: String, voice: String, words: String, stem: String = "speech"): Double {
        val file = File(app.mediaDir, "${System.currentTimeMillis()}-$stem.$extension")
        file.writeBytes(bytes)
        return placeSpeechFree(file, at, source, voice, words)
    }

    /**
     * Speech made from free text: placed, and linked under the sound's own
     * id, so the sound panel can find it later and another voice replaces
     * it in place.
     */
    fun placeSpeechFree(file: File, at: Double, source: String, voice: String, words: String): Double {
        val seconds = soundSeconds(file)
        change("朗读") {
            val landed = placeAudio(listOf(file.absolutePath), at, "朗读")
            landed.createdId?.let { audioId ->
                SpeechLinks.put(app, path, "audio:$audioId", SpeechLinks.Link(audioId, source, voice, words))
            }
            landed
        }
        return seconds
    }

    // -- effects, filters, transitions --

    /**
     * A package from the catalogue onto the selected clip: an effect or a
     * filter at the end of its picture chain (`updateClip` with the whole
     * `videoEffects`), a sound effect at the end of its sound chain
     * (`filters`). A transition is a clip of its own, centred on the cut
     * into the selected clip, or at the playhead with nothing selected.
     */
    fun applyPackage(
        kind: String,
        packageId: String,
        name: String,
        scope: ApplyScope = ApplyScope.Clip,
        replaceFilterIds: Set<String> = emptySet(),
    ) {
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
            val at = clip?.start ?: playhead.value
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
        val targets = scopedClips(scope, clip.id, sound = kind == "audio")
        val commands = targets.mapNotNull { target ->
            val links = if (kind == "audio") target.filters else target.videoEffects
            // Tapping a package already on the clip must not stack a second copy.
            if (links.any { it.id == packageId }) return@mapNotNull null
            val kept = if (kind == "filter" && replaceFilterIds.isNotEmpty()) {
                links.filter { it.id !in replaceFilterIds }
            } else {
                links
            }
            Commands.setChain(target.id, field, kept.map { it.raw } + AppliedEffect.fresh(packageId))
        }
        if (commands.isEmpty()) {
            return say(if (scope == ApplyScope.Clip) "这个效果已经加过了。" else "这些片段都已经有这个效果了。")
        }
        change(name) {
            val view = apply(if (commands.size == 1) commands[0] else Commands.batch(commands))
            if (scope != ApplyScope.Clip) say("已给${scope.spoken}的 ${commands.size} 段加上$name。")
            view
        }
    }

    private val liveChains = Channel<Triple<String, String, List<JSONObject>>>(Channel.CONFLATED)
    private val liveTexts = Channel<Pair<String, JSONObject>>(Channel.CONFLATED)
    @Volatile private var liveTextClipId: String? = null
    @Volatile private var liveTextPreviewCount = 0

    init {
        viewModelScope.launch {
            for ((clipId, field, chain) in liveChains) {
                if (closed) break
                edits.withLock {
                    if (closed) return@withLock
                    try {
                        val view = apply(Commands.setChain(clipId, field, chain))
                        withContext(Dispatchers.IO) { preview?.refresh() }
                        _ui.update { it.copy(view = view) }
                        scheduleAutoSave()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(TAG, "live parameter failed", error)
                    }
                }
            }
        }
        viewModelScope.launch {
            for ((clipId, style) in liveTexts) {
                if (closed) break
                edits.withLock {
                    if (closed) return@withLock
                    try {
                        if (liveTextClipId != clipId) {
                            liveTextClipId = clipId
                            liveTextPreviewCount = 0
                        }
                        val view = apply(Commands.updateClip(clipId, JSONObject().put("text", JSONObject(style.toString()))))
                        liveTextPreviewCount += 1
                        withContext(Dispatchers.IO) { preview?.refresh() }
                        _ui.update { it.copy(view = view) }
                        scheduleAutoSave()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(TAG, "live text preview failed", error)
                    }
                }
            }
        }
    }

    /** Sends a live text style preview for an existing title without showing a toast or closing the panel. */
    fun previewText(clipId: String, style: JSONObject) {
        if (closed || style.optString("content").isBlank()) return
        liveTexts.trySend(clipId to JSONObject(style.toString()))
    }

    /** Undoes any uncommitted live text preview steps for [clipId] so cancelling leaves the undo stack clean. */
    fun cancelTextPreview(clipId: String) {
        if (closed) return
        liveTexts.tryReceive()
        viewModelScope.launch {
            edits.withLock {
                if (closed) return@withLock
                liveTexts.tryReceive()
                if (liveTextClipId != clipId || liveTextPreviewCount <= 0) return@withLock
                val steps = liveTextPreviewCount
                liveTextPreviewCount = 0
                liveTextClipId = null
                var view: ProjectView? = null
                try {
                    repeat(steps) { view = api.undo(path) }
                    withContext(Dispatchers.IO) { preview?.refresh() }
                    view?.let { v -> _ui.update { it.copy(view = v) } }
                    scheduleAutoSave()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "cancel text preview failed", error)
                }
            }
        }
    }

    /**
     * One link of a chain changed as a slider moves: the newest whole chain
     * wins, so a drag sends only what the engine can keep up with.
     */
    fun setLink(clipId: String, field: String, index: Int, link: JSONObject) {
        if (closed) return
        val clip = _ui.value.view?.clip(clipId) ?: return
        // A transition's package and knobs are the clip itself, not a chain an edit replaces.
        if (clip.kind == ClipKind.Transition) return
        val chain = (if (field == "filters") clip.filters else clip.videoEffects).map { it.raw }.toMutableList()
        if (index !in chain.indices) return
        chain[index] = link
        liveChains.trySend(Triple(clipId, field, chain))
    }

    /**
     * Updates a parameter of [packageId] across [scope] (used when adjusting a
     * filter/effect strength slider while Track or Film scope is selected).
     */
    fun setLinkParamScoped(scope: ApplyScope, clipId: String, field: String, packageId: String, key: String, value: Double) {
        if (closed) return
        val audio = field == "filters"
        val targets = scopedClips(scope, clipId, sound = audio)
        if (targets.isEmpty()) return
        val commands = targets.mapNotNull { target ->
            val links = if (audio) target.filters else target.videoEffects
            val idx = links.indexOfFirst { it.id == packageId }
            if (idx < 0) return@mapNotNull null
            val chain = links.map { it.raw }.toMutableList()
            chain[idx] = links[idx].withParam(key, value)
            Commands.setChain(target.id, field, chain)
        }
        if (commands.isEmpty()) return
        change("调整强度") { apply(if (commands.size == 1) commands[0] else Commands.batch(commands)) }
    }

    /** A transition clip's knobs, its package kept: sliders send the whole set as they move. */
    fun setTransitionParams(clipId: String, params: JSONObject) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        if (clip.kind != ClipKind.Transition) return
        change("转场参数") { apply(Commands.setTransitionParams(clipId, params)) }
    }

    /** How long the transition runs: the clip's tail trimmed, its head where it is. */
    fun setTransitionDuration(seconds: Double) {
        val clip = selectedClip() ?: return
        if (clip.kind != ClipKind.Transition) return
        val target = seconds.coerceIn(0.1, 5.0)
        val delta = target - clip.duration
        if (kotlin.math.abs(delta) < 1e-3) return
        change("转场时长") { apply(Commands.trimClip(clip.id, "end", delta, ripple = false)) }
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

    /** Removes all matching non-dedicated links across [scope] in a single undo step. */
    fun removeLinksScoped(scope: ApplyScope, clipId: String, kinds: List<String>, packageIds: Set<String>, label: String) {
        val audio = "audio" in kinds
        val video = "effect" in kinds || "filter" in kinds
        val targets = buildSet {
            if (audio) addAll(scopedClips(scope, clipId, sound = true))
            if (video) addAll(scopedClips(scope, clipId, sound = false))
        }
        if (targets.isEmpty() || packageIds.isEmpty()) return
        val commands = mutableListOf<JSONObject>()
        var clearedClips = 0
        for (target in targets) {
            var touched = false
            if (audio) {
                val kept = target.filters.filter { it.id !in packageIds }
                if (kept.size != target.filters.size) {
                    commands += Commands.setChain(target.id, "filters", kept.map { it.raw })
                    touched = true
                }
            }
            if (video) {
                val kept = target.videoEffects.filter { it.id !in packageIds }
                if (kept.size != target.videoEffects.size) {
                    commands += Commands.setChain(target.id, "videoEffects", kept.map { it.raw })
                    touched = true
                }
            }
            if (touched) clearedClips++
        }
        if (commands.isEmpty()) return
        change("清除$label") {
            val view = apply(if (commands.size == 1) commands[0] else Commands.batch(commands))
            if (scope != ApplyScope.Clip) say("已清除${scope.spoken}里 $clearedClips 段的$label。")
            view
        }
    }

    /**
     * Inserts, updates, or removes one named video/audio effect package across [scope]
     * in a single undo step (used by GPU Chroma Key, Remove Black, Adjust, Enhance Voice, Loudness).
     */
    fun upsertEffectPackage(
        scope: ApplyScope,
        packageId: String,
        label: String,
        params: Map<String, Double> = emptyMap(),
        audio: Boolean = false,
        remove: Boolean = false,
    ) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = audio).ifEmpty { listOf(clip) }
        val field = if (audio) "filters" else "videoEffects"
        // P1-10: Skip clips that don't have the package when removing, avoiding empty edits/undo steps.
        val commands = targets.mapNotNull { target ->
            val existing = if (audio) target.filters else target.videoEffects
            val chain = existing.map { it.raw }.toMutableList()
            val idx = existing.indexOfFirst { it.id == packageId }
            if (remove) {
                if (idx < 0) return@mapNotNull null
                chain.removeAt(idx)
            } else {
                val obj = if (idx >= 0) JSONObject(chain[idx].toString()) else AppliedEffect.fresh(packageId)
                val p = obj.optJSONObject("params") ?: JSONObject()
                params.forEach { (k, v) -> p.put(k, v) }
                obj.put("params", p).put("enabled", true)
                if (idx >= 0) chain[idx] = obj else chain.add(obj)
            }
            Commands.setChain(target.id, field, chain)
        }
        if (commands.isEmpty()) return
        change(if (remove) "移除$label" else label) {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands))
        }
    }

    /** P1-9: Clears AI cutouts from one or more clips in a single undo step. */
    fun clearCutouts(clipIds: List<String>, onDone: () -> Unit = {}) {
        val view = _ui.value.view ?: return onDone()
        val withCutout = clipIds.filter { id -> view.clip(id)?.cutout != null }
        if (withCutout.isEmpty()) return onDone()
        change("移除抠像") {
            val cmds = withCutout.map { id -> Commands.setClipCutout(id, null) }
            apply(if (cmds.size == 1) cmds[0] else Commands.batch(cmds)).also {
                onDone()
            }
        }
    }

    /** On the main lane, moves a picture clip to [targetIndex] and repacks the lane from its start. */
    fun reorderMainClip(clipId: String, targetIndex: Int) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return
        if (clip.trackId != mainId) return
        if (view.clips.any { it.trackId == mainId && it.kind == ClipKind.Audio }) {
            say("主轨上还有旧音频，换位会撞上。先把音频移到音频轨。")
            return
        }
        val lane = view.clips
            .filter { it.trackId == mainId && (it.kind == ClipKind.Video || it.kind == ClipKind.Image) }
            .sortedBy { it.start }
        val index = lane.indexOfFirst { it.id == clipId }
        if (index < 0) return
        val target = targetIndex.coerceIn(0, lane.lastIndex)
        if (target == index) return
        val reordered = lane.toMutableList().apply { add(target, removeAt(index)) }
        change("调整顺序", pauseAfter = true) {
            var at = lane.first().start
            val moves = reordered.map { c ->
                val start = at
                at += c.duration
                Triple(c.id, start, mainId)
            }
            val updated = apply(Commands.moveClips(moves))
            say("已换到第 ${target + 1} 段。")
            updated
        }
    }

    /** On the main lane, swaps a clip with its neighbour and repacks the lane from its start. */
    fun swapWithNeighbor(clipId: String, up: Boolean) {
        val view = _ui.value.view ?: return
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return
        val lane = view.clips
            .filter { it.trackId == mainId && (it.kind == ClipKind.Video || it.kind == ClipKind.Image) }
            .sortedBy { it.start }
        val index = lane.indexOfFirst { it.id == clipId }
        if (index < 0) return
        val target = if (up) index - 1 else index + 1
        if (target !in lane.indices) return
        reorderMainClip(clipId, target)
    }

    /**
     * A picture onto a lane of its own, at the instant it already holds: the
     * move that used to mean dragging it up a lane first. Taken off the main
     * lane, the clips after it close up behind it like a cut removed.
     */
    fun toOverlay(clipId: String) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
        val soundOnMain = mainId != null && view.clips.any { it.trackId == mainId && it.kind == ClipKind.Audio }
        val ripple = clip.trackId == mainId && !soundOnMain
        change("移到画中画", pauseAfter = true) {
            val after = apply(Commands.moveClipsToNewTrack(listOf(clip.id to clip.start), bottom = false, ripple = ripple))
            say(
                if (ripple) "已移到画中画，后面一段已前移补位；可在预览里拖动调位置。"
                else "已移到画中画，直接在预览里拖动调位置。",
            )
            after
        }
    }

    /**
     * A picture back on the main lane: it goes in at the nearest cut to
     * where it sits now, and what starts there moves right to make room.
     */
    fun toMainTrack(clipId: String) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return
        if (clip.trackId == mainId) return
        val at = mainInsertStart(view, clip.start, clip.id)
        change("放回主轨", pauseAfter = true) {
            val after = apply(Commands.moveClips(listOf(Triple(clip.id, at, mainId)), ripple = true))
            say("已放回主轨，后面的片段已顺延让位。")
            after
        }
    }

    /**
     * Media in the bin that no timeline names: every clip on every
     * timeline, every background picture and a picture cover count as
     * used. The list comes from the document on disk, so a scan that
     * cannot be made frees nothing rather than guessing.
     */
    suspend fun unusedMedia(): List<MediaItem> {
        val view = _ui.value.view ?: return emptyList()
        val used = runCatching { api.mediaPaths(path) }.getOrNull() ?: return emptyList()
        val named = used.mapTo(mutableSetOf()) { canonical(it) }
        return view.media.filter { canonical(it.path) !in named }
    }

    /**
     * Takes unused files out of the bin. The files themselves stay: only
     * the storage page deletes, and only what no project names. The list
     * is checked again here under the edit lock, so a clip added since the
     * scan keeps its file.
     */
    fun purgeMedia(items: List<MediaItem>) {
        if (items.isEmpty()) return
        change("清理素材") {
            val used = runCatching { api.mediaPaths(path) }.getOrNull()
                ?: run {
                    say("这份工程的素材读不出来，先不清理。")
                    return@change null
                }
            val named = used.mapTo(mutableSetOf()) { canonical(it) }
            var view: ProjectView? = null
            var removed = 0
            for (item in items) {
                if (canonical(item.path) in named) continue
                view = apply(Commands.removeMedia(item.id))
                removed += 1
            }
            if (removed == 0) say("这些素材正在使用，没有移除。")
            view
        }
    }

    private fun canonical(path: String): String = runCatching { File(path).canonicalPath }.getOrDefault(path)

    /** The picture's size as it shows (rotation applied), or null when it cannot be read. */
    private fun videoShownSize(source: File): Pair<Int, Int>? = try {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(source.absolutePath)
            val w = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w > 0 && h > 0) ImportRules.shownSize(w, h, rotation) else null
        } finally {
            runCatching { retriever.release() }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Re-encodes a big file through the engine's own export at 1080p; null
     * when it fails. [onProgress] hears how far the render is, 0..1.
     */
    private suspend fun compressVideo(source: File, size: Pair<Int, Int>, onProgress: (Float) -> Unit): CompressedVideo? {
        val (width, height) = ImportRules.targetSize(size.first, size.second)
        val stamp = System.currentTimeMillis()
        val folder = File(getApplication<Application>().filesDir, "compress/$stamp").apply { mkdirs() }
        val output = File(getApplication<Application>().filesDir, "media/compressed-$stamp.mp4")
        output.parentFile?.mkdirs()
        var projectPath: String? = null
        var encoder: String? = null
        return try {
            projectPath = api.createProject(folder.absolutePath, "c$stamp", width, height, 30)
            val imported = api.import(projectPath, source.absolutePath)
            val mediaId = imported.createdId ?: imported.media.lastOrNull()?.id ?: return null
            api.apply(projectPath, Commands.addClipsInSequence(listOf(mediaId), 0.0))
            coroutineScope {
                val finished = CompletableDeferred<Boolean>()
                var job: String? = null
                val early = ArrayList<ApiEvent>()
                fun handle(event: ApiEvent) {
                    val mine = job ?: return
                    if (event.job != mine) return
                    when (event) {
                        is ApiEvent.Progress -> if (event.total > 0) {
                            onProgress((event.frame.toFloat() / event.total).coerceIn(0f, 1f))
                        }
                        is ApiEvent.Done -> finished.complete(File(event.output).exists())
                        is ApiEvent.Failed -> finished.complete(false)
                        else -> Unit
                    }
                }
                // Subscribing before exportRun blocks the caller keeps the
                // first events, which a short clip can finish inside.
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    api.events.collect { event ->
                        if (job == null) {
                            if (early.size < 64) early += event
                        } else {
                            handle(event)
                        }
                    }
                }
                job = api.exportRun(projectPath, output.absolutePath, width, height, 23, "veryfast")
                encoder = job
                early.forEach(::handle)
                early.clear()
                val ok = withTimeoutOrNull(30 * 60_000L) { finished.await() } ?: false
                watcher.cancel()
                if (ok && output.length() > 0) CompressedVideo(output, width, height) else null
            }
        } catch (error: CancellationException) {
            // A cancelled import must stop the encoder too: otherwise it
            // keeps the export lane busy and leaves a half-written file,
            // and the caller goes on to import the original anyway.
            withContext(NonCancellable) {
                encoder?.let { runCatching { api.exportCancel(it) } }
                runCatching { output.delete() }
            }
            throw error
        } catch (_: Exception) {
            null
        } finally {
            projectPath?.let { runCatching { api.close(it, save = false) } }
            runCatching { folder.deleteRecursively() }
        }
    }

    /** A re-encoded file and the frame it now has. */
    private data class CompressedVideo(val file: File, val width: Int, val height: Int)

    /** A clip's name, the one the list and the reader say. */
    fun renameClip(clipId: String, name: String) {
        val trimmed = name.trim()
        change("重命名") {
            val view = apply(Commands.updateClip(clipId, JSONObject().put("name", trimmed)))
            // Empty gives the clip back its place-name; the app is the one
            // that says "素材三", so there is nothing to store.
            say(if (trimmed.isEmpty()) "已恢复按位置命名。" else "已重命名为 $trimmed。")
            view
        }
    }

    fun undo() {
        liveTextPreviewCount = 0
        liveTextClipId = null
        val step = EditLabels.spoken(_ui.value.view?.undoLabel)
        change("撤销") { api.undo(path).also { say(if (step != null) "已撤销：$step" else "已撤销") } }
    }

    fun redo() {
        liveTextPreviewCount = 0
        liveTextClipId = null
        val step = EditLabels.spoken(_ui.value.view?.redoLabel)
        change("还原") { api.redo(path).also { say(if (step != null) "已还原：$step" else "已还原") } }
    }

    fun split() {
        val view = _ui.value.view ?: return
        val clip = selectedClip() ?: return say("请先选中一个片段。")
        val at = playhead.value
        val edgeMargin = maxOf(MIN_CLIP_LENGTH, 1.0 / view.fps)
        if (at <= clip.start + edgeMargin || at >= clip.end - edgeMargin) {
            return say("把播放位置移到片段中间再分割。")
        }
        change("分割") { apply(Commands.splitClips(listOf(clip.id), at)).also { say("已分割片段。") } }
    }

    fun delete() {
        val clip = selectedClip() ?: return
        val view = _ui.value.view
        val mainId = view?.tracks?.getOrNull(mainTrackIndex(view))?.id
        val at = playhead.value
        // The cut ripples the clip's own lane, so only a picture on the
        // main lane moves the content under the playhead: follow it there.
        // Old projects may hold sound on that lane; cutting sound must not
        // slide the pictures after it.
        val pictureOnMain = mainId != null && clip.trackId == mainId &&
            (clip.kind == ClipKind.Video || clip.kind == ClipKind.Image)
        // Ripple moves every clip after the cut on that lane; an older
        // project's sound there must not be dragged along.
        val soundOnMain = mainId != null && view?.clips?.any {
            it.trackId == mainId && it.kind == ClipKind.Audio
        } == true
        val ripple = pictureOnMain && !soundOnMain
        val seekTo = if (ripple) {
            when {
                at >= clip.end - 1e-3 -> (at - clip.duration).coerceAtLeast(0.0)
                at > clip.start + 1e-3 -> clip.start
                else -> at
            }
        } else {
            null
        }
        _ui.update { it.copy(selected = null) }
        // Only the main lane closes its gap; a cut on another lane leaves the
        // rest where it is, so already-synced overlays and captions stay put.
        change("删除", seekTo = seekTo) {
            apply(Commands.removeClips(listOf(clip.id), ripple = ripple))
        }
    }

    /** The sound layers carrying the denoise treatment: one per stretch. */
    fun denoiseLayers() = _ui.value.view?.clips?.filter { clip ->
        clip.kind == ClipKind.SoundLayer && clip.filters.any { it.id in DENOISE_IDS }
    }.orEmpty()

    /** Where the playhead's clip, its lane's sounds, or the film run, for a scope. */
    private fun denoiseSpan(scope: ApplyScope): Pair<Double, Double>? {
        val view = _ui.value.view ?: return null
        val clip = selectedClip()
        return when (scope) {
            ApplyScope.Clip -> clip?.let { it.start to it.duration }
            ApplyScope.Track -> {
                val picked = clip ?: return null
                val lane = view.clips.filter { (it.kind == ClipKind.Video || it.kind == ClipKind.Audio) && it.trackId == picked.trackId }
                if (lane.isEmpty()) null else lane.minOf { it.start } to (lane.maxOf { it.end } - lane.minOf { it.start })
            }
            ApplyScope.Film -> 0.0 to view.duration
        }
    }

    private fun spanOverlaps(a: Pair<Double, Double>, b: Pair<Double, Double>) =
        a.first < b.first + b.second - 1e-3 && a.first + a.second > b.first + 1e-3

    /** Whether the sound in this scope is already being denoised. */
    fun denoiseCovers(scope: ApplyScope): Boolean {
        val span = denoiseSpan(scope) ?: return false
        return denoiseLayers().any { spanOverlaps(it.start to it.duration, span) }
    }

    /**
     * Denoise the sound in a scope, or take that scope's treatment back off.
     * The treatment is a sound layer over a span, so a clip's own span, its
     * lane's or the whole film's are the same thing at three widths. Other
     * stretches keep their own layers.
     */
    fun toggleDenoise(scope: ApplyScope = ApplyScope.Film) {
        val span = denoiseSpan(scope) ?: return say(
            when (scope) {
                ApplyScope.Clip -> "先选中一个片段。"
                ApplyScope.Track -> "这一轨没有声音可降噪。"
                ApplyScope.Film -> "还没有可降噪的声音。"
            },
        )
        if (span.second <= 0.0) return say("还没有可降噪的声音。")
        val covering = denoiseLayers().filter { spanOverlaps(it.start to it.duration, span) }
        if (covering.isNotEmpty()) {
            change("关闭降噪") {
                apply(Commands.removeClips(covering.map { it.id }, ripple = false)).also {
                    say(
                        if (scope == ApplyScope.Film) "整片降噪已关闭"
                        else "已关闭这一范围的降噪",
                    )
                }
            }
            return
        }
        change("开启降噪") {
            apply(Commands.addLayerClip("concat.denoise", "降噪", span.first, span.second, sound = true))
                .also {
                    say(
                        when (scope) {
                            ApplyScope.Clip -> "已给这一段降噪，声音在后台重算，几秒后生效。"
                            ApplyScope.Track -> "已给本轨的声音降噪，声音在后台重算，几秒后生效。"
                            ApplyScope.Film -> "降噪已开启，声音在后台重算，几秒后生效。"
                        },
                    )
                }
        }
    }

    /** The strength of the denoise over this scope, 0 to 100, as the engine has it. */
    fun denoiseStrength(scope: ApplyScope = ApplyScope.Film): Int {
        val span = denoiseSpan(scope)
        val layer = denoiseLayers().firstOrNull { span == null || spanOverlaps(it.start to it.duration, span) }
            ?: denoiseLayers().firstOrNull()
        return layer?.filters?.firstOrNull { it.id in DENOISE_IDS }?.params?.get("strength")?.toInt() ?: 50
    }

    /** Sets how hard the denoise works: more is quieter, and can dull the voice. */
    fun setDenoiseStrength(scope: ApplyScope, value: Int) {
        val span = denoiseSpan(scope)
        val layers = denoiseLayers().filter { span == null || spanOverlaps(it.start to it.duration, span) }
            .ifEmpty { denoiseLayers() }
        if (layers.isEmpty()) return
        val strength = value.coerceIn(0, 100)
        if (strength == denoiseStrength(scope)) return
        val commands = layers.map { layer ->
            val chain = layer.filters.map { effect ->
                if (effect.id in DENOISE_IDS) effect.withParam("strength", strength.toDouble()) else effect.raw
            }
            Commands.setChain(layer.id, "filters", chain)
        }
        change("降噪强度") { apply(if (commands.size == 1) commands[0] else Commands.batch(commands)) }
        say("降噪强度 $strength%，正在重算声音。")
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
     * The picture under the playhead held for [duration] seconds:
     * `clips.freeze`, the hold left selected. The playhead has to be
     * inside the clip; false says it is not and nothing was made.
     */
    fun freeze(duration: Double = 3.0): Boolean {
        val clip = selectedClip() ?: return false
        val at = playhead.value
        val edge = 1.0 / (_ui.value.view?.fps ?: 30.0)
        if (at <= clip.start + edge || at >= clip.end - edge) {
            say("把播放位置移到片段内部再定格。")
            return false
        }
        change("定格") {
            val view = api.clipsFreeze(path, clip.id, at, duration.coerceIn(0.2, 10.0))
            view.clips.firstOrNull { it.trackId == clip.trackId && kotlin.math.abs(it.start - at) < 1e-6 }
                ?.let { hold -> _ui.update { it.copy(selected = hold.id) } }
            view
        }
        return true
    }

    /** A picked file in place of the selected clip's, its place, length and look kept. */
    fun replace(uri: Uri?) {
        val clip = selectedClip() ?: return
        if (uri == null) return
        change("替换") {
            val file = withContext(Dispatchers.IO) { copyIn(uri).file }
            api.clipsReplace(path, clip.id, file.absolutePath)
        }
    }

    private val reverses = JobTracker("reverse", ::onReverse)
    private val voiceIsolations = JobTracker("voice", ::onVoiceIsolate)
    private val enhancements = JobTracker("enhance", ::onEnhance)

    init {
        viewModelScope.launch {
            api.rawEvents.collect {
                reverses.offer(it)
                voiceIsolations.offer(it)
                enhancements.offer(it)
            }
        }
    }

    fun isolateVoice(kind: String) {
        val clip = selectedClip() ?: return
        if (_ui.value.isolating != null) return say("已有人声分离在进行。")
        _ui.update { it.copy(isolating = Triple(clip.id, false, 0f)) }
        voiceIsolations.expect()
        viewModelScope.launch {
            try {
                voiceIsolations.start(api.voiceIsolate(path, clip.id, kind))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                voiceIsolations.stop()
                _ui.update { it.copy(isolating = null) }
                say(error.message ?: "人声分离没有启动。")
            }
        }
    }

    fun cancelVoiceIsolate() {
        val job = voiceIsolations.job ?: return
        viewModelScope.launch {
            runCatching { api.voiceCancel(job) }
        }
    }

    fun setClipVoiceMix(kind: String?, voice: Double = 1.0, background: Double = 0.0) {
        val clip = selectedClip() ?: return
        change(if (kind == null) "关闭人声分离" else "人声分离") {
            apply(Commands.setClipVoice(clip.id, kind, voice, background))
        }
    }

    private fun onVoiceIsolate(event: JSONObject) {
        when (event.optString("event")) {
            "voice.progress" -> _ui.update { ui ->
                ui.copy(
                    isolating = ui.isolating?.let {
                        Triple(
                            it.first,
                            event.optBoolean("fetching", false),
                            event.optDouble("fraction", 0.0).toFloat(),
                        )
                    },
                )
            }
            "voice.done" -> {
                voiceIsolations.stop()
                val clipId = event.optString("clipId")
                val kind = event.optString("kind", "speech")
                _ui.update { it.copy(isolating = null) }
                change("人声分离") {
                    val view = apply(Commands.setClipVoice(clipId, kind, voice = 1.0, background = 0.0))
                    say("人声分离完成。")
                    view
                }
            }
            "voice.failed" -> {
                voiceIsolations.stop()
                _ui.update { it.copy(isolating = null) }
                if (event.wasCancelled()) say("已取消人声分离。") else say(event.errorMessage())
            }
        }
    }

    fun enhanceClip(scale: Double = 0.0, strength: Double = 0.75) {
        val clip = selectedClip() ?: return
        if (_ui.value.enhancing != null) return say("已有画质增强在进行。")
        _ui.update { it.copy(enhancing = Triple(clip.id, false, 0f)) }
        enhancements.expect()
        viewModelScope.launch {
            try {
                enhancements.start(api.clipsEnhance(path, clip.id, scale, strength))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                enhancements.stop()
                _ui.update { it.copy(enhancing = null) }
                say(error.message ?: "画质增强没有启动。")
            }
        }
    }

    fun cancelEnhance() {
        val job = enhancements.job ?: return
        viewModelScope.launch {
            runCatching { api.enhanceCancel(job) }
        }
    }

    fun toggleClipEnhanced(on: Boolean) {
        val clip = selectedClip() ?: return
        change("画质增强") {
            apply(Commands.setClipEnhanced(clip.id, on))
        }
    }

    private fun onEnhance(event: JSONObject) {
        when (event.optString("event")) {
            "enhance.progress" -> _ui.update { ui ->
                ui.copy(
                    enhancing = ui.enhancing?.let {
                        Triple(
                            it.first,
                            event.optBoolean("fetching", false),
                            event.optDouble("fraction", 0.0).toFloat(),
                        )
                    },
                )
            }
            "enhance.done" -> {
                enhancements.stop()
                _ui.update { it.copy(enhancing = null) }
                change("画质增强") {
                    val swapped = api.clipsUseEnhanced(path, event)
                    say("画质增强完成。")
                    swapped
                }
            }
            "enhance.failed" -> {
                enhancements.stop()
                _ui.update { it.copy(enhancing = null) }
                if (event.wasCancelled()) say("已取消画质增强。") else say(event.errorMessage())
            }
        }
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

    /** A video's sound onto a sound lane of its own; the picture stays where it is, muted. */
    fun detachAudio() {
        val clip = selectedClip() ?: return
        if (clip.kind != ClipKind.Video) return say("只有视频能提取音频。")
        if (clip.muted) return say("这段视频的声音已经静音或提取过了。")
        change("提取音频") {
            val view = apply(Commands.detachAudio(clip.id))
            val made = view.createdId
            if (made == null) {
                say("这一段没有可提取的声音。")
            } else {
                _ui.update { it.copy(selected = made) }
                say("已提取音频，声音在音频轨，原视频已静音。一步撤销可还原。")
            }
            view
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
                change("倒放") {
                    val swapped = api.clipsUseReversed(path, event)
                    say("倒放完成，已换成倒放片段。")
                    swapped
                }
            }
            "reverse.failed" -> {
                reverses.stop()
                _ui.update { it.copy(reversing = null) }
                if (event.wasCancelled()) say("已取消倒放。") else say(event.errorMessage())
            }
        }
    }

    fun setSpeed(scope: ApplyScope, speed: Double, keepPitch: Boolean? = null) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true).ifEmpty { listOf(clip) }
        change("速度") {
            val commands = buildList {
                for (target in targets) {
                    add(Commands.setClipSpeed(target.id, speed))
                    if (keepPitch != null && target.kind.hasSound) {
                        add(Commands.updateClip(target.id, JSONObject().put("preservePitch", keepPitch)))
                    }
                }
            }
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                if (scope != ApplyScope.Clip) say("已把${scope.spoken}的 ${targets.size} 段设为 ${"%.2f".format(speed)} 倍速。")
            }
        }
    }

    /** A speed graph over the clip (or scoped clips), `[at, speed]` pairs; null back to one constant speed. */
    fun setSpeedCurve(scope: ApplyScope, curve: List<Pair<Double, Double>>?) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true).ifEmpty { listOf(clip) }
        val commands = targets.map { Commands.setClipSpeedCurve(it.id, curve) }
        change("变速曲线") {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                if (scope != ApplyScope.Clip) say("已给${scope.spoken}的 ${targets.size} 段设置变速曲线。")
            }
        }
    }

    /** How this picture's colour meets the picture beneath it. */
    fun setBlend(blend: String, label: String) {
        val clip = selectedClip() ?: return
        change("混合模式") {
            apply(Commands.setBlend(clip.id, blend)).also { say("混合模式：$label。") }
        }
    }

    /** True when every video clip covered by [scope] has stabilize enabled. */
    fun isStabilizedForScope(scope: ApplyScope): Boolean {
        val clip = selectedClip() ?: return false
        val targets = scopedClips(scope, clip.id, sound = false).filter { it.kind == ClipKind.Video }.ifEmpty { listOf(clip) }
        return targets.all { it.stabilize }
    }

    /** The shake taken out at export; the preview stays as shot. */
    fun setStabilize(scope: ApplyScope, on: Boolean) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = false).filter { it.kind == ClipKind.Video }.ifEmpty { listOf(clip) }
        val commands = targets.map { Commands.setStabilize(it.id, on) }
        change("防抖") {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                val rangeNote = if (scope == ApplyScope.Clip) "" else "${scope.spoken}的 ${targets.size} 段"
                say(if (on) "${rangeNote}防抖已开启，导出时处理。" else "${rangeNote}防抖已关闭。")
            }
        }
    }

    /** Which of a file's sound streams this clip plays; null is its first. */
    fun setAudioStream(index: Int?, label: String) {
        val clip = selectedClip() ?: return
        change("切换音轨") {
            apply(Commands.setAudioStream(clip.id, index)).also { say("声音：$label。") }
        }
    }

    /** A mark on this clip at [at] seconds from its start. */
    fun addMarker(at: Double, name: String) {
        val clip = selectedClip() ?: return
        if (at < -1e-3 || at > clip.duration + 1e-3) {
            say("把播放位置停在片段里再加标记。")
            return
        }
        val where = at.coerceIn(0.0, clip.duration)
        change("添加标记") {
            apply(Commands.addMarker(clip.id, where, name)).also { say("已添加$name。") }
        }
    }

    fun removeMarker(marker: ClipMarker) {
        val clip = selectedClip() ?: return
        change("删除标记") {
            apply(Commands.removeMarker(clip.id, marker.id)).also { say("已删除${marker.name}。") }
        }
    }

    fun clearMarkers() {
        val clip = selectedClip() ?: return
        change("清除标记") {
            apply(Commands.clearMarkers(clip.id)).also { say("已清除全部标记。") }
        }
    }

    /**
     * F-W8: One-tap beat marker generation on the selected audio/video clip.
     * Uses neural Beat This! small0 (`media.beats`) when enabled in the engine,
     * and falls back seamlessly to waveform onset detection (`media.peaks`).
     * Replaces previous "卡点 " markers in one undo step while preserving manual markers.
     */
    fun autoBeatMarkers(sensitivity: Int = 1, onDone: (Double?) -> Unit = {}) {
        val view = _ui.value.view ?: return onDone(null)
        val clip = selectedClip() ?: return onDone(null)
        // P1-8: Curved speed clips cannot map source beats linearly onto timeline time.
        if (clip.speedCurve.isNotEmpty()) {
            say("变速曲线片段暂不支持自动卡点，请先切回匀速。")
            return onDone(null)
        }
        val file = view.mediaOf(clip)?.path
        if (file.isNullOrBlank()) {
            say("这个片段没有可分析的音频。")
            return onDone(null)
        }
        val speed = clip.speed.takeIf { it > 0.0 } ?: 1.0
        viewModelScope.launch {
            var detectedTempo: Double? = null
            try {
                val neural = withContext(Dispatchers.IO) {
                    runCatching { api.mediaBeats(path, file, clip.audioStream) }.getOrNull()
                }
                val markers: List<Pair<Double, String>> = if (neural != null) {
                    detectedTempo = neural.tempo?.let { it * speed }
                    val selected = AudioAssist.selectNeuralBeats(
                        beats = neural.beats,
                        sourceStart = clip.sourceStart,
                        clipDuration = clip.duration,
                        speed = speed,
                        sensitivity = sensitivity,
                    )
                    selected.mapIndexed { idx, (at, downbeat) ->
                        val label = if (downbeat && sensitivity != 0) "卡点 ${idx + 1} · 重拍" else "卡点 ${idx + 1}"
                        at to label
                    }
                } else {
                    val peaks = withContext(Dispatchers.IO) {
                        runCatching { api.mediaPeaks(path, file, perSecond = 20) }.getOrNull()
                    }
                    if (peaks == null) {
                        say("没有读取到这段音频的波形。")
                        return@launch
                    }
                    AudioAssist.detectBeats(
                        peaks = peaks,
                        sourceStart = clip.sourceStart,
                        clipDuration = clip.duration,
                        speed = speed,
                        sensitivity = sensitivity,
                    ).mapIndexed { idx, at -> at to "卡点 ${idx + 1}" }
                }
                if (markers.isEmpty()) {
                    say("没有检测到明显鼓点，可以调高灵敏度再试。")
                    return@launch
                }
                val cmds = buildList {
                    clip.markers.filter { it.name.startsWith("卡点") }.forEach { old ->
                        add(Commands.removeMarker(clip.id, old.id))
                    }
                    for ((at, label) in markers) {
                        add(Commands.addMarker(clip.id, at, label))
                    }
                }
                val tempoNote = detectedTempo?.let { "（约 ${it.toInt()} BPM）" }.orEmpty()
                change("自动卡点") {
                    apply(Commands.batch(cmds)).also {
                        say("已打好 ${markers.size} 个音乐卡点$tempoNote，一步撤销。")
                    }
                }
            } finally {
                onDone(detectedTempo)
            }
        }
    }

    /**
     * F-W7: Auto-duck a background music clip's volume keyframes wherever the
     * main track (or voiceover/speech tracks) has human voice energy.
     */
    fun autoDuckBgm(duckRatio: Double = 0.25, onDone: () -> Unit = {}) {
        val view = _ui.value.view ?: return onDone()
        val bgm = selectedClip() ?: return onDone()
        if (bgm.kind != ClipKind.Audio) {
            say("请选中背景音乐音频片段再开启闪避。")
            return onDone()
        }
        // P0-3: Do not boost near-silent or muted BGM clips to 100% baseline.
        if (bgm.volume <= 0.01) {
            say("当前音乐音量为 0，请先调大音量再开启闪避。")
            return onDone()
        }
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
        // Treat unmuted main-track videos + other audio clips (voiceover/speech) as speech sources.
        val sources = view.clips
            .filter { c ->
                c.id != bgm.id && !c.muted && (
                    (c.trackId == mainId && c.kind == ClipKind.Video) ||
                        (c.kind == ClipKind.Audio && c.trackId != bgm.trackId)
                    )
            }
            .mapNotNull { c ->
                val file = view.mediaOf(c)?.path ?: return@mapNotNull null
                Silence.Source(
                    file = file,
                    start = c.start,
                    duration = c.duration,
                    sourceStart = c.sourceStart,
                    speed = c.speed.takeIf { it > 0.0 } ?: 1.0,
                    curved = c.speedCurve.isNotEmpty(),
                )
            }
        if (sources.isEmpty()) {
            say("工程里没有可参考的人声主轨或配音轨。")
            return onDone()
        }
        viewModelScope.launch {
            try {
                val outlines = HashMap<String, Peaks?>()
                withContext(Dispatchers.IO) {
                    for (s in sources) {
                        if (s.file in outlines) continue
                        outlines[s.file] = runCatching { api.mediaPeaks(path, s.file, perSecond = 20) }.getOrNull()
                    }
                }
                val spans = AudioAssist.speechSpans(sources, { outlines[it] })
                val keys = AudioAssist.duckingKeys(
                    clipStart = bgm.start,
                    clipDuration = bgm.duration,
                    speechSpans = spans,
                    baseVolume = bgm.volume,
                    duckRatio = duckRatio,
                )
                if (keys.isEmpty()) {
                    say("这段背景音乐范围里没有检测到人声，无需闪避。")
                    return@launch
                }
                val cmds = buildList {
                    add(Commands.clearClipKeys(bgm.id, "volume"))
                    for ((at, vol) in keys) {
                        add(Commands.setClipKey(bgm.id, "volume", at, vol))
                    }
                }
                val pct = (duckRatio * 100).toInt()
                change("背景音乐自动闪避") {
                    apply(Commands.batch(cmds)).also {
                        say("已生成自动闪避（人声时压到 $pct%），一步撤销。")
                    }
                }
            } finally {
                onDone()
            }
        }
    }

    fun clearDucking() {
        val clip = selectedClip() ?: return
        change("清除音量闪避") {
            apply(Commands.clearClipKeys(clip.id, "volume")).also {
                say("已清除音量关键帧，恢复恒定音量。")
            }
        }
    }

    /**
     * The clips a panel's scope covers: the one picked, the pictures or the
     * sound on its lane, or every such clip in the film.
     */
    fun scopedClips(scope: ApplyScope, clipId: String?, sound: Boolean): List<Clip> {
        val view = _ui.value.view ?: return emptyList()
        val clip = clipId?.let(view::clip) ?: return emptyList()
        val candidates = view.clips.filter {
            if (sound) it.kind == ClipKind.Video || it.kind == ClipKind.Audio
            else it.kind == ClipKind.Video || it.kind == ClipKind.Image
        }
        return when (scope) {
            ApplyScope.Clip -> listOf(clip)
            ApplyScope.Track -> candidates.filter { it.trackId == clip.trackId }
            ApplyScope.Film -> candidates
        }
    }

    fun setVolume(scope: ApplyScope, volume: Double) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true)
        if (targets.isEmpty()) return
        change("音量") {
            val view = apply(
                Commands.batch(targets.map { Commands.updateClip(it.id, JSONObject().put("volume", volume)) }),
            )
            if (scope != ApplyScope.Clip) say("已把${scope.spoken}的 ${targets.size} 段声音调到 ${(volume * 100).toInt()}%。")
            view
        }
    }

    fun setPan(scope: ApplyScope, pan: Double) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true)
        if (targets.isEmpty()) return
        val value = pan.coerceIn(-1.0, 1.0)
        change("左右平衡") {
            val view = apply(
                Commands.batch(targets.map { Commands.updateClip(it.id, JSONObject().put("pan", value)) }),
            )
            if (scope != ApplyScope.Clip) say("已把${scope.spoken}的 ${targets.size} 段声音设为${panSpoken(value)}。")
            view
        }
    }

    /** One voice preset in place of the last, or the voice back: [packageId] null is the original. */
    fun setVoice(scope: ApplyScope, packageId: String?) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true)
        if (targets.isEmpty()) return
        val commands = targets.map { target ->
            val chain = target.filters.filter { it.id !in VOICE_IDS }.map { it.raw }.toMutableList()
            if (packageId != null) chain += AppliedEffect.fresh(packageId)
            Commands.setChain(target.id, "filters", chain)
        }
        val name = packageId?.let { id -> VOICE_NAMES[id] } ?: "原声"
        change("音色") {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                say(if (packageId == null) "已恢复原声。" else "音色已换成$name。")
            }
        }
    }

    fun setOpacity(scope: ApplyScope, opacity: Double) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = false).ifEmpty { listOf(clip) }
        val value = opacity.coerceIn(0.0, 1.0)
        val commands = targets.map { Commands.updateClip(it.id, JSONObject().put("opacity", value)) }
        change("不透明度") {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                if (scope != ApplyScope.Clip) say("已把${scope.spoken}的不透明度调到 ${(value * 100).toInt()}%。")
            }
        }
    }

    fun setFades(scope: ApplyScope, fadeIn: Double, fadeOut: Double) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true)
        if (targets.isEmpty()) return
        change("淡入淡出") {
            val view = apply(
                Commands.batch(
                    targets.map { target ->
                        // A ramp longer than half a clip would cross its middle.
                        val most = target.duration / 2
                        Commands.updateClip(
                            target.id,
                            JSONObject()
                                .put("fadeIn", fadeIn.coerceAtMost(most))
                                .put("fadeOut", fadeOut.coerceAtMost(most)),
                        )
                    },
                ),
            )
            if (scope != ApplyScope.Clip) say("已给${scope.spoken}的 ${targets.size} 段加淡入淡出。")
            view
        }
    }

    /** A crop, mask or animation patch ([ClipLook.kt]) onto the selected clip: one undo step. */
    fun setLook(label: String, patch: JSONObject) {
        val clip = selectedClip() ?: return
        change(label) { apply(Commands.updateClip(clip.id, patch)) }
    }

    /** The same look change over a scope: a clip's crop over its lane or the film. */
    fun setLook(scope: ApplyScope, label: String, patch: JSONObject) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = false).ifEmpty { listOf(clip) }
        val commands = targets.map { Commands.updateClip(it.id, patch) }
        change(label) {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                if (scope != ApplyScope.Clip) say("已改${scope.spoken}的${label}。")
            }
        }
    }

    /** True when every clip covered by [scope] is currently muted. */
    fun isMutedForScope(scope: ApplyScope): Boolean {
        val clip = selectedClip() ?: return false
        val targets = scopedClips(scope, clip.id, sound = true).ifEmpty { listOf(clip) }
        return targets.all { it.muted }
    }

    fun toggleMute(scope: ApplyScope = ApplyScope.Clip) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = true).ifEmpty { listOf(clip) }
        val muted = !targets.all { it.muted }
        change(if (muted) "静音" else "取消静音") {
            val view = apply(
                Commands.batch(targets.map { Commands.updateClip(it.id, JSONObject().put("muted", muted)) }),
            )
            if (scope != ApplyScope.Clip) say(if (muted) "已把${scope.spoken}的 ${targets.size} 段静音。" else "已把${scope.spoken}的 ${targets.size} 段取消静音。")
            view
        }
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

    fun flip(scope: ApplyScope = ApplyScope.Clip) {
        val clip = selectedClip() ?: return
        val targets = scopedClips(scope, clip.id, sound = false).ifEmpty { listOf(clip) }
        val commands = targets.map { Commands.updateClip(it.id, JSONObject().put("flipH", !it.flipH)) }
        change("翻转") {
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands)).also {
                if (scope != ApplyScope.Clip) say("已把${scope.spoken}的 ${commands.size} 段画面水平翻转。")
            }
        }
    }

    /**
     * A picture placed on the preview: `setClipTransform`, one undo step
     * at the end of the gesture. Scale over the fitted size, offsets as
     * fractions of the frame, clockwise degrees. A wider scope writes the
     * same placement onto the clips there; keys stay on the named clip.
     */
    fun setTransform(
        clipId: String,
        scale: Double,
        offsetX: Double,
        offsetY: Double,
        rotation: Double,
        scope: ApplyScope = ApplyScope.Clip,
    ) {
        val clip = _ui.value.view?.clip(clipId)
        val targets = scopedClips(scope, clipId, sound = false).ifEmpty { listOfNotNull(clip) }
        change("移动") {
            val commands = targets.map { Commands.setClipTransform(it.id, scale, offsetX, offsetY, rotation) }.toMutableList()
            // A keyed number plays its keys, not the base: a drag keys the playhead too.
            if (clip != null && clip.duration > 0) {
                val at = (playhead.value - clip.start) / clip.duration
                if (at in 0.0..1.0) {
                    val values = linkedMapOf(
                        "scale" to scale, "offsetX" to offsetX, "offsetY" to offsetY, "rotation" to rotation,
                    )
                    for ((property, value) in values) {
                        if (!clip.keys[property].isNullOrEmpty()) {
                            commands += Commands.setClipKey(clipId, property, at, value)
                        }
                    }
                }
            }
            apply(if (commands.size == 1) commands[0] else Commands.batch(commands))
        }
    }

    fun resetTransform(scope: ApplyScope = ApplyScope.Clip) {
        val clip = selectedClip() ?: return
        setTransform(clip.id, 1.0, 0.0, 0.0, 0.0, scope)
    }

    /**
     * The keyframe diamond: the selected clip's placement and opacity keyed
     * where the playhead is, or those keys taken off when it already sits
     * on one.
     */
    fun toggleKeyframe() {
        val clip = selectedClip() ?: return
        if (clip.duration <= 0) return
        val at = ((playhead.value - clip.start) / clip.duration).coerceIn(0.0, 1.0)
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

    /** The five numbers a clip's keys can ride on, by the names the engine uses. */
    private fun keyable(clip: Clip): Map<String, Double> = mapOf(
        "scale" to clip.scale, "offsetX" to clip.offsetX, "offsetY" to clip.offsetY,
        "rotation" to clip.rotation, "opacity" to clip.opacity,
    )

    /** One property keyed where the playhead is (or its key there taken off). */
    fun toggleOneKey(property: String, ease: JSONArray?) {
        val clip = selectedClip() ?: return
        if (clip.duration <= 0) return
        val value = keyable(clip)[property] ?: return
        val at = ((playhead.value - clip.start) / clip.duration).coerceIn(0.0, 1.0)
        val tolerance = 0.5 / ((_ui.value.view?.fps ?: 30.0) * clip.duration)
        val existing = clip.keys[property].orEmpty().firstOrNull { kotlin.math.abs(it - at) <= tolerance }
        if (existing != null) {
            change("关键帧") { apply(Commands.clearClipKey(clip.id, property, existing)) }
        } else {
            change("关键帧") { apply(Commands.setClipKey(clip.id, property, at, value, ease)) }
        }
    }

    /** Every key of one property off: it goes back to its constant value. */
    fun clearKeysOf(property: String) {
        val clip = selectedClip() ?: return
        if (clip.keys[property].isNullOrEmpty()) return
        change("关键帧") { apply(Commands.clearClipKeys(clip.id, property)) }
    }

    /** The frame's shape: `project.setVideo`, the rate kept. */
    fun setAspect(width: Int, height: Int) {
        manualAspect = true
        val view = _ui.value.view ?: return
        if (view.width == width && view.height == height) return
        change("画幅") { api.setVideo(path, width, height, view.rateNum, view.rateDen) }
    }

    /** Matches canvas aspect ratio to the first visual clip when the project had no prior visuals and user didn't pick manually. */
    private suspend fun maybeAutoMatchCanvas(current: ProjectView, mediaIds: List<String>, hadVisualBefore: Boolean): ProjectView {
        if (hadVisualBefore || manualAspect) return current
        val first = mediaIds.firstNotNullOfOrNull { id ->
            current.media.firstOrNull { it.id == id && it.width > 0 && it.height > 0 }
        } ?: return current
        val target = autoCanvasSize(first.width, first.height) ?: return current
        if (target.first == current.width && target.second == current.height) return current
        return runCatching {
            api.setVideo(path, target.first, target.second, current.rateNum, current.rateDen)
        }.getOrDefault(current)
    }

    fun setBackground(background: JSONObject) {
        val view = _ui.value.view ?: return
        change("背景") { apply(Commands.setTimelineBackground(view.timelineId, background)) }
    }

    /** A picture from the phone as the background: copied into the bin, then named there. */
    fun setBackgroundPicture(uri: Uri?) {
        if (uri == null) return
        val view = _ui.value.view ?: return
        change("背景") {
            val file = withContext(Dispatchers.IO) { copyIn(uri).file }
            val after = api.import(path, file.absolutePath)
            val mediaId = after.createdId
                ?: after.media.firstOrNull { it.path == file.absolutePath || File(it.path).name == file.name }?.id
                ?: return@change after
            apply(Commands.setTimelineBackground(view.timelineId, JSONObject().put("kind", "image").put("mediaId", mediaId)))
        }
    }

    fun rename(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        change("重命名") {
            api.rename(path, clean)
            api.get(path)
        }
    }

    /**
     * The clip under the playhead on [trackId], selected: the Edit tool.
     * With no track named, the pictures come first and the hidden
     * treatments are never picked: they cannot show as selected. A
     * playhead in a gap selects nothing and says so, rather than
     * jumping to a neighbouring clip.
     */
    fun selectAtPlayhead(trackId: String?) {
        val view = _ui.value.view ?: return
        val visible = view.withoutSoundLayers()
        val at = playhead.value
        fun pick(clips: List<Clip>): Clip? =
            clips.firstOrNull { at >= it.start && at < it.end }
        val lane = visible.clips.filter { trackId == null || it.trackId == trackId }
        val mainId = visible.tracks.getOrNull(mainTrackIndex(visible))?.id
        val chosen = pick(if (trackId == null) lane.filter { it.trackId == mainId } else lane)
            ?: pick(lane)
        if (chosen == null) {
            if (view.clips.isEmpty()) say("时间轴上还没有片段。") else say("预览这里没有片段。")
            return
        }
        select(chosen.id)
    }

    /** A new title at the playhead, or the selected one restyled, from its whole [style]. */
    fun saveText(clipId: String?, style: JSONObject) {
        val content = style.optString("content")
        if (content.isBlank()) return
        val existing = _ui.value.view?.clip(clipId)
        val lane = existing?.let { clip -> _ui.value.view?.tracks?.firstOrNull { it.id == clip.trackId } }
        val captions = lane?.captions
        liveTexts.tryReceive()
        change("文字") {
            liveTexts.tryReceive()
            if (existing != null && liveTextClipId == existing.id && liveTextPreviewCount > 0) {
                val steps = liveTextPreviewCount
                liveTextPreviewCount = 0
                liveTextClipId = null
                repeat(steps) { api.undo(path) }
            }
            if (existing != null && lane != null && captions != null) {
                // A caption's words are its own. Its lane's look is edited only
                // in the caption workbench, so no text edit can restyle the lane.
                val words = Commands.updateClip(existing.id, JSONObject().put("text", JSONObject(style.toString())))
                apply(words)
            } else if (existing != null) {
                apply(Commands.updateClip(existing.id, JSONObject().put("text", JSONObject(style.toString()))))
            } else {
                // A new title goes on a text lane: the one that already holds titles, or a new one.
                val snapshot = _ui.value.view
                val textTrack = snapshot?.tracks?.firstOrNull { track ->
                    val clips = snapshot.clips.filter { it.trackId == track.id }
                    track.captions == null && clips.isNotEmpty() && clips.all { it.kind == ClipKind.Text }
                }
                val trackId = textTrack?.id ?: apply(Commands.addTrack(bottom = false)).createdId
                val view = apply(Commands.addTextClip(playhead.value, JSONObject(style.toString()).put("content", content), trackId = trackId))
                view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
                view
            }
        }
    }

    /** A caption's words, its look left as it is: the lane restyles every caption, a line only rewrites itself. */
    fun setCaptionText(clipId: String, content: String) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        if (clip.kind != ClipKind.Text || content.isBlank()) return
        val style = clip.text
        val fontSize = style?.optDouble("fontSize", 0.07) ?: 0.07
        val color = style?.optString("color", "#ffffff") ?: "#ffffff"
        change("修改字幕") {
            apply(Commands.updateClip(clipId, JSONObject().put("text", Commands.textStyle(content, fontSize, color, style))))
        }
    }

    /** Partial emphasis inside one caption: character runs with their own colour and weight; an empty list clears them. */
    fun setCaptionRuns(clipId: String, runs: JSONArray) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        if (clip.kind != ClipKind.Text) return
        val style = JSONObject(clip.text?.toString() ?: "{}").put("runs", runs)
        change("局部强调") { apply(Commands.updateClip(clipId, JSONObject().put("text", style))) }
    }

    /** Takes one caption off its lane; the lines after it keep their times. */
    fun deleteCaption(clipId: String) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        if (view.tracks.firstOrNull { it.id == clip.trackId }?.captions == null) return
        change("删除字幕") { apply(Commands.removeClips(listOf(clipId), ripple = false)) }
    }

    /** Every caption on every caption lane, gone in one undo step; pictures and sound stay. */
    fun deleteAllCaptions() {
        val view = _ui.value.view ?: return
        val lanes = view.tracks.filter { it.captions != null }.map { it.id }.toSet()
        val ids = view.clips.filter { it.kind == ClipKind.Text && it.trackId in lanes }.map { it.id }
        if (ids.isEmpty()) {
            say("没有字幕可删。")
            return
        }
        change("删除全部字幕") {
            val after = apply(Commands.removeClips(ids, ripple = false))
            say("已删除 ${ids.size} 句字幕。")
            after
        }
    }

    /**
     * One caption and the picture under it: its span taken out of every
     * lane, what follows pulled onto the cut.
     */
    fun cutCaptionSpan(clipId: String) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        if (view.tracks.firstOrNull { it.id == clip.trackId }?.captions == null) return
        change("剪掉这句") { apply(Commands.cutRange(clip.start, clip.end)) }
    }

    /** A caption lane's look: its style and where it sits; every caption on it restyled, one undo step. */
    fun setCaptionLook(trackId: String, style: JSONObject, offsetY: Double? = null) {
        val lane = _ui.value.view?.tracks?.firstOrNull { it.id == trackId } ?: return
        val look = JSONObject(lane.captions?.toString() ?: "{}").put("style", JSONObject(style.toString()))
        if (offsetY != null) look.put("offsetY", offsetY)
        change("字幕样式") { apply(Commands.setCaptionLook(trackId, look)) }
    }

    /** A caption moved to [start], its length kept. */
    fun moveCaption(clipId: String, start: Double) {
        val view = _ui.value.view ?: return
        val clip = view.clip(clipId) ?: return
        val to = start.coerceAtLeast(0.0)
        if (kotlin.math.abs(to - clip.start) < 1e-3) return
        // A move onto another line's span would land on a lane above and drop out of the caption list.
        val end = to + clip.duration
        val clash = view.clips.any {
            it.id != clipId && it.trackId == clip.trackId &&
                it.start < end - 1e-3 && to < it.end - 1e-3
        }
        if (clash) {
            say("会和这一句重叠，先挪开或缩一句。")
            return
        }
        change("字幕时间") { apply(Commands.moveClips(listOf(Triple(clipId, to, clip.trackId)))) }
    }

    /** A caption's length to [duration] seconds, at least a fifth of one. */
    fun resizeCaption(clipId: String, duration: Double) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        val delta = duration.coerceAtLeast(0.2) - clip.duration
        if (kotlin.math.abs(delta) < 1e-3) return
        trim(clipId, "end", delta)
    }

    /** Two neighbouring captions become one: the first takes the second's words, runs, and its end (S-02). */
    fun mergeCaptions(firstId: String, secondId: String) {
        val a = _ui.value.view?.clip(firstId) ?: return
        val b = _ui.value.view?.clip(secondId) ?: return
        val firstText = a.text?.optString("content").orEmpty()
        val secondText = b.text?.optString("content").orEmpty()
        val words = listOf(firstText, secondText).filter { it.isNotBlank() }.joinToString("\n")
        val mergedRuns = mergeCaptionRuns(
            firstText = firstText,
            firstRuns = a.text?.optJSONArray("runs"),
            secondText = secondText,
            secondRuns = b.text?.optJSONArray("runs"),
            separator = "\n",
        )
        val style = JSONObject(a.text?.toString() ?: "{}")
            .put("content", words)
            .put("runs", mergedRuns)
        val extend = b.end - a.end
        change("合并字幕") {
            apply(
                Commands.batch(
                    listOf(
                        Commands.updateClip(a.id, JSONObject().put("text", style)),
                        // The second goes first, so the first never overlaps it.
                        Commands.removeClips(listOf(b.id), ripple = false),
                        Commands.trimClip(a.id, "end", extend, ripple = false),
                    ),
                ),
            )
        }
    }

    /** A caption cut in two where the playhead is; both halves keep its words and look. */
    fun splitCaption(clipId: String, at: Double) {
        val clip = _ui.value.view?.clip(clipId) ?: return
        if (at <= clip.start + 0.05 || at >= clip.end - 0.05) {
            say("播放位置要在这句字幕中间才能分开。")
            return
        }
        change("分割字幕") { apply(Commands.splitClips(listOf(clipId), at)) }
    }

    /**
     * Every caption holding more than one sentence becomes one cue per
     * sentence, its span shared by the pieces' lengths; one undo step.
     */
    fun resegmentCaptions() {
        val view = _ui.value.view ?: return
        val lanes = view.tracks.filter { it.captions != null }.map { it.id }.toSet()
        val ops = mutableListOf<JSONObject>()
        var changed = 0
        for (clip in view.clips.filter { it.kind == ClipKind.Text && it.trackId in lanes }) {
            val content = clip.text?.optString("content").orEmpty().trim()
            val parts = captionSentences(content)
            if (parts.size < 2) continue
            val weights = parts.map { it.length.coerceAtLeast(1) }
            val total = weights.sum().toDouble()
            val lengths = weights.map { clip.duration * it / total }
            if (lengths.any { it < 0.2 }) continue
            val style = JSONObject(clip.text?.toString() ?: "{}")
            val splitRuns = remapRunsForResegment(content, parts, clip.text?.optJSONArray("runs"))
            ops += Commands.trimClip(clip.id, "end", lengths[0] - clip.duration, ripple = false)
            ops += Commands.updateClip(clip.id, JSONObject().put("text", JSONObject(style.toString()).put("content", parts[0]).put("runs", splitRuns[0])))
            // A couple of milliseconds between pieces: their seconds meet exactly,
            // but tick rounding at the same instant could overlap them onto other lanes.
            val gap = 0.002
            var cursor = clip.start + lengths[0] + gap
            for (i in 1 until parts.size) {
                val piece = JSONObject(style.toString()).put("content", parts[i]).put("runs", splitRuns[i])
                val len = (lengths[i] - gap).coerceAtLeast(0.05)
                ops += Commands.addTextClip(cursor, piece, duration = len, trackId = clip.trackId)
                cursor += len + gap
            }
            changed++
        }
        if (ops.isEmpty()) {
            say(if (changed == 0) "没有能再断开的句子。" else "句子都已经是一句一条。")
            return
        }
        change("按标点断句") {
            apply(Commands.batch(ops)).also { say("已按标点拆分 $changed 句字幕。") }
        }
    }

    /**
     * The stretches of the main lane's own sound that are quiet enough to
     * take out, read from the files' waveforms rather than from the
     * captions. [onlyClip] keeps the search to one clip; [decibels] is the
     * level a stretch must stay under, [minPause] how long it must last and
     * [keep] the breath left at each side of a cut. Sound is read from
     * unmuted video clips only: a muted picture was muted on purpose, and a
     * music lane is not a pause.
     */
    suspend fun findSilence(
        onlyClip: String?,
        decibels: Double,
        minPause: Double,
        keep: Double = TalkCut.DEFAULT_KEEP,
    ): SilenceFound {
        val view = _ui.value.view ?: return SilenceFound(emptyList())
        val lane = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return SilenceFound(emptyList())
        val sources = view.clips
            .filter { it.trackId == lane && it.kind == ClipKind.Video && !it.muted }
            .filter { onlyClip == null || it.id == onlyClip }
            .sortedBy { it.start }
            .mapNotNull { clip ->
                val file = view.mediaOf(clip)?.path ?: return@mapNotNull null
                Silence.Source(
                    file = file,
                    start = clip.start,
                    duration = clip.duration,
                    sourceStart = clip.sourceStart,
                    speed = clip.speed.takeIf { it > 0.0 } ?: 1.0,
                    curved = clip.speedCurve.isNotEmpty(),
                )
            }
        if (sources.isEmpty()) return SilenceFound(emptyList())
        // One ask a file: the engine keeps the waveform beside the project.
        val outlines = HashMap<String, Peaks?>()
        for (source in sources) {
            if (source.file in outlines) continue
            outlines[source.file] = try {
                api.mediaPeaks(path, source.file, perSecond = 20)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A file with no sound has no silence worth cutting.
                null
            }
        }
        return SilenceFound(Silence.plan(sources, { outlines[it] }, Silence.amplitude(decibels), minPause, keep))
    }

    /**
     * [spans] taken out of every lane, their pictures with them, back to
     * front so each cut's times stay true; one undo step, then [done] said.
     * [onResult] receives true only when the engine committed the cut (F-13).
     */
    fun cutRanges(
        label: String,
        spans: List<Pair<Double, Double>>,
        done: String,
        onResult: (Boolean) -> Unit = {},
    ) {
        if (spans.isEmpty()) {
            onResult(false)
            return
        }
        val runs = merged(spans).sortedByDescending { it.first }
        change(label, onResult = onResult) {
            val view = apply(Commands.batch(runs.map { (from, to) -> Commands.cutRange(from, to) }))
            say(done)
            view
        }
    }

    /** Spans in order with the ones that touch or overlap joined: one cut each. */
    private fun merged(spans: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val out = mutableListOf<Pair<Double, Double>>()
        for ((from, to) in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && from <= last.second + 0.02) out[out.lastIndex] = last.first to maxOf(last.second, to)
            else out += from to to
        }
        return out
    }

    /** Half-width letters and digits widened back, Chinese punctuation made full, stray spaces squeezed. */
    fun tidyCaptions() {
        val view = _ui.value.view ?: return
        val lanes = view.tracks.filter { it.captions != null }.map { it.id }.toSet()
        var resetRuns = 0
        val edits = view.clips
            .filter { it.kind == ClipKind.Text && it.trackId in lanes }
            .mapNotNull { clip ->
                val content = clip.text?.optString("content").orEmpty()
                val tidied = tidyPunctuation(content)
                if (tidied.isBlank() || tidied == content) return@mapNotNull null
                val hadRuns = (clip.text?.optJSONArray("runs")?.length() ?: 0) > 0
                if (hadRuns) resetRuns++
                val next = JSONObject(clip.text.toString()).put("content", tidied).put("runs", JSONArray())
                Commands.updateClip(clip.id, JSONObject().put("text", next))
            }
        if (edits.isEmpty()) {
            say("标点已经是干净的。")
            return
        }
        change("清理标点") {
            apply(Commands.batch(edits)).also {
                val note = if (resetRuns > 0) "（其中 $resetRuns 句的局部高亮已重置，可在整理页重新批量高亮）" else ""
                say("已清理 ${edits.size} 句字幕标点$note。")
            }
        }
    }

    /** Every caption line containing [find], rewritten with emphasis runs preserved (S-02), one undo step. */
    fun replaceInCaptions(find: String, replacement: String) {
        if (find.isEmpty()) return
        val view = _ui.value.view ?: return
        val lanes = view.tracks.filter { it.captions != null }.map { it.id }.toSet()
        val edits = view.clips
            .filter { it.kind == ClipKind.Text && it.trackId in lanes }
            .mapNotNull { clip ->
                val content = clip.text?.optString("content").orEmpty()
                if (!content.contains(find)) return@mapNotNull null
                val remapped = remapRunsForReplace(content, find, replacement, clip.text?.optJSONArray("runs"))
                val next = JSONObject(clip.text.toString())
                    .put("content", content.replace(find, replacement))
                    .put("runs", remapped)
                Commands.updateClip(clip.id, JSONObject().put("text", next))
            }
        if (edits.isEmpty()) {
            say("没有找到“$find”。")
            return
        }
        change("替换字幕") {
            apply(Commands.batch(edits)).also { say("已替换 ${edits.size} 句字幕中的“$find”。") }
        }
    }

    /**
     * F-W9: Batch-emphasizes matching keywords, numbers/percentages, and/or
     * quoted phrases across every caption line in one undo step.
     */
    fun highlightCaptions(
        keywords: List<String>,
        highlightNumbers: Boolean,
        highlightQuotes: Boolean,
        color: String = "#ffd60a",
        bold: Boolean = true,
    ) {
        if (keywords.isEmpty() && !highlightNumbers && !highlightQuotes) {
            say("请输入关键词，或勾选数字、引号后再高亮。")
            return
        }
        val view = _ui.value.view ?: return
        val lanes = view.tracks.filter { it.captions != null }.map { it.id }.toSet()
        var matchedLines = 0
        var matchedSpans = 0
        val edits = view.clips
            .filter { it.kind == ClipKind.Text && it.trackId in lanes }
            .mapNotNull { clip ->
                val content = clip.text?.optString("content").orEmpty()
                val spans = findHighlightSpans(content, keywords, highlightNumbers, highlightQuotes)
                if (spans.isEmpty()) return@mapNotNull null
                matchedLines += 1
                matchedSpans += spans.size
                val runs = JSONArray()
                for (span in spans) {
                    val run = JSONObject()
                        .put("start", span.start)
                        .put("end", span.end)
                        .put("color", color)
                    if (bold) run.put("fontWeight", 900.0)
                    runs.put(run)
                }
                val next = JSONObject(clip.text?.toString() ?: "{}").put("runs", runs)
                Commands.updateClip(clip.id, JSONObject().put("text", next))
            }
        if (edits.isEmpty()) {
            say("整条字幕轨里没有找到可高亮的匹配内容。")
            return
        }
        change("批量高亮字幕") {
            apply(Commands.batch(edits)).also {
                say("已高亮 $matchedLines 句中的 $matchedSpans 处重点，一步撤销。")
            }
        }
    }

    /** Clears per-word emphasis runs across every caption line in one undo step. */
    fun clearCaptionHighlights() {
        val view = _ui.value.view ?: return
        val lanes = view.tracks.filter { it.captions != null }.map { it.id }.toSet()
        val edits = view.clips
            .filter { it.kind == ClipKind.Text && it.trackId in lanes }
            .mapNotNull { clip ->
                val existing = clip.text?.optJSONArray("runs")
                if (existing == null || existing.length() == 0) return@mapNotNull null
                val next = JSONObject(clip.text.toString()).put("runs", JSONArray())
                Commands.updateClip(clip.id, JSONObject().put("text", next))
            }
        if (edits.isEmpty()) {
            say("字幕目前没有设置局部高亮。")
            return
        }
        change("清除字幕高亮") {
            apply(Commands.batch(edits)).also {
                say("已清除 ${edits.size} 句字幕的局部高亮。")
            }
        }
    }

    /** Reloads shape sticker cards (with error state for retry UI). */
    fun reloadStickers() {
        viewModelScope.launch {
            _ui.update { it.copy(stickersError = null) }
            try {
                val cards = api.shapes()
                _ui.update { it.copy(stickers = cards, stickersError = null) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "shapes.list failed", error)
                _ui.update { it.copy(stickersError = error.message ?: "贴纸加载失败。") }
            }
        }
    }

    /** F-W11: Saves the current project as a reusable template bundle (`template.save`). */
    fun saveAsTemplate(name: String, onDone: (Boolean) -> Unit = {}) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            say("请输入模板名称。")
            onDone(false)
            return
        }
        viewModelScope.launch {
            var ok = false
            edits.withLock {
                try {
                    runCatching { api.save(path) }
                    val saved = api.saveTemplate(path, trimmed)
                    say("已存为模板「${saved.name}」，在首页「我的模板」可随时复用。")
                    ok = true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "template.save failed", error)
                    say(error.message ?: "保存模板失败。")
                }
            }
            onDone(ok)
        }
    }

    /** The families a title or caption can be set in. */
    suspend fun fontFamilies(): List<String> = api.fontFamilies()

    /** A SubRip file's cues onto the timeline as captions, one undo step. */
    fun importSrt(file: java.io.File, placement: String = "bottom", size: String = "medium") {
        // The edit runs off the caller's coroutine; the temp file must live until the engine has read it.
        edit("导入字幕") {
            val before = _ui.value.view?.let { v ->
                val lanes = v.tracks.filter { it.captions != null }.map { it.id }.toSet()
                v.clips.count { it.kind == ClipKind.Text && it.trackId in lanes }
            } ?: 0
            try {
                val after = api.captionsImportSrt(path, file.absolutePath, placement, size)
                val lanes = after.tracks.filter { it.captions != null }.map { it.id }.toSet()
                val added = after.clips.count { it.kind == ClipKind.Text && it.trackId in lanes } - before
                say(if (added > 0) "已导入 $added 句字幕。" else "已导入字幕文件。")
                after
            } finally {
                file.delete()
            }
        }
    }

    /** The timeline's captions to [file]; [done] says whether it was written. */
    fun exportSrt(file: java.io.File, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val written = try {
                api.captionsExportSrt(path, file.absolutePath)
                true
            } catch (error: Exception) {
                say(error.message ?: "导出字幕失败。")
                false
            }
            done(written)
        }
    }

    // -- cover --

    /** The frame under the playhead as the cover. */
    fun setCoverFrame() {
        val at = playhead.value
        change("封面") { apply(Commands.setCover(time = at)) }
    }

    /** A picture from the phone as the cover, copied in so the project keeps it. */
    fun setCoverPicture(uri: Uri?) {
        if (uri == null) return
        change("封面") {
            val file = withContext(Dispatchers.IO) { copyIn(uri).file }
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
            val view = apply(Commands.addShapeClip(playhead.value, card.style, name))
            view.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
            view
        }
    }

    /**
     * A built-in picture (a test card) into the bin and onto the main
     * track at the playhead, the clips after it pushed on; selected, and
     * one undo takes it back.
     */
    fun addPresetPicture(preset: Preset) {
        change("放入${preset.title}") {
            val file = withContext(Dispatchers.IO) { Presets.file(app, preset) }
            placePicturePreset(file)
        }
    }

    /** A plain colour at the project's canvas size: the same path, a picture made on the spot. */
    fun addSolidPicture(hex: String) {
        change("放入纯色画面") {
            val view = _ui.value.view ?: return@change null
            val file = withContext(Dispatchers.IO) { Presets.solid(app, hex, view.width, view.height) }
            placePicturePreset(file)
        }
    }

    /**
     * A built-in sound onto a sound lane at the playhead, named by what it
     * is; the engine picks or makes the lane and one undo takes it back.
     */
    fun addPresetSound(preset: Preset) {
        change("放入${preset.title}") {
            val file = withContext(Dispatchers.IO) { Presets.file(app, preset) }
            val landed = placeAudio(listOf(file.absolutePath), playhead.value, preset.title)
            landed.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
            landed
        }
    }

    /** Import by path (the preset file is already the app's own) and lay it at the playhead. */
    private suspend fun placePicturePreset(file: File): ProjectView {
        val imported = api.import(path, file.absolutePath)
        val mediaId = imported.createdId
            ?: imported.media.lastOrNull { it.path == file.absolutePath }?.id
            ?: return imported
        val mainId = imported.tracks.getOrNull(mainTrackIndex(imported))?.id
        val placed = apply(Commands.addClipsInSequence(listOf(mediaId), playhead.value, mainId))
        placed.createdId?.let { id -> _ui.update { it.copy(selected = id) } }
        return placed
    }

    private data class PreparedMedia(
        val files: List<File>,
        val unplaced: List<File>,
        val note: String,
    )

    private suspend fun prepareMedia(uris: List<Uri>, audio: Boolean, original: Boolean): PreparedMedia {
        val prepared = ArrayList<File>(uris.size)
        val unplaced = ArrayList<File>()
        var done = 0
        var compressed = 0
        var savedBytes = 0L
        var lastSmall: String? = null
        return coroutineScope {
            for ((index, uri) in uris.withIndex()) {
                ensureActive()
                val copy = withContext(Dispatchers.IO) { copyIn(uri) }
                var file = copy.file
                if (!copy.reused) unplaced += file
                if (!audio && !original && file.length() > ImportRules.OVER_BYTES) {
                    val size = withContext(Dispatchers.IO) { videoShownSize(file) }
                    if (size != null && ImportRules.needsCompress(file.length(), size.first, size.second)) {
                        _ui.update {
                            it.copy(importing = Importing(done, uris.size, "正在压缩到 1080p：${file.name}", 0f))
                        }
                        val before = file.length()
                        var told = -1f
                        val small = compressVideo(file, size) { fraction ->
                            if (fraction - told >= 0.01f || fraction >= 1f) {
                                told = fraction
                                _ui.update {
                                    it.copy(importing = Importing(done, uris.size, "正在压缩到 1080p：${file.name}", fraction))
                                }
                            }
                        }
                        if (small != null) {
                            if (!copy.reused) {
                                unplaced.remove(file)
                                runCatching { file.delete() }
                            }
                            savedBytes += (before - small.file.length()).coerceAtLeast(0)
                            file = small.file
                            unplaced += file
                            compressed += 1
                            lastSmall = "${small.width}×${small.height}"
                        }
                        ensureActive()
                    }
                }
                prepared += file
                done = index + 1
                _ui.update { it.copy(importing = Importing(done, uris.size, file.name)) }
            }
            val note = if (compressed > 0) "（$compressed 个压缩到 $lastSmall，省 ${sizeLabel(savedBytes)}）" else ""
            PreparedMedia(prepared, unplaced, note)
        }
    }

    /**
     * Picked files copied into the app's storage (the engine reads paths),
     * imported one by one in the order picked, then laid down as one run:
     * pictures after the last picture, sound at the playhead, or, given
     * [insertAt] on the main track, there with the clips after it pushed on.
     */
    fun import(uris: List<Uri>, audio: Boolean, original: Boolean = false, insertAt: Double? = null) {
        if (uris.isEmpty() || closed) return
        importJob?.cancel()
        _ui.update { it.copy(importing = Importing(0, uris.size, "")) }
        importJob = viewModelScope.launch {
            var landed = 0
            var committed = false
            val unplaced = ArrayList<File>()
            try {
                val prep = prepareMedia(uris, audio, original)
                unplaced += prep.unplaced
                ensureActive()
                if (closed) {
                    unplaced.forEach { runCatching { it.delete() } }
                    _ui.update { it.copy(importing = null) }
                    return@launch
                }
                edits.withLock {
                    if (closed) {
                        _ui.update { it.copy(importing = null) }
                        return@withLock
                    }
                    var view: ProjectView? = _ui.value.view
                    val hadVisualBefore = view?.clips?.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image } == true
                    val ids = mutableListOf<String>()
                    val soundFiles = mutableListOf<String>()
                    for (file in prep.files) {
                        ensureActive()
                        if (closed) return@withLock
                        if (audio) {
                            soundFiles += file.absolutePath
                        } else {
                            val after = api.import(path, file.absolutePath)
                            unplaced.remove(file)
                            view = after
                            val id = after.createdId ?: after.media.firstOrNull { it.path == file.absolutePath || File(it.path).name == file.name }?.id
                            if (id != null) {
                                ids += id
                                landed += 1
                            }
                        }
                    }
                    if (ids.isEmpty() && soundFiles.isEmpty()) {
                        _ui.update { it.copy(importing = null) }
                        return@withLock
                    }
                    val start = when {
                        audio -> playhead.value
                        insertAt != null -> insertAt
                        else -> view?.pictureEnd ?: 0.0
                    }
                    val mainId = view?.let { v -> v.tracks.getOrNull(mainTrackIndex(v))?.id }
                    val rawPlaced = if (audio) {
                        placeAudio(soundFiles, start, null)
                    } else {
                        apply(Commands.addClipsInSequence(ids, start, if (insertAt != null) mainId else null))
                    }
                    val placed = if (audio) rawPlaced else maybeAutoMatchCanvas(rawPlaced, ids, hadVisualBefore)
                    committed = true
                    unplaced.clear()
                    landed = if (audio) soundFiles.size else ids.size
                    withContext(Dispatchers.IO) { preview?.refresh() }
                    scheduleAutoSave()
                    if (!audio) ensureProxiesIfEnabled()
                    _ui.update { it.copy(view = placed, importing = null) }
                    say("已导入 $landed 个素材${prep.note}")
                }
            } catch (error: CancellationException) {
                if (!committed) unplaced.forEach { runCatching { it.delete() } }
                if (landed > 0 && !closed) scheduleAutoSave()
                _ui.update { it.copy(importing = null) }
                if (!closed) say(if (landed > 0) "已取消，已导入 $landed 个" else "已取消，没有导入")
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "import failed", error)
                if (!committed) unplaced.forEach { runCatching { it.delete() } }
                _ui.update { it.copy(importing = null) }
                if (!closed) say(error.message ?: "导入未成功。")
            }
        }
    }

    private fun ensureProxiesIfEnabled() {
        if (highRam && EditorPrefs.autoProxyPreview(getApplication())) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { api.projectEnsureProxies(path) } }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    /**
     * Picked pictures over the main track: prepared outside the edit lock with
     * progress, cancellation and 4K compression (P0-4), then placed onto a new
     * overlay lane at [insertAt] (or current playhead) in a single undo step.
     */
    fun importOverlay(uris: List<Uri>, original: Boolean = false, insertAt: Double? = null) {
        if (uris.isEmpty() || closed) return
        importJob?.cancel()
        importJob = viewModelScope.launch {
            _ui.update { it.copy(importing = Importing(0, uris.size, "")) }
            var committed = false
            val unplaced = ArrayList<File>()
            try {
                val prep = prepareMedia(uris, audio = false, original = original)
                unplaced += prep.unplaced
                ensureActive()
                if (closed) {
                    unplaced.forEach { runCatching { it.delete() } }
                    _ui.update { it.copy(importing = null) }
                    return@launch
                }
                edits.withLock {
                    if (closed) {
                        _ui.update { it.copy(importing = null) }
                        return@withLock
                    }
                    var view: ProjectView? = _ui.value.view
                    val hadVisualBefore = view?.clips?.any { it.kind == ClipKind.Video || it.kind == ClipKind.Image } == true
                    var lastCreated: String? = null
                    val at = insertAt ?: playhead.value
                    val mediaIds = ArrayList<String>(prep.files.size)
                    for (file in prep.files) {
                        ensureActive()
                        if (closed) return@withLock
                        val after = api.import(path, file.absolutePath)
                        unplaced.remove(file)
                        view = after
                        val id = after.createdId ?: after.media.firstOrNull { it.path == file.absolutePath || File(it.path).name == file.name }?.id
                        if (id != null) mediaIds += id
                    }
                    if (mediaIds.isEmpty()) {
                        _ui.update { it.copy(importing = null) }
                        return@withLock
                    }
                    val afterTrack = apply(Commands.addTrack(bottom = false))
                    val trackId = afterTrack.createdId ?: afterTrack.tracks.lastOrNull()?.id
                    val placedOverlay = if (trackId != null) {
                        apply(Commands.addClipsInSequence(mediaIds, at, trackId = trackId, ripple = false))
                    } else {
                        afterTrack
                    }
                    lastCreated = placedOverlay.createdId
                    view = maybeAutoMatchCanvas(placedOverlay, mediaIds, hadVisualBefore)
                    committed = true
                    unplaced.clear()
                    withContext(Dispatchers.IO) { preview?.refresh() }
                    scheduleAutoSave()
                    ensureProxiesIfEnabled()
                    _ui.update { it.copy(view = view ?: it.view, selected = lastCreated ?: it.selected, importing = null) }
                    say("已添加 ${mediaIds.size} 个画中画素材${prep.note}")
                }
            } catch (error: CancellationException) {
                if (!committed) unplaced.forEach { runCatching { it.delete() } }
                _ui.update { it.copy(importing = null) }
                if (!closed) say("已取消画中画导入")
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "importOverlay failed", error)
                if (!committed) unplaced.forEach { runCatching { it.delete() } }
                _ui.update { it.copy(importing = null) }
                if (!closed) say(error.message ?: "画中画导入未成功。")
            }
        }
    }

    /** A copy in the bin: the file, and whether it was already there. */
    private data class CopyResult(val file: File, val reused: Boolean)

    private fun copyIn(uri: Uri): CopyResult {
        val resolver = getApplication<Application>().contentResolver
        var name = "picked-${System.currentTimeMillis()}"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0) ?: name
                size = if (it.isNull(1)) -1L else it.getLong(1)
            }
        }
        val safe = safeFileName(name)
        if (size > 0) {
            // Picking the same file again reuses the copy already in the bin:
            // the same length and the same bytes at both ends. Every candidate
            // is tried, not just the first.
            val same = app.mediaDir.listFiles()
                ?.filter { it.isFile && it.length() == size && it.name.endsWith("-$safe") }
                ?.firstOrNull { sameContent(uri, it) }
            if (same != null) return CopyResult(same, reused = true)
        }
        // Each new pick its own file, written beside the target and renamed
        // into place so a cancel or a crash leaves no half file in the bin.
        val target = File(app.mediaDir, "${System.currentTimeMillis()}-$safe")
        val temporary = File(app.mediaDir, "${target.name}.tmp")
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("无法打开文件 $uri")
            input.use { stream -> temporary.outputStream().use { stream.copyTo(it, 1 shl 20) } }
            if (!temporary.renameTo(target)) throw IOException("无法保存文件 $safe")
        } catch (error: Exception) {
            runCatching { temporary.delete() }
            throw error
        }
        return CopyResult(target, reused = false)
    }

    /** A name the file system and the engine's path parsing both take. */
    private fun safeFileName(name: String): String {
        val cleaned = name
            .map { character -> if (character in "\\/:*?\"<>|\u0000") '_' else character }
            .joinToString("")
            .trim()
            .ifBlank { "picked" }
        if (cleaned.toByteArray().size <= 180) return cleaned
        // A real extension is short and near the end; a dot early in the
        // name belongs to the name. Keeping the last dot of a long stem
        // as an "extension" used to leave no budget at all and never end.
        val dot = cleaned.lastIndexOf('.')
        val extension = if (dot > 0) {
            cleaned.substring(dot).takeIf { it.length in 2..9 && it.toByteArray().size <= 20 }
                ?: ""
        } else {
            ""
        }
        var stem = cleaned.removeSuffix(extension)
        val budget = (180 - extension.toByteArray().size).coerceAtLeast(1)
        while (stem.isNotEmpty() && stem.toByteArray().size > budget) stem = stem.dropLast(1)
        return (stem.ifEmpty { "picked" }) + extension
    }

    /** Same length and the same bytes at both ends: the same file, near enough. */
    private fun sameContent(uri: Uri, existing: File): Boolean = runCatching {
        val resolver = getApplication<Application>().contentResolver
        val freshHead = resolver.openInputStream(uri)?.use { headOf(it) } ?: return@runCatching false
        val wasHead = existing.inputStream().use { headOf(it) }
        if (!freshHead.contentEquals(wasHead)) return@runCatching false
        val keep = minOf(existing.length(), 256L * 1024).toInt()
        if (keep <= 0) return@runCatching true
        // Seek to the tail instead of reading the file through: this runs
        // before every import, and a duplicate of a 1.5 GB video used to
        // cost three gigabytes of I/O to compare 512 KB.
        val freshTail = resolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
            // A duplicate: the stream closes its own handle, and the
            // descriptor the resolver handed us closes its own.
            java.io.FileInputStream(descriptor.parcelFileDescriptor.dup().fileDescriptor).use { stream ->
                val base = if (descriptor.startOffset > 0) descriptor.startOffset else 0L
                stream.channel.position(base + existing.length() - keep)
                readFully(stream, keep)
            }
        } ?: return@runCatching false
        val wasTail = java.io.RandomAccessFile(existing, "r").use { file ->
            file.seek(existing.length() - keep)
            readFully(file, keep)
        }
        freshTail.contentEquals(wasTail)
    }.getOrDefault(false)

    private fun readFully(stream: java.io.InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var total = 0
        while (total < count) {
            val read = stream.read(out, total, count - total)
            if (read <= 0) break
            total += read
        }
        return out.copyOf(total)
    }

    private fun readFully(file: java.io.RandomAccessFile, count: Int): ByteArray {
        val out = ByteArray(count)
        var total = 0
        while (total < count) {
            val read = file.read(out, total, count - total)
            if (read <= 0) break
            total += read
        }
        return out.copyOf(total)
    }

    private fun headOf(stream: java.io.InputStream, max: Int = 256 * 1024): ByteArray {
        val out = ByteArray(max)
        var total = 0
        while (total < max) {
            val read = stream.read(out, total, max - total)
            if (read <= 0) break
            total += read
        }
        return out.copyOf(total)
    }

    // -- export --

    fun export(preset: ExportPreset, options: ExportOptions = ExportOptions()) {
        val view = _ui.value.view ?: return
        pause()
        saveJob?.cancel()
        viewModelScope.launch {
            // The document on disk first: what renders is what was saved.
            // The save and the start share the edit lock, so no change can
            // slip in between them.
            edits.withLock {
                try {
                    api.save(path)
                    lastAutoSave = SystemClock.uptimeMillis()
                    dirtySince = 0L
                } catch (error: Exception) {
                    Log.w(TAG, "save before export failed", error)
                }
                exports.start(path, view.name.ifBlank { "Concat" }, view.width, view.height, preset, options)
                    .onFailure { say(it.message ?: "导出没有启动。") }
            }
        }
    }

    // -- lifecycle --

    fun save() {
        if (closed) return
        saveJob?.cancel()
        app.scope.launch {
            edits.withLock {
                if (closed) return@withLock
                try {
                    api.save(path)
                    lastAutoSave = SystemClock.uptimeMillis()
                    dirtySince = 0L
                } catch (error: Exception) {
                    Log.w(TAG, "save failed", error)
                }
            }
        }
    }

    /**
     * A change landed: write once the edits pause for a breath, at most a
     * few seconds into a run of them, and never more often than a few
     * seconds apart. A crash loses at most this window, not the session.
     */
    private fun scheduleAutoSave() {
        if (closed) return
        val now = SystemClock.uptimeMillis()
        if (dirtySince == 0L) dirtySince = now
        saveJob?.cancel()
        val quiet = now + AUTO_SAVE_IDLE_MS
        val longest = dirtySince + AUTO_SAVE_MAX_WAIT_MS
        val gap = if (autoSaveFailures >= 3) AUTO_SAVE_RETRY_MS else AUTO_SAVE_MIN_GAP_MS
        val due = maxOf(minOf(quiet, longest), lastAutoSave + gap)
        saveJob = viewModelScope.launch {
            delay((due - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            if (closed) return@launch
            edits.withLock {
                if (closed) return@withLock
                val saved = withContext(Dispatchers.IO) { runCatching { api.save(path) } }
                lastAutoSave = SystemClock.uptimeMillis()
                if (saved.isSuccess) {
                    dirtySince = 0L
                    autoSaveFailures = 0
                } else {
                    // The document stays dirty and is tried again; a run of
                    // failures is worth telling the person about.
                    Log.w(TAG, "autosave failed", saved.exceptionOrNull())
                    autoSaveFailures += 1
                    if (autoSaveFailures == 3) say("自动保存失败，请检查手机存储空间。")
                    scheduleAutoSave()
                }
            }
        }
    }

    /** Back: save, close the project (or delete if untouched blank quick-tool project), let the preview go, then [done]. */
    fun close(done: () -> Unit, deleteIfUntouched: Boolean = false) {
        if (closed) return done()
        closed = true
        importJob?.cancel()
        saveJob?.cancel()
        val shown = preview
        preview = null
        val snapshot = _ui.value.view
        val shouldDelete = deleteIfUntouched &&
            snapshot != null &&
            snapshot.clips.isEmpty() &&
            snapshot.media.isEmpty() &&
            !snapshot.canUndo &&
            !snapshot.canRedo &&
            dirtySince == 0L
        viewModelScope.launch {
            // Let a change still running land before the last save: closing
            // under it would save half the edit.
            withContext(NonCancellable) {
                edits.withLock {
                    withContext(Dispatchers.IO) {
                        try {
                            shown?.pause()
                            shown?.release()
                            if (shouldDelete) {
                                api.close(path, save = false)
                                runCatching { java.io.File(path).deleteRecursively() }
                            } else {
                                writeCard()
                                api.close(path, save = true)
                            }
                        } catch (error: Exception) {
                            Log.w(TAG, "close failed", error)
                        }
                    }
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
        mediaSession.isActive = false
        mediaSession.release()
        abandonAudioFocus()
        val shown = preview
        preview = null
        if (shown != null) {
            app.scope.launch(Dispatchers.IO) {
                // The transport outlives this editor; stop it before the
                // preview goes, or it would play on over the next screen.
                runCatching { shown.pause() }
                shown.release()
            }
        }
    }

    /** What other screens (the speech sheet) want read out. */
    fun announce(message: String) = say(message)

    /**
     * Says what just happened. Two channels, each with its own switch in
     * Settings: the screen reader hears it through the app's invisible
     * announcement, and a system toast shows it on screen. A message never
     * throws: a closed screen or a full buffer loses words, not the edit.
     */
    fun say(message: String) {
        val context = getApplication<Application>()
        if (EditorPrefs.announce(context)) _announcements.tryEmit(message)
        if (EditorPrefs.toastHints(context)) {
            toastHandler.post {
                shownToast?.cancel()
                shownToast = Toast
                    .makeText(getApplication(), message, if (message.length > 10) Toast.LENGTH_LONG else Toast.LENGTH_SHORT)
                    .also { it.show() }
            }
        }
    }

    /** A line in the run's log, which Settings shares; nothing on screen. */
    private fun note(text: String) {
        runCatching { ConcatNative.note(text) }
    }
    private fun selectedClip() = _ui.value.view?.clip(_ui.value.selected)

    companion object {
        private const val TAG = "concat-editor"
        /** The names the speech sheet gives the clips it places. */
        private val SPEECH_CLIP_NAMES = setOf("朗读", "微软语音", "云端语音", "微软离线")
        /** How long the edits must pause before the first autosave. */
        private const val AUTO_SAVE_IDLE_MS = 1200L
        /** The most a run of edits may put off a save. */
        private const val AUTO_SAVE_MAX_WAIT_MS = 3000L
        /** The least time between two autosaves while edits keep coming. */
        private const val AUTO_SAVE_MIN_GAP_MS = 3000L
        /** Between tries once a run of saves has failed. */
        private const val AUTO_SAVE_RETRY_MS = 30_000L
        /** Vulkan, falling back to OpenGL ES inside the engine. */
        private const val MODE = "vulkan"
        /** The projects screen's card for a project: its frame and its facts, in its folder. */
        const val THUMBNAIL = ".concat-thumb.png"
        const val CARD = ".concat-card.json"
        /** The timeline's cover square, painted at this many pixels a side. */
        private const val COVER_SIDE = 160
    }
}


/**
 * Computes an even-aligned canvas resolution matching [sourceWidth]x[sourceHeight]:
 * snaps common ratios (9:16, 16:9, 1:1, 3:4, 4:3) to standard 1080p sizes, and
 * preserves non-standard ratios capped at short side 1080 / long side 1920.
 */
internal fun autoCanvasSize(sourceWidth: Int, sourceHeight: Int): Pair<Int, Int>? {
    if (sourceWidth <= 0 || sourceHeight <= 0) return null
    val ratio = sourceWidth.toDouble() / sourceHeight.toDouble()
    val presets = listOf(
        Triple(9.0 / 16.0, 1080, 1920),
        Triple(16.0 / 9.0, 1920, 1080),
        Triple(1.0, 1080, 1080),
        Triple(3.0 / 4.0, 1080, 1440),
        Triple(4.0 / 3.0, 1440, 1080),
    )
    for ((targetRatio, w, h) in presets) {
        if (kotlin.math.abs(ratio - targetRatio) / targetRatio <= 0.025) {
            return w to h
        }
    }
    val shortSide = minOf(sourceWidth, sourceHeight).toDouble()
    val longSide = maxOf(sourceWidth, sourceHeight).toDouble()
    val scale = minOf(1080.0 / shortSide, 1920.0 / longSide)
    val w = (kotlin.math.round(sourceWidth * scale).toInt() and 1.inv()).coerceAtLeast(2)
    val h = (kotlin.math.round(sourceHeight * scale).toInt() and 1.inv()).coerceAtLeast(2)
    return w to h
}
