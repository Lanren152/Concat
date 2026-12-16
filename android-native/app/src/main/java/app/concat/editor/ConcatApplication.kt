// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import app.concat.editor.api.ConcatApi
import app.concat.editor.engine.EngineBridge
import app.concat.editor.engine.EngineFactory
import app.concat.editor.export.ExportManager
import app.concat.editor.media.MediaCache
import app.concat.editor.models.ModelStore
import app.concat.editor.models.SherpaAsr
import app.concat.editor.speech.SystemVoice
import app.concat.editor.ui.editor.clearMediaPickerThumbCache
import app.concat.editor.ui.editor.clearPackageCardCache
import app.concat.editor.ui.projects.clearProjectThumbCache
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uniffi.concat_mobile.setPhoneVoice

/** One editor per process: the API, and the export that outlives any screen. */
class ConcatApplication : Application() {
    /** Work that belongs to the process, not to a screen: an export, a save on the way out. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val engine: Result<EngineBridge> by lazy {
        runCatching {
            EngineFactory.create(this)
        }
    }

    /** Kept alive for the process: the engine holds it as the phone voice, and auditions speak through it. */
    internal var phoneVoice: SystemVoice? = null
        private set

    override fun onCreate() {
        super.onCreate()
        scope.launch(Dispatchers.IO) {
            runCatching { removeRetiredModels() }
            runCatching { models.refresh() }
        }
        installPhoneVoice()
    }

    /**
     * Hands the engine whatever Android text-to-speech the phone runs
     * (Xiaomi's, CloneTTS, MultiTTS...), so "Phone voice" reads Chinese
     * offline with no model of our own.
     */
    private fun installPhoneVoice() {
        phoneVoice = SystemVoice(this) { voice ->
            runCatching { setPhoneVoice(voice) }
            scope.launch(Dispatchers.IO) { runCatching { models.refresh() } }
        }.also { it.start() }
    }

    /**
     * Whisper is gone from this build; its models were the APK's own copy
     * and whatever older builds downloaded. Clear both out so the space
     * comes back and no stale file looks like a choice.
     */
    private fun removeRetiredModels() {
        File(filesDir, "app.concat.editor/whisper-models").deleteRecursively()
        // RNNoise went with 0.2.60's DeepFilterNet3; an old install may
        // still hold the six models it copied out of the APK.
        File(filesDir, "app.concat.editor/rnnoise").deleteRecursively()
    }

    /** Why the engine could not start, or null. A release build shows this and nothing else. */
    val engineFailure: Throwable? get() = engine.exceptionOrNull()

    val api: ConcatApi by lazy { ConcatApi(engine.getOrThrow()) }
    val exports: ExportManager by lazy { ExportManager(this, api, scope) }
    val models: ModelStore by lazy { ModelStore(this, api, scope) }
    /** SenseVoice and Qwen3-ASR, run on the phone beside the engine. */
    val asr: SherpaAsr by lazy { SherpaAsr(this) }
    /** The timeline's filmstrips and waveforms, cached in memory and on disk. */
    val media: MediaCache by lazy { MediaCache(api, scope, File(cacheDir, "filmstrips")) }

    /**
     * Where new projects are made: "Concat" in the app's folder on shared
     * storage, which the phone's file manager shows, as the Slint app made
     * them; the private files folder on a phone without one.
     */
    val projectsDir: File get() = File(getExternalFilesDir(null) ?: filesDir, "Concat").apply { mkdirs() }

    /** Where picked files are copied: the engine reads paths, not content URIs. */
    val mediaDir: File get() = File(filesDir, "media").apply { mkdirs() }

    /** P1-6: Release non-essential bitmap caches under low-memory pressure (critical on Redmi 10X). */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runCatching { clearMediaPickerThumbCache() }
            runCatching { clearPackageCardCache() }
            runCatching { clearProjectThumbCache() }
            runCatching { media.trimMemory() }
        }
    }
}

val Context.concat: ConcatApplication get() = applicationContext as ConcatApplication
