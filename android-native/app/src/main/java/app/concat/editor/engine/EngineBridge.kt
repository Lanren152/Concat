// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.engine

import android.content.Context
import android.util.Log
import android.view.Surface
import app.concat.editor.BuildConfig
import kotlinx.coroutines.flow.SharedFlow

/**
 * The editor as the app holds it: the API's one JSON call, its events, and
 * a preview per open project. Two implementations: [FakeEngineBridge],
 * in memory, for a build without the engine, and `NativeEngineBridge`
 * (src/native/java) over the UniFFI `EditorApi`.
 *
 * Every method but [events] may block; call them off the main thread,
 * except [PreviewBridge.attachSurface] and [PreviewBridge.detachSurface],
 * which belong to the SurfaceHolder callbacks that must wait for them.
 */
interface EngineBridge {
    /** True for the in-memory stand-in. */
    val isFake: Boolean

    /** Every event the API raises, as its JSON object. */
    val events: SharedFlow<String>

    /** One request, `{"method": ...}`, and its reply: `{"result": ...}` or `{"error": ...}`. */
    fun call(request: String): String

    /** The picture and sound of an open project. */
    fun preview(projectPath: String): PreviewBridge
}

/** One project's picture and sound. */
interface PreviewBridge {
    /** Draws on [surface]; `mode` is "vulkan", "gl" or "cpu". */
    fun attachSurface(surface: Surface, width: Int, height: Int, mode: String)

    /** Returns once nothing draws on the surface any more. */
    fun detachSurface()

    /** Reads the edit again: after every change sent through the API. */
    fun refresh()
    fun play()
    fun pause()
    fun seek(seconds: Double)
    fun position(): Double
    fun duration(): Double
    fun isPlaying(): Boolean

    /**
     * How many sound failures the playback has reported; the editor says so
     * when the count grows. Always zero for the stand-in.
     */
    fun audioTrouble(): Long = 0L

    /** The last sound failure, in English, for the log beside the count. */
    fun audioTroubleText(): String = ""

    /**
     * Whether sound under a sound layer (denoise) is still being mixed: the
     * untreated sound plays until the mix lands, so the panel says it is
     * working rather than looking like nothing happened.
     */
    fun soundMixing(): Boolean = false

    /** Lets the preview's device and audio stream go. */
    fun release()

    /**
     * Whether the preview moved to a slower way of drawing because the
     * phone's graphics failed under it; the editor says so.
     */
    fun slower(): Boolean = false
}

/** Why a release build has no engine: it shows this rather than run on the stand-in. */
class EngineUnavailable(message: String, cause: Throwable) : RuntimeException(message, cause)

/**
 * Picks the native bridge when it was compiled in and its library loads.
 * A debug build falls back to the in-memory engine, for working on the
 * screens without the engine. A release build never does: the stand-in keeps
 * nothing, so somebody's edits would vanish. It throws [EngineUnavailable].
 */
object EngineFactory {
    private const val TAG = "concat-engine"

    fun create(context: Context): EngineBridge {
        try {
            val native = Class.forName("app.concat.editor.engine.NativeEngineBridge")
            return native.getConstructor(Context::class.java).newInstance(context) as EngineBridge
        } catch (error: ClassNotFoundException) {
            if (!BuildConfig.DEBUG) throw EngineUnavailable("这个 Concat 版本没有包含引擎。", error)
            Log.i(TAG, "未包含引擎绑定，使用内存引擎代替")
        } catch (error: Throwable) {
            val cause = (error as? java.lang.reflect.InvocationTargetException)?.targetException ?: error
            if (!BuildConfig.DEBUG) throw EngineUnavailable("Concat 引擎无法启动：${cause.message ?: cause.javaClass.simpleName}", cause)
            // A library that will not load (wrong ABI, a missing .so) is the
            // fake engine in a debug build, not a dead app.
            Log.e(TAG, "原生引擎无法启动，使用内存引擎代替", cause)
        }
        return FakeEngineBridge(context)
    }
}
