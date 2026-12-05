// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import androidx.compose.material3.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class MediaRow(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val dateMs: Long,
    val size: Long,
    val isVideo: Boolean,
)

/** The media permissions the picker needs on this Android. */
private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun hasMediaPermission(context: Context): Boolean =
    mediaPermissions().all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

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
        while (cursor.moveToNext() && rows.size < 2000) {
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

/**
 * The picker for this app: a list of the phone's videos and pictures, each
 * read out with its name, length, date and size, multi-select to import.
 */
@Composable
fun MediaPicker(onDismiss: () -> Unit, onPicked: (List<Uri>, original: Boolean) -> Unit) {
    val context = LocalContext.current
    var videos by remember { mutableStateOf(true) }
    var rows by remember { mutableStateOf<List<MediaRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var granted by remember { mutableStateOf(hasMediaPermission(context)) }
    var picked by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var original by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasMediaPermission(context)
    }

    LaunchedEffect(granted, videos) {
        if (!granted) return@LaunchedEffect
        loading = true
        rows = withContext(Dispatchers.IO) { runCatching { queryMedia(context, videos) }.getOrDefault(emptyList()) }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(Radii.xl), color = ConcatColors.page) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("选择素材", style = ConcatType.title, color = ConcatColors.fg)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    PickerTab("视频", videos) { videos = true }
                    PickerTab("图片", !videos) { videos = false }
                }
                Spacer(Modifier.height(Spacing.sm))
                when {
                    !granted -> Column(
                        Modifier.fillMaxWidth().padding(vertical = Spacing.xl),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text("需要读取手机里的视频和图片", style = ConcatType.body, color = ConcatColors.fgMuted)
                        TextButton(onClick = { permissions.launch(mediaPermissions()) }) { Text("允许访问") }
                    }
                    loading -> Text("正在读取…", style = ConcatType.body, color = ConcatColors.fgMuted, modifier = Modifier.padding(Spacing.md))
                    rows.isEmpty() -> Text("没有找到", style = ConcatType.body, color = ConcatColors.fgMuted, modifier = Modifier.padding(Spacing.md))
                    else -> {
                        LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                            items(rows, key = { it.uri.toString() }) { row ->
                                MediaRowItem(row, row.uri in picked) {
                                    picked = if (row.uri in picked) picked - row.uri else picked + row.uri
                                }
                            }
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            PickerTab("原画", original) { original = !original }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { onPicked(picked.toList(), original) },
                                enabled = picked.isNotEmpty(),
                            ) { Text("导入 ${picked.size} 个") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerTab(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    androidx.compose.foundation.layout.Box(
        Modifier
            .height(36.dp)
            .clip(shape)
            .background(if (active) ConcatColors.accentSoft else ConcatColors.raised)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = label
                if (active) selected = true
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ConcatType.label, color = if (active) ConcatColors.accent else ConcatColors.fg, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun MediaRowItem(row: MediaRow, picked: Boolean, onClick: () -> Unit) {
    val description = buildString {
        append(if (row.isVideo) "视频" else "图片")
        append("，")
        append(row.name)
        if (row.isVideo && row.durationMs > 0) append("，时长 ${clockText(row.durationMs)}")
        append("，${java.text.SimpleDateFormat("M月d日", java.util.Locale.getDefault()).format(java.util.Date(row.dateMs))}")
        append("，${sizeText(row.size)}")
        if (picked) append("，已选中")
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radii.sm))
            .background(if (picked) ConcatColors.accentSoft else ConcatColors.raised)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = description
                if (picked) selected = true
            }
            .padding(horizontal = Spacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
