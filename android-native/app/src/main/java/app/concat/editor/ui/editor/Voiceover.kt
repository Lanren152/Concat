// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.concat.editor.concat
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.DangerButton
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.SettingSwitchRow
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Spacing
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface VoiceoverState {
    data object Idle : VoiceoverState
    data class CountIn(val seconds: Int) : VoiceoverState
    data class Recording(val elapsed: Double, val level: Float) : VoiceoverState
}

data class VoiceoverUi(
    val state: VoiceoverState = VoiceoverState.Idle,
    val error: String? = null,
    val playMuted: Boolean = true,
)

/**
 * A voiceover from the microphone: a count-in of 3-2-1, then AAC in an
 * .m4a in the app's media folder through [MediaRecorder], its level read
 * twenty times a second for the meter; on Stop the file is imported and
 * placed where the playhead stood when recording began.
 */
class VoiceoverViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.concat
    private val _ui = MutableStateFlow(VoiceoverUi())
    val ui: StateFlow<VoiceoverUi> = _ui
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var at = 0.0
    private var session: Job? = null
    private var editorRef: EditorViewModel? = null
    private var mutedByUs = false
    private var playingByUs = false

    fun togglePlayMuted() = _ui.update { it.copy(playMuted = !it.playMuted) }

    private fun muteMedia() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (!am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                mutedByUs = true
            }
        }
    }

    private fun restoreMedia() {
        if (playingByUs) {
            playingByUs = false
            editorRef?.pause()
        }
        if (mutedByUs) {
            mutedByUs = false
            val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            runCatching { am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
        }
    }

    fun start(editor: EditorViewModel) {
        if (session?.isActive == true) return
        editorRef = editor
        editor.pause()
        at = editor.playhead.value
        val followSilent = _ui.value.playMuted
        session = viewModelScope.launch {
            for (n in 3 downTo 1) {
                _ui.update { it.copy(state = VoiceoverState.CountIn(n), error = null) }
                delay(1000)
            }
            val target = File(app.mediaDir, "voiceover-${System.currentTimeMillis()}.m4a")
            val made = try {
                newRecorder().apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(44_100)
                    setAudioEncodingBitRate(128_000)
                    setAudioChannels(1)
                    setOutputFile(target.absolutePath)
                    setOnErrorListener { _, what, extra ->
                        Log.w(TAG, "录音器出错 what=$what extra=$extra")
                        viewModelScope.launch {
                            finish()?.delete()
                            _ui.update { it.copy(state = VoiceoverState.Idle, error = "录音被系统中断，请重试。") }
                        }
                    }
                    prepare()
                    start()
                }
            } catch (error: Exception) {
                Log.e(TAG, "录音器无法启动", error)
                runCatching { target.delete() }
                _ui.update { it.copy(state = VoiceoverState.Idle, error = "麦克风无法启动。") }
                return@launch
            }
            recorder = made
            file = target
            if (followSilent) {
                muteMedia()
                playingByUs = true
                editor.setPlayingSilent(true)
            }
            val began = SystemClock.elapsedRealtime()
            while (recorder === made) {
                val level = try {
                    made.maxAmplitude / 32767f
                } catch (_: Exception) {
                    0f
                }
                _ui.update { it.copy(state = VoiceoverState.Recording((SystemClock.elapsedRealtime() - began) / 1000.0, level.coerceIn(0f, 1f))) }
                delay(50)
            }
        }
    }

    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(getApplication<Application>()) else @Suppress("DEPRECATION") MediaRecorder()

    /** Stops and keeps the take: onto the timeline. */
    fun stop(editor: EditorViewModel) {
        val take = finish() ?: return
        editor.placeSound(take.absolutePath, at, "配音")
    }

    /** Stops and throws the take (or the count-in) away. */
    fun discard() {
        finish()?.delete()
    }

    /** Called when the app goes to background (ON_PAUSE): saves active take or cancels count-in and restores volume. */
    fun onHostPause(editor: EditorViewModel) {
        when (_ui.value.state) {
            is VoiceoverState.Recording -> {
                val take = finish()
                if (take != null && take.length() > 0L) {
                    editor.placeSound(take.absolutePath, at, "配音")
                    editor.say("应用切到后台，已自动保存刚才的配音。")
                } else {
                    take?.delete()
                }
            }
            is VoiceoverState.CountIn -> discard()
            VoiceoverState.Idle -> restoreMedia()
        }
    }

    private fun finish(): File? {
        session?.cancel()
        session = null
        restoreMedia()
        val made = recorder
        recorder = null
        val take = file
        file = null
        _ui.update { it.copy(state = VoiceoverState.Idle) }
        if (made == null) return null
        return try {
            made.stop()
            take
        } catch (error: RuntimeException) {
            // Stopped before any sound was written: there is no take.
            Log.w(TAG, "没有录到内容就停止了", error)
            take?.delete()
            null
        } finally {
            made.release()
        }
    }

    override fun onCleared() {
        discard()
    }

    private companion object {
        const val TAG = "concat-voiceover"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceoverSheet(voiceover: VoiceoverViewModel, editor: EditorViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val ui by voiceover.ui.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voiceover.start(editor)
    }
    fun begin() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voiceover.start(editor)
        } else {
            ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    val close = {
        if (ui.state is VoiceoverState.Recording) {
            confirmDiscard = true
        } else {
            voiceover.discard()
            onDismiss()
        }
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("正在录音", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("现在关闭会丢弃正在录制的这段配音，确认丢弃吗？", style = ConcatType.bodySmall, color = ConcatColors.fgMuted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    voiceover.discard()
                    onDismiss()
                }) { Text("丢弃并关闭", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续录音") } },
        )
    }

    ToolPanel(
        "录音配音",
        onClose = close,
        onConfirm = {
            if (ui.state is VoiceoverState.Recording) {
                voiceover.stop(editor)
                onDismiss()
            } else {
                close()
            }
        },
        scroll = false,
        padding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        scope = "落在当前位置",
        footer = when (ui.state) {
            is VoiceoverState.CountIn -> ({
                GhostButton("取消倒计时", voiceover::discard, modifier = Modifier.fillMaxWidth())
            })
            is VoiceoverState.Recording -> ({
                AccentButton(
                    "停止并放入时间轴",
                    onClick = {
                        voiceover.stop(editor)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                DangerButton("丢弃本次录音", voiceover::discard, modifier = Modifier.fillMaxWidth())
            })
            else -> null
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ui.error?.let {
                Text(it, style = ConcatType.label, color = ConcatColors.warn, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            when (val state = ui.state) {
                VoiceoverState.Idle -> {
                    SettingSwitchRow(
                        title = "录音时静音播放画面",
                        subtitle = null,
                        checked = ui.playMuted,
                        onToggle = voiceover::togglePlayMuted,
                    )
                    Button(
                        onClick = ::begin,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = ConcatColors.danger),
                        modifier = Modifier.size(84.dp).semantics { contentDescription = "开始录音" },
                    ) { Text("录音", style = ConcatType.heading, color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {}) }
                }
                is VoiceoverState.CountIn -> {
                    Text("${state.seconds}", fontSize = 64.sp, fontWeight = FontWeight.Bold, color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "${state.seconds} 秒后开始录音"
                    })
                }
                is VoiceoverState.Recording -> {
                    val whole = state.elapsed.toLong()
                    Text(
                        "REC %d:%02d.%d".format(whole / 60, whole % 60, ((state.elapsed - whole) * 10).toInt()),
                        color = ConcatColors.danger,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 20.sp,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = "正在录音，已录 $whole 秒" },
                    )
                    LevelMeter(state.level)
                }
            }
            Spacer(Modifier.height(4.dp).navigationBarsPadding())
        }
    }
}

/** The microphone's level, as a bar that fills: green, amber near the top, red at it. */
@Composable
private fun LevelMeter(level: Float) {
    Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(ConcatColors.controlFill)) {
        // Amplitude is linear; a square root reads more like loudness.
        val shown = kotlin.math.sqrt(level.toDouble()).toFloat().coerceIn(0f, 1f)
        val colour = when {
            shown > 0.92f -> ConcatColors.meterHigh
            shown > 0.75f -> ConcatColors.meterMid
            else -> ConcatColors.meterLow
        }
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().background(colour))
    }
}
