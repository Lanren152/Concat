// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.presets

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.IOException

/** What a built-in material is for: a picture on the main track, or a sound under the pictures. */
enum class PresetKind { Picture, Sound }

/**
 * A built-in material: the file it unfolds from in the APK, the name it
 * goes by on the timeline, and the line the panel reads about it.
 */
data class Preset(
    val key: String,
    val asset: String,
    val title: String,
    val kind: PresetKind,
    val note: String,
)

/** One plain colour, offered as a picture of the project's own canvas size. */
data class Solid(val title: String, val hex: String)

/**
 * The materials the app ships with: television test cards and the sounds
 * that go with them, plus plain colours. The files come out of the APK
 * once, into the app's own folder, and every project refers to that one
 * path: nothing is copied per project.
 */
object Presets {
    val televisions = listOf(
        Preset("color-bars", "presets/color-bars.mp4", "彩条测试卡", PresetKind.Picture, "彩条画面，带 1kHz 测试音，6 秒循环"),
        Preset("tv-static", "presets/tv-static.mp4", "电视无信号", PresetKind.Picture, "雪花噪点，带沙沙声，6 秒循环"),
    )

    val sounds = listOf(
        Preset("test-tone", "presets/test-tone.m4a", "电视测试音", PresetKind.Sound, "1kHz 长鸣，叠在已有画面上"),
        Preset("white-noise", "presets/white-noise.m4a", "雪花沙沙声", PresetKind.Sound, "白噪声底噪，6 秒循环"),
        Preset("beep", "presets/beep.m4a", "紧急广播嘀嘟", PresetKind.Sound, "两音交替的警报声，6.4 秒"),
    )

    val solids = listOf(
        Solid("纯黑", "#000000"),
        Solid("纯白", "#FFFFFF"),
        Solid("绿幕", "#20C040"),
        Solid("蓝幕", "#0047BB"),
    )

    /** The preset's file on disk, unfolded from the APK once. */
    fun file(context: Context, preset: Preset): File {
        val dir = File(context.filesDir, "presets").apply { mkdirs() }
        val extension = preset.asset.substringAfterLast('.')
        val target = File(dir, "${preset.title}.$extension")
        if (target.length() > 0) return target
        val temporary = File(dir, "${target.name}.tmp")
        try {
            context.assets.open(preset.asset).use { input ->
                temporary.outputStream().use { output -> input.copyTo(output, 1 shl 20) }
            }
            if (!temporary.renameTo(target)) throw IOException("无法展开内置素材：${preset.title}")
        } catch (error: Exception) {
            runCatching { temporary.delete() }
            throw error
        }
        return target
    }

    /** ASCII hex out of what a Chinese keyboard may send: full-width # and letters folded back. */
    fun normalizeHex(input: String): String = buildString {
        for (character in input.trim()) {
            append(if (character.code in 0xFF01..0xFF5E) (character.code - 0xFEE0).toChar() else character)
        }
    }

    /** A one-colour picture at the project's own canvas size, written once per colour and size. */
    fun solid(context: Context, hex: String, width: Int, height: Int): File {
        val colour = normalizeHex(hex).uppercase().removePrefix("#")
        require(Regex("^[0-9A-F]{6}$").matches(colour)) { "颜色要写成 #RRGGBB" }
        val w = width.coerceIn(16, 7680)
        val h = height.coerceIn(16, 4320)
        val dir = File(context.filesDir, "presets").apply { mkdirs() }
        val target = File(dir, "纯色-#$colour-${w}x$h.png")
        if (target.length() > 0) return target
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor((0xFF shl 24) or colour.toInt(16))
        val temporary = File(dir, "${target.name}.tmp")
        try {
            temporary.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            if (!temporary.renameTo(target)) throw IOException("无法生成纯色画面")
        } catch (error: Exception) {
            runCatching { temporary.delete() }
            throw error
        } finally {
            bitmap.recycle()
        }
        return target
    }
}
