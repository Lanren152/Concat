// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class MediaRow(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val dateMs: Long,
    val size: Long,
    val isVideo: Boolean,
)

private fun mediaPermissions(videosOnly: Boolean = false): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> if (videosOnly) {
        arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
    } else {
        arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
    }
    Build.VERSION.SDK_INT >= 33 -> if (videosOnly) {
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
    }
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun hasFullMediaPermission(context: Context, videosOnly: Boolean = false): Boolean = when {
    Build.VERSION.SDK_INT >= 33 -> {
        val videoOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        val imageOk = videosOnly || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        videoOk && imageOk
    }
    else -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

private fun hasPartialMediaPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 34 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

private fun hasMediaPermission(context: Context, videosOnly: Boolean = false): Boolean =
    hasFullMediaPermission(context, videosOnly) || hasPartialMediaPermission(context)

private fun queryMedia(context: Context, videos: Boolean): List<MediaRow> {
    val collection = if (videos) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val projection = buildList {
        add(MediaStore.MediaColumns._ID)
        add(MediaStore.MediaColumns.DISPLAY_NAME)
        add(MediaStore.MediaColumns.DATE_ADDED)
        add(MediaStore.MediaColumns.SIZE)
        if (videos) add(MediaStore.Video.Media.DURATION)
    }.toTypedArray()
    val rows = mutableListOf<MediaRow>()
    context.contentResolver.query(collection, projection, null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val durCol = if (videos) cursor.getColumnIndex(MediaStore.Video.Media.DURATION) else -1
        while (cursor.moveToNext() && rows.size < 5000) {
            val id = cursor.getLong(idCol)
            rows += MediaRow(
                uri = ContentUris.withAppendedId(collection, id),
                name = cursor.getString(nameCol) ?: "未命名",
                durationMs = if (durCol >= 0) cursor.getLong(durCol) else 0L,
                dateMs = cursor.getLong(dateCol) * 1000L,
                size = cursor.getLong(sizeCol),
                isVideo = videos,
            )
        }
    }
    return rows
}

private fun clockText(ms: Long): String {
    val total = ms / 1000
    return if (total >= 60) "${total / 60} 分 ${total % 60} 秒" else "${total} 秒"
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.0f MB".format(bytes / 1e6)
    bytes >= 1000 -> "%.0f KB".format(bytes / 1e3)
    else -> "$bytes 字节"
}

private fun loadThumb(context: Context, uri: Uri, isVideo: Boolean): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= 29) {
        context.contentResolver.loadThumbnail(uri, android.util.Size(240, 240), null)
    } else if (isVideo) {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                retriever.setDataSource(fd.fileDescriptor)
                retriever.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } finally {
            runCatching { retriever.release() }
        }
    } else {
        context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
    }
} catch (_: Exception) {
    null
}

private val thumbCache: LruCache<String, Bitmap> by lazy {
    val maxKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 16L).toInt().coerceIn(4096, 24 * 1024)
    object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
}

internal fun clearMediaPickerThumbCache() = thumbCache.evictAll()

@Composable
private fun rememberThumb(uri: Uri, isVideo: Boolean): Bitmap? {
    val context = LocalContext.current
    val key = "${if (isVideo) "v" else "i"}:$uri"
    val cached = remember(key) { thumbCache.get(key) }
    return produceState(initialValue = cached, key) {
        if (value != null) return@produceState
        val loaded = withContext(Dispatchers.IO) { loadThumb(context, uri, isVideo) }
        if (loaded != null) thumbCache.put(key, loaded)
        value = loaded
    }.value
}

/**
 * The picker for this app: the phone's videos and pictures, as a grid for
 * the eye or a list for the reader, each read out in full. Multi-select to
 * import; "原画" imports without the 1080p re-encode.
 */
/** Initial media picked on the home screen before opening a newly created project. */
data class PendingImport(val uris: List<Uri>, val original: Boolean)

