// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.concat.editor.api.Clip
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.OptionRow
import app.concat.editor.ui.components.PanelLabel
import app.concat.editor.ui.components.ScopePicker
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.theme.Spacing
import org.json.JSONObject

/*
 * The clip's look beyond its placement: crop, mask and animation. Each is a
 * field of `updateClip`'s patch (`crop`, `masks`, `motion`), so every
 * change here is one undo step, sent when a slider is let go or a chip is
 * tapped. JSON `null` takes a crop or the animation off.
 */

/** A row of chips: the shared option row, so long lists hide behind 更多. */
@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    OptionRow(options = options, selected = selected, label = label, onSelect = onSelect)
}

private fun JSONObject?.number(name: String, default: Double): Double =
    this?.optDouble(name, default)?.takeIf { !it.isNaN() } ?: default

/**
 * How much is cut off each side, as fractions of the picture. Each side
 * stops short of meeting its opposite, so something is always left.
 */
@Composable
fun CropPanel(clip: Clip, onApply: (ApplyScope, JSONObject) -> Unit, onClose: () -> Unit) {
    var scope by remember(clip.id) { mutableStateOf(ApplyScope.Clip) }
    val crop = clip.crop
    val cropKey = crop?.toString()
    var left by remember(clip.id, cropKey) { mutableFloatStateOf(crop.number("left", 0.0).toFloat()) }
    var top by remember(clip.id, cropKey) { mutableFloatStateOf(crop.number("top", 0.0).toFloat()) }
    var right by remember(clip.id, cropKey) { mutableFloatStateOf(crop.number("right", 0.0).toFloat()) }
    var bottom by remember(clip.id, cropKey) { mutableFloatStateOf(crop.number("bottom", 0.0).toFloat()) }
    fun send() {
        val none = left <= 0f && top <= 0f && right <= 0f && bottom <= 0f
        onApply(
            scope,
            JSONObject().put(
                "crop",
                if (none) JSONObject.NULL
                else JSONObject().put("left", left.toDouble()).put("top", top.toDouble())
                    .put("right", right.toDouble()).put("bottom", bottom.toDouble()),
            ),
        )
    }
    fun percent(value: Float) = "${(value * 100).toInt()}%"
    // Each side may take what its opposite leaves, less a tenth of the picture.
    fun room(opposite: Float) = 0f..(0.9f - opposite).coerceAtLeast(0f)
    val hasCrop = left > 0f || top > 0f || right > 0f || bottom > 0f
    ToolPanel(
        "画面裁剪",
        onClose = onClose,
        scope = "作用于：${scope.spoken}的画面",
        footer = if (hasCrop || scope != ApplyScope.Clip) ({
            GhostButton(
                "重置裁剪",
                onClick = {
                    left = 0f; top = 0f; right = 0f; bottom = 0f
                    send()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }) else null,
    ) {
        ScopePicker(scope) { scope = it }
        ValueSlider("左", left, room(right), ::percent, onChange = { left = it }, onDone = ::send)
        ValueSlider("右", right, room(left), ::percent, onChange = { right = it }, onDone = ::send)
        ValueSlider("上", top, room(bottom), ::percent, onChange = { top = it }, onDone = ::send)
        ValueSlider("下", bottom, room(top), ::percent, onChange = { bottom = it }, onDone = ::send)
    }
}

/** The shapes a mask is drawn from, by the document's names; null is no mask. */
private val MASK_SHAPES = listOf(null, "linear", "mirror", "circle", "rectangle", "heart", "star")

private fun shapeLabel(shape: String?) = when (shape) {
    null -> "无"
    "linear" -> "线条"
    "mirror" -> "带状"
    "rectangle" -> "方框"
    "circle" -> "圆形"
    "heart" -> "心形"
    "star" -> "星形"
    else -> shape.replaceFirstChar { it.uppercase() }
}

private val MASK_MODES = listOf("add" to "添加", "subtract" to "减去", "intersect" to "交集")

/**
 * A mask layer: a shape, where and how big it sits, how soft and how far
 * its edge reaches, how much it counts, and how it joins the layers above.
 * A second layer can be stacked on top.
 */
@Composable
fun MaskPanel(
    clip: Clip,
    layer: Int,
    onLayer: (Int) -> Unit,
    onApply: (JSONObject) -> Unit,
    onClose: () -> Unit,
) {
    val masks = clip.masks
    val index = layer.coerceIn(0, (masks.size - 1).coerceAtLeast(0))
    val mask = masks.getOrNull(index) ?: masks.firstOrNull()
    var shape by remember(clip.id, index, mask?.toString()) { mutableStateOf(mask?.optJSONObject("source")?.optString("shape")?.ifEmpty { null }) }
    var x by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("x", 0.0).toFloat()) }
    var y by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("y", 0.0).toFloat()) }
    var scale by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("scale", 1.0).toFloat()) }
    var rotation by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("rotation", 0.0).toFloat()) }
    var feather by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("feather", 0.0).toFloat()) }
    var expand by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("expand", 0.0).toFloat()) }
    var opacity by remember(clip.id, index, mask?.toString()) { mutableFloatStateOf(mask.number("opacity", 1.0).toFloat()) }
    var invert by remember(clip.id, index, mask?.toString()) { mutableStateOf(mask?.optBoolean("invert") ?: false) }
    var mode by remember(clip.id, index, mask?.toString()) { mutableStateOf(mask?.optString("mode")?.ifEmpty { null } ?: "add") }
    fun send() {
        // A layer just added is not in the document yet: nothing to write on it.
        if (masks.isNotEmpty() && layer > masks.lastIndex) return
        val chosen = shape
        val edited = if (chosen == null) null else {
            // A new shape is a new mask (its own size); the same shape keeps its numbers.
            val sameShape = mask?.optJSONObject("source")?.optString("shape") == chosen
            val next = if (mask != null && sameShape) JSONObject(mask.toString())
            else JSONObject().apply {
                mask?.optString("id")?.takeIf { it.isNotEmpty() }?.let { put("id", it) }
                mask?.optString("name")?.takeIf { it.isNotEmpty() }?.let { put("name", it) }
                mask?.optJSONObject("keys")?.let { put("keys", JSONObject(it.toString())) }
            }
                .put("source", JSONObject().put("kind", "shape").put("shape", chosen))
            next.put("x", x.toDouble()).put("y", y.toDouble()).put("scale", scale.toDouble())
                .put("rotation", rotation.toDouble()).put("feather", feather.toDouble())
                .put("expand", expand.toDouble()).put("opacity", opacity.toDouble())
                .put("invert", invert).put("mode", mode)
        }
        val out = org.json.JSONArray()
        masks.forEachIndexed { i, m ->
            if (i != index) out.put(m) else if (edited != null) out.put(edited)
        }
        if (edited != null && index >= masks.size) out.put(edited)
        onApply(JSONObject().put("masks", out))
    }
    fun percent(value: Float) = "${(value * 100).toInt()}%"
    ToolPanel(
        "画面蒙版",
        onClose = onClose,
        footer = if (shape != null) ({
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                GhostButton(
                    "重置本层",
                    onClick = {
                        x = 0f; y = 0f; scale = 1f; rotation = 0f
                        feather = 0f; expand = 0f; opacity = 1f
                        invert = false; mode = "add"
                        send()
                    },
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    "删除本层",
                    onClick = {
                        val out = org.json.JSONArray()
                        masks.forEachIndexed { i, m -> if (i != index) out.put(m) }
                        if (out.length() > 0) onLayer((index - 1).coerceAtLeast(0)) else onLayer(0)
                        onApply(JSONObject().put("masks", out))
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }) else null,
    ) {
        if (masks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (i in masks.indices) ChoiceChip("第 ${i + 1} 层", i == index, onClick = { onLayer(i) })
                ChoiceChip("再加一层", false, onClick = {
                    val out = org.json.JSONArray()
                    masks.forEach { out.put(it) }
                    out.put(JSONObject().put("source", JSONObject().put("kind", "shape").put("shape", "circle")))
                    onLayer(masks.size)
                    onApply(JSONObject().put("masks", out))
                }, action = true)
            }
        }
        Chips(MASK_SHAPES, shape, ::shapeLabel) {
            shape = it
            send()
        }
        if (shape != null) {
            ValueSlider("横向", x, -1f..1f, ::percent, onChange = { x = it }, onDone = ::send)
            ValueSlider("纵向", y, -1f..1f, ::percent, onChange = { y = it }, onDone = ::send)
            ValueSlider("大小", scale, 0.2f..3f, ::percent, onChange = { scale = it }, onDone = ::send)
            ValueSlider("旋转", rotation, -180f..180f, { "${it.toInt()}°" }, onChange = { rotation = it }, onDone = ::send)
            ValueSlider("羽化", feather, 0f..1f, ::percent, onChange = { feather = it }, onDone = ::send)
            ValueSlider("外扩", expand, -0.5f..0.5f, ::percent, onChange = { expand = it }, onDone = ::send)
            ValueSlider("强度", opacity, 0f..1f, ::percent, onChange = { opacity = it }, onDone = ::send)
            SegmentedControl(
                options = listOf(false, true),
                selected = invert,
                label = { if (it) "保留外部" else "保留内部" },
                onSelect = { invert = it; send() },
            )
            if (masks.size > 1) {
                PanelLabel("与上一层的关系")
                Chips(MASK_MODES, mode to MASK_MODES.firstOrNull { it.first == mode }?.second.orEmpty(), { it.second }) { (value, _) ->
                    mode = value
                    send()
                }
            }
        }
    }
}

