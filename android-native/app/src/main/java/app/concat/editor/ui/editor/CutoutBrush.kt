// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.ui.theme.ConcatColors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Painting corrections onto a cutout's masks. The canvas is the source
 * picture, so a touch lands where the mask says it does; the strokes go to
 * the document as shares of that picture, the same units the engine
 * paints in.
 */
@Composable
fun CutoutBrushDialog(
    editor: EditorViewModel,
    cuts: CutoutViewModel,
    clip: Clip,
    mediaPath: String,
    onDismiss: () -> Unit,
) {
    val cutout = clip.cutout ?: return
    val projectPath = editor.path
    val subject = cutout.optString("subject").ifBlank { "auto" }
    // The frame the panel was opened on; painting another one means
    // closing and scrubbing there.
    val sourceAt = remember(clip.id) {
        val into = (editor.playhead.value - clip.start).coerceIn(0.0, clip.duration)
        clip.sourceStart + into * clip.speed
    }
    val initialStrokes = remember(clip.id) {
        val arr = cutout.optJSONArray("strokes") ?: JSONArray()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { s -> JSONObject(s.toString()) } }
    }
    var strokes by remember(clip.id) { mutableStateOf(initialStrokes) }
    var tool by remember { mutableStateOf("smartBrush") }
    var brush by remember { mutableFloatStateOf(0.06f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // The stroke under the finger, as shares, so it shows while painting.
    var live by remember { mutableStateOf<List<Offset>?>(null) }
    // The mask as the preview cuts it, refetched when a stroke lands.
    var maskRaw by remember { mutableStateOf<Bitmap?>(null) }
    // How the mask is shown: the picture alone, the kept part tinted, or
    // everything cut painted black.
    var maskView by remember { mutableStateOf("tint") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var trouble by remember { mutableStateOf(false) }
    // Strokes painted while one reading is still out; one more reading
    // picks them all up when it ends.
    var pendingRead by remember { mutableStateOf(false) }
    // The seed reading in flight, so "完成" can let it land first.
    var seedJob by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val picture by produceState<Bitmap?>(null, mediaPath, clip.kind, sourceAt) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (clip.kind == ClipKind.Image) decodeStill(mediaPath) else decodeVideoFrame(mediaPath, sourceAt)
            }.getOrNull()
        }
    }

    suspend fun loadMask(): Bitmap? {
        val bytes = runCatching { editor.cutoutMaskPng(clip.id, sourceAt) }.getOrNull()
        return if (bytes != null) {
            withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        } else {
            withContext(Dispatchers.IO) { loadNearestMask(projectPath, mediaPath, subject, sourceAt) }
        }
    }

    LaunchedEffect(clip.id) { maskRaw = loadMask() }

    // What the mask looks like over the picture, by the view chosen.
    val overlay = remember(maskRaw, maskView) { maskRaw?.let { maskOverlay(it, maskView)?.asImageBitmap() } }

    fun cutoutWith(list: List<JSONObject>): JSONObject {
        val next = JSONObject(cutout.toString())
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        next.put("mode", if (arr.length() > 0) "custom" else "auto")
        next.put("strokes", arr)
        return next
    }

    fun writeStrokes(list: List<JSONObject>) {
        strokes = list
        editor.updateCutout(clip.id, cutoutWith(list))
        scope.launch { maskRaw = loadMask() }
    }

    fun startSeedRead() {
        busy = true
        trouble = false
        note = "正在识别这一笔…首次使用要先下载画笔模型。"
        scope.launch {
            val arrival = CompletableDeferred<String?>()
            editor.readCutoutRegions(mediaPath, seedOnly = true) { arrival.complete(it) }
            val job = withTimeoutOrNull(20_000) { arrival.await() }
            if (job == null) {
                busy = false
                trouble = true
                note = "识别没有启动；点「完成」会再把这几笔读一遍。"
                return@launch
            }
            seedJob = job
            var failed = false
            var waited = 0
            while (waited < 300) {
                delay(400)
                waited++
                val state = runCatching { editor.jobState(job) }.getOrDefault("done")
                if (state != "running") {
                    failed = state == "failed"
                    break
                }
            }
            seedJob = null
            maskRaw = loadMask()
            busy = false
            trouble = failed
            note = if (failed) "这一笔没有识别出来，换一块再涂。" else "已框出这一笔选中的区域。"
            if (pendingRead) {
                pendingRead = false
                startSeedRead()
            }
        }
    }

    /** Keeps the picture over the canvas at this zoom: no edge inside it. */
    fun clampPan(wanted: Offset, atZoom: Float): Offset {
        val bitmap = picture ?: return wanted
        if (atZoom <= 1.001f) return Offset.Zero
        val area = Size(canvasSize.width.toFloat(), canvasSize.height.toFloat())
        if (area.width <= 0f || area.height <= 0f) return wanted
        val rect = fitRect(area, bitmap.width, bitmap.height)
        val pivot = Offset(area.width / 2f, area.height / 2f)
        fun axis(p: Float, lo: Float, hi: Float, span: Float, pivotAt: Float): Float {
            if ((hi - lo) * atZoom <= span) return 0f
            val least = span - pivotAt - (hi - pivotAt) * atZoom
            val most = -pivotAt - (lo - pivotAt) * atZoom
            return p.coerceIn(least, most)
        }
        return Offset(
            axis(wanted.x, rect.left, rect.right, area.width, pivot.x),
            axis(wanted.y, rect.top, rect.bottom, area.height, pivot.y),
        )
    }

    fun shareAt(point: Offset): Offset {
        val area = Size(canvasSize.width.toFloat(), canvasSize.height.toFloat())
        val bitmap = picture ?: return Offset(-1f, -1f)
        val rect = fitRect(area, bitmap.width, bitmap.height)
        if (rect.isEmpty) return Offset(-1f, -1f)
        val pivot = Offset(area.width / 2f, area.height / 2f)
        val content = pivot + (point - pivot - pan) / zoom
        return Offset((content.x - rect.left) / rect.width, (content.y - rect.top) / rect.height)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = ConcatColors.page, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("画笔修正", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = ConcatColors.fg)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { if (strokes.isNotEmpty()) writeStrokes(strokes.dropLast(1)) }, enabled = strokes.isNotEmpty()) {
                        Text("撤销")
                    }
                    if (strokes.isNotEmpty()) {
                        TextButton(onClick = { writeStrokes(emptyList()) }) { Text("清除") }
                    }
                    TextButton(onClick = {
                        // Every stroke is already in the document; this asks
                        // for the walk along the clip the seeds left over.
                        if (strokes.any { it.optString("tool").startsWith("smart") }) {
                            editor.readCutoutRegions(mediaPath, after = seedJob) { job -> cuts.adoptJob(clip, job) }
                        }
                        onDismiss()
                    }) { Text("完成") }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ConcatColors.well),
                ) {
                    val image = picture?.asImageBitmap()
                    if (image == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("正在取画面…", color = ConcatColors.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                    } else {
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .onSizeChanged { canvasSize = it }
                                .semantics { contentDescription = "修图画布，单指涂抹或点按，双指缩放；松开后自动识别这一笔" }
                                .pointerInput(picture, tool) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        down.consume()
                                        val start = shareAt(down.position)
                                        var painting = start.x in 0f..1f && start.y in 0f..1f
                                        var transforming = false
                                        var lastCentroid: Offset? = null
                                        val screen = mutableListOf(down.position)
                                        val points = mutableListOf(start.clampShare())
                                        live = if (painting) points.toList() else null
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pressed = event.changes.count { it.pressed }
                                            if (pressed > 1) {
                                                // A second finger turns the stroke
                                                // into a zoom around its midpoint;
                                                // the first two-finger frame only
                                                // anchors, so nothing jumps.
                                                painting = false
                                                live = null
                                                transforming = true
                                                val current = event.calculateCentroid()
                                                val previous = lastCentroid
                                                lastCentroid = current
                                                if (previous != null) {
                                                    val next = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                                                    val factor = next / zoom
                                                    val pivot = Offset(canvasSize.width / 2f, canvasSize.height / 2f)
                                                    pan = (previous - pivot) - (previous - pivot - pan) * factor + (current - previous)
                                                    zoom = next
                                                    pan = clampPan(pan, zoom)
                                                }
                                                event.changes.forEach { it.consume() }
                                            } else if (painting) {
                                                val change = event.changes.firstOrNull()
                                                if (change != null && change.pressed) {
                                                    if ((change.position - screen.last()).getDistance() >= 2f) {
                                                        screen += change.position
                                                        points += shareAt(change.position).clampShare()
                                                        live = points.toList()
                                                    }
                                                    change.consume()
                                                }
                                            }
                                            if (event.changes.none { it.pressed }) break
                                        }
                                        if (painting && points.isNotEmpty()) {
                                            val stroke = JSONObject()
                                                .put("tool", tool)
                                                .put("size", (brush / zoom).coerceAtLeast(0.001f).toDouble())
                                                .put("points", JSONArray().apply {
                                                    points.forEach { p -> put(JSONArray().put(p.x.toDouble()).put(p.y.toDouble())) }
                                                })
                                                .put("at", sourceAt)
                                            // Every stroke goes into the document at
                                            // once; a smart one is read back here,
                                            // so the region shows as it is found.
                                            val next = strokes + stroke
                                            strokes = next
                                            editor.updateCutout(clip.id, cutoutWith(next))
                                            if (tool.startsWith("smart")) {
                                                if (busy) pendingRead = true else startSeedRead()
                                            }
                                        }
                                        if (transforming) lastCentroid = null
                                        live = null
                                    }
                                },
                        ) {
                            val rect = fitRect(size, image.width, image.height)
                            val pivot = size.center
                            withTransform({
                                translate(pan.x, pan.y)
                                scale(zoom, zoom, pivot)
                            }) {
                                drawImage(
                                    image,
                                    dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                                    dstSize = IntSize(rect.width.roundToInt(), rect.height.roundToInt()),
                                )
                                overlay?.let { m ->
                                    drawImage(
                                        m,
                                        dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                                        dstSize = IntSize(rect.width.roundToInt(), rect.height.roundToInt()),
                                    )
                                }
                                strokes.forEach { stroke ->
                                    val points = strokePoints(stroke)
                                    val width = stroke.optDouble("size", 0.06).toFloat() * rect.width
                                    drawStroke(
                                        points,
                                        width,
                                        if (stroke.optString("tool").endsWith("Eraser", ignoreCase = true)) Color(0x88FF453A) else Color(0x8830D158),
                                        rect,
                                    )
                                }
                                live?.let { points ->
                                    drawStroke(
                                        points,
                                        // The brush holds its width on screen
                                        // whatever the zoom: what you see is
                                        // what you paint.
                                        brush * rect.width / zoom,
                                        if (tool.endsWith("Eraser")) Color(0x88FF453A) else Color(0x8830D158),
                                        rect,
                                    )
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChoiceChips(
                        listOf("off", "tint", "black"),
                        maskView,
                        {
                            when (it) {
                                "off" -> "原图"
                                "tint" -> "着色"
                                else -> "黑底"
                            }
                        },
                    ) { maskView = it }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (note.isNotEmpty()) {
                        Text(
                            note,
                            color = if (trouble) ConcatColors.warn else ConcatColors.fgMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    ChoiceChips(
                        listOf("smartBrush", "brush", "smartEraser", "eraser"),
                        tool,
                        {
                            when (it) {
                                "smartBrush" -> "智能选择"
                                "brush" -> "精确选择"
                                "smartEraser" -> "智能擦除"
                                else -> "精确擦除"
                            }
                        },
                    ) { tool = it }
                    if (tool == "brush" || tool == "eraser") {
                        Text("笔刷直径 ${(brush * 100).roundToInt()}%", color = ConcatColors.fgMuted, fontSize = 12.sp)
                        Slider(
                            value = brush,
                            onValueChange = { brush = it },
                            valueRange = 0.01f..0.25f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        when (tool) {
                            "smartBrush", "smartEraser" ->
                                "涂抹或点一下画面上的东西，松手后模型自动框出它整块，视频里会跟着它走；涂一笔看一笔。首次使用要下载模型（约 40MB）。绿色是保留，红色是去掉。"
                            else ->
                                "拖动涂画：绿色留下，红色去掉。放大画面后笔在屏幕上不会变粗。"
                        },
                        color = ConcatColors.fgMuted,
                        fontSize = 12.sp,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (zoom > 1.01f) {
                            TextButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Text("复位视图") }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/** The picture drawn inside its area, letterboxed, centred. */
private fun fitRect(area: Size, width: Int, height: Int): Rect {
    if (width <= 0 || height <= 0 || area.width <= 0f || area.height <= 0f) return Rect.Zero
    val scale = min(area.width / width, area.height / height)
    val w = width * scale
    val h = height * scale
    return Rect(Offset((area.width - w) / 2f, (area.height - h) / 2f), Size(w, h))
}

private fun Offset.clampShare() = Offset(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

private fun strokePoints(stroke: JSONObject): List<Offset> {
    val arr = stroke.optJSONArray("points") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optJSONArray(i)?.let { Offset(it.optDouble(0).toFloat(), it.optDouble(1).toFloat()) }
    }
}

/** One stroke over the picture: a disc when it is a tap, a line otherwise. */
private fun DrawScope.drawStroke(points: List<Offset>, width: Float, color: Color, rect: Rect) {
    if (points.isEmpty()) return
    fun at(p: Offset) = Offset(rect.left + p.x * rect.width, rect.top + p.y * rect.height)
    if (points.size == 1) {
        drawCircle(color, radius = max(width / 2f, 1f), center = at(points[0]))
        return
    }
    val path = Path()
    points.forEachIndexed { i, p ->
        val point = at(p)
        if (i == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
    }
    drawPath(path, color, style = Stroke(width = max(width, 1f), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

// ---- the frame and the mask -------------------------------------------------

private fun decodeStill(path: String): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val sample = sampleSize(bounds.outWidth, bounds.outHeight)
    val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val (degrees, flipX, flipY) = exifTurn(path)
    return if (degrees == 0f && !flipX && !flipY) raw else orient(raw, degrees, flipX, flipY)
}

/** Matches what the engine's decoder does with the photo's EXIF turn. */
private fun exifTurn(path: String): Triple<Float, Boolean, Boolean> = runCatching {
    when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> Triple(90f, false, false)
        ExifInterface.ORIENTATION_ROTATE_180 -> Triple(180f, false, false)
        ExifInterface.ORIENTATION_ROTATE_270 -> Triple(270f, false, false)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Triple(0f, true, false)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Triple(0f, false, true)
        ExifInterface.ORIENTATION_TRANSPOSE -> Triple(90f, true, false)
        ExifInterface.ORIENTATION_TRANSVERSE -> Triple(270f, true, false)
        else -> Triple(0f, false, false)
    }
}.getOrDefault(Triple(0f, false, false))

private fun orient(bitmap: Bitmap, degrees: Float, flipX: Boolean, flipY: Boolean): Bitmap {
    val matrix = Matrix()
    matrix.postScale(if (flipX) -1f else 1f, if (flipY) -1f else 1f)
    matrix.postRotate(degrees)
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun decodeVideoFrame(path: String, at: Double): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        val micros = (at.coerceAtLeast(0.0) * 1_000_000).toLong()
        retriever.getFrameAtTime(micros, MediaMetadataRetriever.OPTION_CLOSEST)?.let { shrink(it) }
    } finally {
        runCatching { retriever.release() }
    }
}

private fun sampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (max(width / sample, height / sample) > 1600) sample *= 2
    return sample
}

private fun shrink(bitmap: Bitmap): Bitmap {
    val longest = max(bitmap.width, bitmap.height)
    if (longest <= 1600) return bitmap
    val scale = 1600f / longest
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).roundToInt().coerceAtLeast(1),
        (bitmap.height * scale).roundToInt().coerceAtLeast(1),
        true,
    )
}

/** The analysed frame nearest this source instant: the mask's own file names are the index. */
private fun loadNearestMask(projectPath: String, mediaPath: String, subject: String, at: Double): Bitmap? {
    val key = when (subject) {
        "person", "object", "auto" -> subject
        else -> "other"
    }
    val dir = File(File(File(projectPath, "cache"), "masks"), "${"${fnv1a(mediaPath.toByteArray())}"}-$key")
    val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".png") } ?: return null
    val wanted = (at * 1000).roundToLong()
    val nearest = files
        .mapNotNull { file -> file.nameWithoutExtension.toLongOrNull()?.let { it to file } }
        .minByOrNull { (millis, _) -> abs(millis - wanted) }
        ?.second ?: return null
    return BitmapFactory.decodeFile(
        nearest.absolutePath,
        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 },
    )
}

/** The mask over the picture: the kept part tinted, or everything cut black. */
private fun maskOverlay(mask: Bitmap, view: String): Bitmap? {
    if (view == "off") return null
    val width = mask.width
    val height = mask.height
    val pixels = IntArray(width * height)
    mask.getPixels(pixels, 0, width, 0, 0, width, height)
    val tint = view == "tint"
    for (i in pixels.indices) {
        val keep = (pixels[i] shr 16) and 0xff
        pixels[i] = when {
            keep >= 128 -> if (tint) KEPT_TINT else 0
            else -> if (tint) 0 else CUT_BLACK
        }
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

/** What the kept part wears in the tinted view: green, see-through. */
private const val KEPT_TINT = 0x6630D158
/** What the cut-away part wears in the black view. */
private const val CUT_BLACK = 0xFF000000.toInt()

/** FNV-1a 64 over the media path's bytes, the same name the engine wrote. */
private fun fnv1a(bytes: ByteArray): String {
    var hash = 0xcbf29ce484222325uL.toLong()
    for (byte in bytes) {
        hash = hash xor (byte.toLong() and 0xff)
        hash *= 0x100000001b3uL.toLong()
    }
    return "%016x".format(hash)
}