@Composable
fun MediaPicker(
    onDismiss: () -> Unit,
    onPicked: (List<Uri>, original: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onBlankProject: (() -> Unit)? = null,
    videosOnly: Boolean = false,
) {
    val context = LocalContext.current
    var videos by remember(videosOnly) { mutableStateOf(true) }
    // The grid is the default for everyone, readers included: every cell
    // carries the same spoken description, and sixteen to twenty of them
    // fit a screen where the list fits nine. Whoever switches to the list
    // keeps that choice for the next visit.
    val prefs = remember { context.getSharedPreferences("media-picker", android.content.Context.MODE_PRIVATE) }
    var grid by remember { mutableStateOf(prefs.getBoolean("grid", true)) }
    fun showGrid(on: Boolean) {
        grid = on
        prefs.edit().putBoolean("grid", on).apply()
    }
    var rows by remember { mutableStateOf<List<MediaRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var granted by remember { mutableStateOf(hasMediaPermission(context, videosOnly)) }
    var fullAccess by remember { mutableStateOf(hasFullMediaPermission(context, videosOnly)) }
    var permissionTick by remember { mutableStateOf(0) }
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var original by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasMediaPermission(context, videosOnly)
        fullAccess = hasFullMediaPermission(context, videosOnly)
        permissionTick += 1
    }

    LaunchedEffect(granted, videos, permissionTick) {
        previewIndex = null
        if (!granted) return@LaunchedEffect
        loading = true
        rows = withContext(Dispatchers.IO) { runCatching { queryMedia(context, videos) }.getOrDefault(emptyList()) }
        loading = false
    }

    val filteredRows = remember(rows, query) {
        val q = query.trim()
        if (q.isEmpty()) rows else rows.filter { it.name.contains(q, ignoreCase = true) }
    }

    fun toggle(uri: Uri) {
        picked = if (uri in picked) picked - uri else picked + uri
    }
    val pickOrderMap = remember(picked) {
        picked.withIndex().associate { (i, uri) -> uri to (i + 1) }
    }

    // Drawn over the editor rather than in a dialog window of its own: a
    // full-screen dialog on some phones lays its content out taller than
    // the window the system gives it, and the bottom row is cut off.
    BackHandler(enabled = previewIndex != null) { previewIndex = null }
    BackHandler(enabled = previewIndex == null) { onDismiss() }

    Box(modifier.fillMaxSize().background(ConcatColors.page)) {
        // Touches that miss the content stop here rather than reaching the
        // editor underneath; no semantics, so the reader skips it.
        Box(
            Modifier.matchParentSize()
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .clearAndSetSemantics {},
        )
        Column(Modifier.fillMaxSize().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(ConcatIcons.Close, "关闭", onDismiss, size = 20.dp, box = 44.dp)
                    Spacer(Modifier.weight(1f))
                    Text("选择素材", style = ConcatType.title, color = ConcatColors.fg)
                    Spacer(Modifier.weight(1f))
                    if (onBlankProject != null) {
                        TextButton(
                            onClick = onBlankProject,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text("空白项目", style = ConcatType.label, color = ConcatColors.fgMuted)
                        }
                    }
                    IconAction(
                        icon = if (searching) ConcatIcons.Close else ConcatIcons.Search,
                        label = if (searching) "关闭搜索" else "按文件名搜索素材",
                        onClick = {
                            searching = !searching
                            if (!searching) query = ""
                        },
                        size = 20.dp,
                        box = 44.dp,
                        tint = if (searching) ConcatColors.accent else ConcatColors.fg,
                    )
                }
                if (searching) {
                    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
                    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                    LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it; previewIndex = null },
                        singleLine = true,
                        placeholder = { Text("输入文件名关键词筛选") },
                        trailingIcon = if (query.isNotEmpty()) ({
                            IconAction(
                                ConcatIcons.Close,
                                "清空搜索",
                                { query = ""; previewIndex = null },
                                size = 18.dp,
                                box = 44.dp,
                            )
                        }) else null,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.md, vertical = Spacing.xs)
                            .focusRequester(searchFocus),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!videosOnly) {
                        PickerTab("视频", videos) { videos = true }
                        Spacer(Modifier.size(8.dp))
                        PickerTab("图片", !videos) { videos = false }
                    }
                    Spacer(Modifier.weight(1f))
                    PickerTab("网格", grid) { showGrid(true) }
                    Spacer(Modifier.size(8.dp))
                    PickerTab("列表", !grid) { showGrid(false) }
                }
                if (granted && !fullAccess) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.md, vertical = 4.dp)
                            .clip(RoundedCornerShape(Radii.sm))
                            .background(ConcatColors.controlWell)
                            .padding(horizontal = Spacing.sm, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "仅授权了部分素材",
                            style = ConcatType.caption,
                            color = ConcatColors.fgMuted,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { permissions.launch(mediaPermissions(videosOnly)) },
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text("重新选择", style = ConcatType.caption, color = ConcatColors.accent)
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.xs))
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        !granted -> Column(
                            Modifier.fillMaxSize().padding(horizontal = Spacing.lg),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text("需要读取手机里的视频和图片", style = ConcatType.body, color = ConcatColors.fgMuted)
                            Spacer(Modifier.height(Spacing.sm))
                            TextButton(onClick = { permissions.launch(mediaPermissions(videosOnly)) }) { Text("允许访问") }
                        }
                        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("正在读取…", style = ConcatType.body, color = ConcatColors.fgMuted)
                        }
                        filteredRows.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                if (query.isNotBlank()) "没有匹配「${query.trim()}」的素材" else "没有找到",
                                style = ConcatType.body,
                                color = ConcatColors.fgMuted,
                            )
                        }
                        grid -> {
                            // Grouped by the day each was taken: a reader
                            // can jump by heading instead of counting
                            // squares down a month.
                            val days = remember(filteredRows) { rowsByDay(filteredRows) }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(4),
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                days.forEach { (label, items) ->
                                    item(
                                        key = "day-$label",
                                        span = { GridItemSpan(maxLineSpan) },
                                    ) {
                                        Text(
                                            label,
                                            style = ConcatType.label,
                                            color = ConcatColors.fgMuted,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = Spacing.md, vertical = 6.dp)
                                                .semantics { heading() },
                                        )
                                    }
                                    items(items.size, key = { items[it].first.toString() }) { at ->
                                        val (filteredIdx, row) = items[at]
                                        MediaGridItem(
                                            row = row,
                                            pickOrder = pickOrderMap[row.uri] ?: 0,
                                            onClick = { toggle(row.uri) },
                                            onLongClick = { previewIndex = filteredIdx },
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            val days = remember(filteredRows) { rowsByDay(filteredRows) }
                            LazyColumn(Modifier.fillMaxSize()) {
                                days.forEach { (label, items) ->
                                    item(key = "list-day-$label") {
                                        Text(
                                            label,
                                            style = ConcatType.label,
                                            color = ConcatColors.fgMuted,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = Spacing.md, vertical = 6.dp)
                                                .semantics { heading() },
                                        )
                                    }
                                    items(items.size, key = { items[it].second.uri.toString() }) { at ->
                                        val (filteredIdx, row) = items[at]
                                        MediaRowItem(
                                            row = row,
                                            pickOrder = pickOrderMap[row.uri] ?: 0,
                                            onClick = { toggle(row.uri) },
                                            onLongClick = { previewIndex = filteredIdx },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PickerTab("原画", original, role = androidx.compose.ui.semantics.Role.Switch) { original = !original }
                    if (picked.size == 1) {
                        Spacer(Modifier.size(8.dp))
                        TextButton(onClick = { previewIndex = filteredRows.indexOfFirst { it.uri in picked }.takeIf { it >= 0 } }) {
                            Text("预览")
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    AccentButton(
                        text = "确定（${picked.size}）",
                        onClick = { onPicked(picked, original) },
                        enabled = picked.isNotEmpty(),
                        height = 44.dp,
                    )
                }
            }

            previewIndex?.let { index ->
            filteredRows.getOrNull(index)?.let { row ->
                MediaPreview(
                    row = row,
                    pickOrder = pickOrderMap[row.uri] ?: 0,
                    onTogglePick = { toggle(row.uri) },
                    onClose = { previewIndex = null },
                    onPrev = if (index > 0) ({ previewIndex = index - 1 }) else null,
                    onNext = if (index < filteredRows.lastIndex) ({ previewIndex = index + 1 }) else null,
                )
            }
        }
    }
}

@Composable
private fun PickerTab(
    label: String,
    active: Boolean,
    role: androidx.compose.ui.semantics.Role = androidx.compose.ui.semantics.Role.Button,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clickable(role = role, onClick = onClick)
            .semantics {
                contentDescription = label
                // A switch has to say its state both ways; a chip only says
                // when it is picked.
                if (role == androidx.compose.ui.semantics.Role.Switch) {
                    stateDescription = if (active) "已开启" else "已关闭"
                } else if (active) {
                    stateDescription = "已选"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .height(34.dp)
                .clip(shape)
                .background(if (active) ConcatColors.accentSoft else ConcatColors.raised)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = ConcatType.label, color = if (active) ConcatColors.accent else ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridItem(row: MediaRow, pickOrder: Int, onClick: () -> Unit, onLongClick: () -> Unit) {
    val picked = pickOrder > 0
    val thumb = rememberThumb(row.uri, row.isVideo)
    val description = describeMedia(row)
    Box(
        Modifier
            .aspectRatio(0.78f)
            .clip(RoundedCornerShape(4.dp))
            .background(ConcatColors.raised)
            .combinedClickable(
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "预览",
            )
            .semantics {
                contentDescription = description
                if (picked) stateDescription = "已选，第 $pickOrder 个"
            },
    ) {
        if (thumb != null) {
            Image(thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (picked) {
            Box(Modifier.fillMaxSize().border(2.dp, ConcatColors.accent, RoundedCornerShape(4.dp)))
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).clip(CircleShape)
                .background(if (picked) ConcatColors.accent else Color.Black.copy(alpha = 0.45f))
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            if (picked) {
                Text(
                    "$pickOrder",
                    style = ConcatType.badge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                    color = ConcatColors.onAccent,
                )
            }
        }
        if (row.isVideo && row.durationMs > 0) {
            Text(
                clockText(row.durationMs),
                style = ConcatType.badge,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
                    .clearAndSetSemantics {},
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaRowItem(row: MediaRow, pickOrder: Int, onClick: () -> Unit, onLongClick: () -> Unit) {
    val picked = pickOrder > 0
    val description = describeMedia(row)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radii.sm))
            .background(if (picked) ConcatColors.accentSoft else ConcatColors.raised)
            .combinedClickable(
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "预览",
            )
            .semantics {
                contentDescription = description
                if (picked) stateDescription = "已选，第 $pickOrder 个"
            }
            .padding(horizontal = Spacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .background(if (picked) ConcatColors.accent else ConcatColors.controlFill)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            if (picked) {
                Text(
                    "$pickOrder",
                    style = ConcatType.badge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                    color = ConcatColors.onAccent,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(row.name, style = ConcatType.body, color = ConcatColors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
            val facts = buildString {
                if (row.isVideo && row.durationMs > 0) append(clockText(row.durationMs)).append(" · ")
                append(sizeText(row.size))
            }
            Text(facts, style = ConcatType.caption, color = ConcatColors.fgMuted, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

private fun describeMedia(row: MediaRow): String = buildString {
    append(if (row.isVideo) "视频" else "图片")
    if (row.isVideo && row.durationMs > 0) append("，时长 ${clockText(row.durationMs)}")
    append("，${dayLabel(row.dateMs)}")
    append("，${sizeText(row.size)}")
    append("，${row.name}")
}

/// Media by the day it was taken, in the order the query returned it.
private fun rowsByDay(rows: List<MediaRow>): List<Pair<String, List<Pair<Int, MediaRow>>>> =
    rows.withIndex()
        .groupBy { dayLabel(it.value.dateMs) }
        .map { (label, group) -> label to group.map { it.index to it.value } }

/// "今天", "昨天", then the date.
private fun dayLabel(ms: Long): String {
    fun midnight(at: Long) = java.util.Calendar.getInstance().apply {
        timeInMillis = at
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val days = ((midnight(System.currentTimeMillis()).timeInMillis - midnight(ms).timeInMillis) / 86_400_000L).toInt()
    return when (days) {
        0 -> "今天"
        1 -> "昨天"
        else -> java.text.SimpleDateFormat("M月d日", java.util.Locale.getDefault()).format(java.util.Date(ms))
    }
}

/** One picked file, whole screen: a video with play, pause and a seek bar, a picture as it is. */
@Composable
private fun MediaPreview(
    row: MediaRow,
    pickOrder: Int,
    onTogglePick: () -> Unit,
    onClose: () -> Unit,
    onPrev: (() -> Unit)?,
    onNext: (() -> Unit)?,
) {
    BackHandler { onClose() }

    // Over the picker's own grid, as the picker is over the editor.
    Box(Modifier.fillMaxSize().background(ConcatColors.page)) {
        Box(
            Modifier.matchParentSize()
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .clearAndSetSemantics {},
        )
        Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(ConcatIcons.Close, "关闭预览", onClose, size = 20.dp)
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        row.name,
                        style = ConcatType.body,
                        color = ConcatColors.fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (row.isVideo) VideoPreview(row.uri) else ImagePreview(row.uri)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { onPrev?.invoke() }, enabled = onPrev != null) { Text("上一条") }
                    Spacer(Modifier.weight(1f))
                    PickerTab(
                        label = if (pickOrder > 0) "已选（第 $pickOrder 个）" else "选中这条",
                        active = pickOrder > 0,
                        onClick = onTogglePick,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { onNext?.invoke() }, enabled = onNext != null) { Text("下一条") }
                }
            }
        }
}

@Composable
private fun VideoPreview(uri: Uri) {
    val context = LocalContext.current
    val textureView = remember { TextureView(context) }
    var texture by remember { mutableStateOf<android.graphics.SurfaceTexture?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    var videoAspect by remember { mutableStateOf<Float?>(null) }
    var surfaceHandle by remember { mutableStateOf<android.view.Surface?>(null) }
    // Reset stale state whenever uri changes so errors, progress and aspect never leak across clips.
    LaunchedEffect(texture, uri) {
        val surface = texture
        player?.release()
        player = null
        surfaceHandle?.release()
        surfaceHandle = null
        error = null
        duration = 0L
        position = 0L
        videoAspect = null
        playing = false
        if (surface == null) return@LaunchedEffect
        val media = MediaPlayer()
        try {
            media.setDataSource(context, uri)
            val handle = android.view.Surface(surface)
            surfaceHandle = handle
            media.setSurface(handle)
            media.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) videoAspect = w.toFloat() / h.toFloat()
            }
            media.setOnPreparedListener { ready ->
                duration = ready.duration.toLong()
                if (ready.videoWidth > 0 && ready.videoHeight > 0) {
                    videoAspect = ready.videoWidth.toFloat() / ready.videoHeight.toFloat()
                }
                ready.start()
                playing = true
            }
            media.setOnCompletionListener { playing = false }
            media.setOnErrorListener { _, what, extra ->
                error = "无法播放（$what/$extra）"
                playing = false
                true
            }
            media.prepareAsync()
            player = media
        } catch (failure: Exception) {
            error = failure.message ?: "无法播放"
            playing = false
            media.release()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            surfaceHandle?.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(250)
            val media = player ?: continue
            // An error state makes isPlaying throw; a stopped clock is the
            // right answer then.
            val at = runCatching { if (media.isPlaying) media.currentPosition.toLong() else null }.getOrNull()
            if (at != null) position = at
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val boxRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
            val aspect = videoAspect
            val viewMod = when {
                aspect == null -> Modifier.fillMaxSize()
                aspect > boxRatio -> Modifier.fillMaxWidth().aspectRatio(aspect)
                else -> Modifier.fillMaxHeight().aspectRatio(aspect)
            }
            AndroidView(
                factory = {
                    textureView.apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                                texture = surface
                            }
                            override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) = Unit
                            override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                                texture = null
                                return true
                            }
                            override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = viewMod,
            )
            val message = error
            if (message != null) {
                Text(message, style = ConcatType.body, color = ConcatColors.fgMuted)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(
                if (playing) ConcatIcons.Pause else ConcatIcons.Play,
                if (playing) "暂停" else "播放",
                onClick = {
                    val media = player
                    if (media != null) {
                        val nowPlaying = runCatching { media.isPlaying }.getOrDefault(false)
                        if (nowPlaying) {
                            if (runCatching { media.pause() }.isSuccess) playing = false
                        } else {
                            if (runCatching { media.start() }.isSuccess) playing = true
                        }
                    }
                },
                size = 22.dp,
                box = 44.dp,
            )
            ValueSlider(
                label = "预览进度",
                value = position.toFloat().coerceIn(0f, duration.coerceAtLeast(1L).toFloat()),
                range = 0f..duration.coerceAtLeast(1L).toFloat(),
                describe = { "${clockText(it.toLong())} / ${clockText(duration)}" },
                onChange = { at ->
                    player?.seekTo(at.toInt())
                    position = at.toLong()
                },
                stepSize = 1000f,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ImagePreview(uri: Uri) {
    val context = LocalContext.current
    val image = remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) {
        image.value = withContext(Dispatchers.IO) { loadLargeImage(context, uri) }
    }
    val bitmap = image.value
    if (bitmap != null) {
        Image(
            bitmap.asImageBitmap(),
            contentDescription = "图片预览",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(Spacing.md),
        )
    } else {
        Text("正在读取…", style = ConcatType.body, color = ConcatColors.fgMuted)
    }
}

private fun loadLargeImage(context: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()
}