/** Which of a clip's three motions the Animation panel is showing. */
private enum class Phase(val field: String, val title: String) { Enter("in", "进入"), Exit("out", "退出"), Loop("loop", "循环") }

private val ENTRANCES = listOf("fade", "slide-left", "slide-right", "slide-up", "slide-down", "zoom-in", "zoom-out", "pop", "drop", "rise", "spin", "flip", "swing", "squash")
private val LOOPS = listOf("pulse", "heartbeat", "float", "wiggle", "sway", "jitter", "spin", "flicker", "breathe")

private fun moveLabel(kind: String?) = when (kind) {
    null -> "无"
    "fade" -> "淡入淡出"
    "slide-left" -> "左滑"
    "slide-right" -> "右滑"
    "slide-up" -> "上滑"
    "slide-down" -> "下滑"
    "zoom-in" -> "放大"
    "zoom-out" -> "缩小"
    "pop" -> "弹出"
    "drop" -> "下落"
    "rise" -> "升起"
    "spin" -> "旋转"
    "flip" -> "翻转"
    "swing" -> "摇摆"
    "squash" -> "压扁"
    "pulse" -> "脉动"
    "heartbeat" -> "心跳"
    "float" -> "漂浮"
    "wiggle" -> "抖动"
    "sway" -> "摆动"
    "jitter" -> "颤动"
    "flicker" -> "闪烁"
    "breathe" -> "呼吸"
    else -> kind.replace('-', ' ').replaceFirstChar { it.uppercase() }
}

