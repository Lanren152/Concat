// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor

import android.content.Context

/**
 * The editor's own switches, shared across projects: what happens to
 * playback after a clip is moved, and where the editor's short messages go
 * (a system toast on screen, an invisible screen-reader announcement, or
 * both).
 */
object EditorPrefs {
    private const val FILE = "editor-prefs"
    private const val CONTINUE_AFTER_MOVE = "continue_play_after_move"
    private const val ANNOUNCE_ACTIONS = "announce_actions"
    private const val TOAST_HINTS = "toast_hints"
    private const val AUTO_PROXY_PREVIEW = "auto_proxy_preview"
    private const val EXPORT_PRESET = "export_preset_index"
    private const val EXPORT_CODEC = "export_codec"
    private const val EXPORT_FPS = "export_fps"
    private const val EXPORT_AUDIO_ONLY = "export_audio_only"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Whether playback keeps running when a clip is dragged or moved. */
    fun continuePlayAfterMove(context: Context): Boolean = prefs(context).getBoolean(CONTINUE_AFTER_MOVE, true)
    fun setContinuePlayAfterMove(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(CONTINUE_AFTER_MOVE, on).apply()
    }

    /** Whether the editor's messages are sent to the screen reader, invisibly. */
    fun announce(context: Context): Boolean = prefs(context).getBoolean(ANNOUNCE_ACTIONS, true)
    fun setAnnounce(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(ANNOUNCE_ACTIONS, on).apply()
    }

    /** Whether the editor's messages also show as a system toast. */
    fun toastHints(context: Context): Boolean = prefs(context).getBoolean(TOAST_HINTS, true)
    fun setToastHints(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(TOAST_HINTS, on).apply()
    }

    /** Whether high-RAM devices generate background intra-frame proxies for smooth scrubbing. */
    fun autoProxyPreview(context: Context): Boolean = prefs(context).getBoolean(AUTO_PROXY_PREVIEW, true)
    fun setAutoProxyPreview(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(AUTO_PROXY_PREVIEW, on).apply()
    }

    fun exportPresetIndex(context: Context, default: Int = 2): Int = prefs(context).getInt(EXPORT_PRESET, default)
    fun setExportPresetIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(EXPORT_PRESET, index).apply()
    }

    fun exportCodec(context: Context): String = prefs(context).getString(EXPORT_CODEC, "h264") ?: "h264"
    fun setExportCodec(context: Context, codec: String) {
        prefs(context).edit().putString(EXPORT_CODEC, codec).apply()
    }

    fun exportFps(context: Context): Int? = prefs(context).getInt(EXPORT_FPS, 0).takeIf { it > 0 }
    fun setExportFps(context: Context, fps: Int?) {
        prefs(context).edit().putInt(EXPORT_FPS, fps ?: 0).apply()
    }

    fun exportAudioOnly(context: Context): Boolean = prefs(context).getBoolean(EXPORT_AUDIO_ONLY, false)
    fun setExportAudioOnly(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(EXPORT_AUDIO_ONLY, on).apply()
    }
}