/**
 * How the clip comes on, goes off, and moves all along (`motion`): a move
 * by name for each, and how long it takes. All three empty takes the
 * animation off.
 */
@Composable
fun AnimationPanel(clip: Clip, onApply: (JSONObject) -> Unit, onClose: () -> Unit) {
    var phase by remember(clip.id) { mutableStateOf(Phase.Enter) }
    // Per phase: the move's name (null for none) and its seconds.
    val motion = clip.motion
    val motionKey = motion?.toString()
    val kinds = remember(clip.id, motionKey) {
        Phase.entries.associateWith { motion?.optJSONObject(it.field)?.optString("kind")?.ifEmpty { null } }.toMutableMap()
    }
    val seconds = remember(clip.id, motionKey) {
        Phase.entries.associateWith { (motion?.optJSONObject(it.field)).number("seconds", if (it == Phase.Loop) 1.0 else 0.5).toFloat() }.toMutableMap()
    }
    var shown by remember(clip.id, motionKey, phase) { mutableStateOf(kinds[phase]) }
    var length by remember(clip.id, motionKey, phase) { mutableFloatStateOf(seconds.getValue(phase)) }
    fun send() {
        kinds[phase] = shown
        seconds[phase] = length
        val out = JSONObject()
        for (each in Phase.entries) {
            val kind = kinds[each] ?: continue
            val move = JSONObject().put("kind", kind).put("seconds", seconds.getValue(each).toDouble())
            if (each == Phase.Loop) move.put("amount", motion?.optJSONObject("loop").number("amount", 1.0))
            out.put(each.field, move)
        }
        onApply(JSONObject().put("motion", if (out.length() == 0) JSONObject.NULL else out))
    }
    // An entrance and an exit share the clip; each may take up to half of it.
    val most = if (phase == Phase.Loop) 4f else (clip.duration / 2).coerceIn(0.1, 3.0).toFloat()
    ToolPanel("出入与循环动画", onClose = onClose) {
        SegmentedControl(
            options = Phase.entries.toList(),
            selected = phase,
            label = { each -> each.title + if (kinds[each] != null) " •" else "" },
            speak = { each -> each.title + if (kinds[each] != null) "，已设置" else "" },
            onSelect = { each ->
                phase = each
                shown = kinds[each]
                length = seconds.getValue(each)
            },
        )
        PanelLabel(if (phase == Phase.Loop) "全程" else if (phase == Phase.Enter) "进入时" else "退出时")
        Chips(listOf<String?>(null) + if (phase == Phase.Loop) LOOPS else ENTRANCES, shown, ::moveLabel) {
            shown = it
            send()
        }
        if (shown != null) {
            ValueSlider(
                if (phase == Phase.Loop) "一圈" else "时长",
                length.coerceAtMost(most),
                0.1f..most,
                { "%.1fs".format(it) },
                onChange = { length = it },
                onDone = ::send,
            )
        }
    }
}
