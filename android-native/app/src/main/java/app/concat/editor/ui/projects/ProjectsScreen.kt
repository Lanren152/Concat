// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.projects

import android.app.Application
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.concat.editor.api.ProjectInfo
import app.concat.editor.api.TemplateInfo
import app.concat.editor.concat
import app.concat.editor.export.ExportState
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ConcatBottomSheet
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.editor.MediaPicker
import app.concat.editor.ui.editor.PendingImport
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.secondsLabel
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One project's card: its recents entry, its frame and its length when the editor left them. */
data class ProjectCard(val info: ProjectInfo, val thumbnail: ImageBitmap?, val duration: Double?)

/** One saved template bundle with its optional poster frame (F-W11). */
data class TemplateCard(val info: TemplateInfo, val poster: ImageBitmap?)

data class ProjectsUi(
    val projects: List<ProjectCard> = emptyList(),
    val templates: List<TemplateCard> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
    val fake: Boolean = false,
)

/** The aspect choices for a new project, as frame sizes. */
enum class Aspect(val label: String, val width: Int, val height: Int) {
    Portrait("9:16", 1080, 1920),
    Landscape("16:9", 1920, 1080),
    Square("1:1", 1080, 1080),
}

private const val THUMBNAIL = ".concat-thumb.png"
private const val CARD = ".concat-card.json"

/** P-07: In-memory downsampled cover cache keyed by file path + mtime so returning home never re-decodes. */
private val projectThumbCache = object : LruCache<String, ImageBitmap>(12 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = ((value.width * value.height * 4) / 1024).coerceAtLeast(1)
}

internal fun clearProjectThumbCache() = projectThumbCache.evictAll()

private fun decodeProjectThumb(file: File, maxSide: Int = 480): ImageBitmap? {
    val cacheKey = "${file.absolutePath}:${file.lastModified()}:${file.length()}"
    projectThumbCache.get(cacheKey)?.let { return it }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxSide * 2) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap() ?: return null
    projectThumbCache.put(cacheKey, decoded)
    return decoded
}

class ProjectsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.concat
    private val _ui = MutableStateFlow(ProjectsUi())
    val ui: StateFlow<ProjectsUi> = _ui

    fun reload() {
        viewModelScope.launch {
            try {
                val list = app.api.listProjects()
                val rawTemplates = runCatching { app.api.listTemplates() }.getOrDefault(emptyList())
                val (cards, templates) = withContext(Dispatchers.IO) {
                    val pCards = list.filter { File(it.path).isDirectory }.map { info -> card(info) }
                    val tCards = rawTemplates.filter { File(it.path).isDirectory }.map { tpl ->
                        val posterFile = File(tpl.path, "poster.jpg")
                        val poster = if (tpl.hasPoster && posterFile.isFile) runCatching { decodeProjectThumb(posterFile, 320) }.getOrNull() else null
                        TemplateCard(tpl, poster)
                    }
                    pCards to tCards
                }
                _ui.update { it.copy(projects = cards, templates = templates, loading = false, fake = app.api.engine.isFake) }
            } catch (error: Exception) {
                _ui.update { it.copy(loading = false, message = error.message) }
            }
        }
    }

    /** Creates a new project from a saved template bundle and opens it (F-W11). */
    fun createFromTemplate(template: TemplateInfo, name: String, onOpen: (String) -> Unit) {
        if (template.slots.isNotEmpty()) {
            _ui.update { it.copy(message = "该模板包含 ${template.slots.size} 个占位槽位，当前手机端暂仅支持直接套用无空槽位的自建模板。") }
            return
        }
        viewModelScope.launch {
            try {
                val path = app.api.instantiateTemplate(template.path, app.projectsDir.absolutePath, name.trim())
                onOpen(path)
            } catch (error: Exception) {
                _ui.update { it.copy(message = error.message ?: "套用模板失败。") }
            }
        }
    }

    /** Deletes a saved template folder from disk. */
    fun deleteTemplate(template: TemplateInfo) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { File(template.path).deleteRecursively() }.getOrDefault(false)
            }
            _ui.update { it.copy(message = if (ok) "已删除模板「${template.name}」。" else "删除模板失败。") }
            reload()
        }
    }

    /** The frame the editor left in the folder; the in-memory engine paints one on asking. */
    private suspend fun card(info: ProjectInfo): ProjectCard {
        val folder = File(info.path)
        val thumb = File(folder, THUMBNAIL)
        if (!thumb.exists() && app.api.engine.isFake) {
            try {
                app.api.previewFrameTo(info.path, 0.5, thumb.absolutePath, 270, (270.0 * info.height / info.width.coerceAtLeast(1)).toInt())
            } catch (_: Exception) {
            }
        }
        val image = if (thumb.exists()) {
            try {
                decodeProjectThumb(thumb)
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        val duration = try {
            File(folder, CARD).takeIf { it.exists() }?.let { JSONObject(it.readText()).optDouble("duration").takeIf { d -> !d.isNaN() && d > 0 } }
        } catch (_: Exception) {
            null
        }
        return ProjectCard(info, image, duration)
    }

    fun create(name: String, aspect: Aspect, onOpen: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val path = app.api.createProject(app.projectsDir.absolutePath, name.trim(), aspect.width, aspect.height, 30)
                onOpen(path)
            } catch (error: Exception) {
                _ui.update { it.copy(message = error.message) }
            }
        }
    }

    /** Creates a project with a timestamped unique name and default portrait frame (auto-matched on first visual import). */
    fun createDefault(onOpen: (String) -> Unit) {
        val base = "项目 " + SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date())
        create(uniqueName(base), Aspect.Portrait, onOpen)
    }

    /** A new name: open, `project.save` with the name, close. */
    fun rename(project: ProjectInfo, name: String) {
        viewModelScope.launch {
            var opened = false
            try {
                app.api.open(project.path)
                opened = true
                app.api.rename(project.path, name.trim())
            } catch (error: Exception) {
                _ui.update { it.copy(message = error.message ?: "重命名失败。") }
            } finally {
                if (opened) runCatching { app.api.close(project.path, save = false) }
            }
            reload()
        }
    }

    private var duplicating = false

    /** The folder copied beside itself, then renamed as a project of its own. */
    fun duplicate(project: ProjectInfo) {
        if (duplicating) return
        duplicating = true
        viewModelScope.launch {
            var openedPath: String? = null
            try {
                val source = File(project.path)
                val name = uniqueName("${project.name} 副本")
                val stem = name.replace(Regex("[^A-Za-z0-9_-]"), "_").trim('_').ifBlank { "project" }
                var target = File(source.parentFile, stem)
                var suffix = 2
                while (target.exists()) {
                    target = File(source.parentFile, "${stem}_$suffix")
                    suffix += 1
                }
                withContext(Dispatchers.IO) { source.copyRecursively(target, overwrite = false) }
                app.api.open(target.absolutePath)
                openedPath = target.absolutePath
                app.api.rename(target.absolutePath, name)
            } catch (error: Exception) {
                _ui.update { it.copy(message = error.message ?: "复制项目失败。") }
            } finally {
                openedPath?.let { runCatching { app.api.close(it, save = false) } }
                duplicating = false
            }
            reload()
        }
    }

    private fun uniqueName(base: String): String {
        val taken = _ui.value.projects.map { it.info.name }.toSet()
        if (base !in taken) return base
        var n = 2
        while ("$base $n" in taken) n++
        return "$base $n"
    }

    /** Every media path a project names; null when the project cannot be read. */
    private suspend fun mediaPathsOf(path: String): Set<String>? =
        runCatching { app.api.mediaPaths(path).mapTo(mutableSetOf()) { canonical(it) } }.getOrNull()

    private fun canonical(path: String): String = runCatching { File(path).canonicalPath }.getOrDefault(path)

    private var deleting = false

    fun delete(project: ProjectInfo) {
        if (deleting) return
        deleting = true
        viewModelScope.launch {
            var note = ""
            try {
                // A folder being rendered is read by the encoder as it
                // goes; deleting it now fails the export and loses the work.
                val rendering = app.exports.state.value as? ExportState.Running
                if (rendering != null && canonical(rendering.projectPath) == canonical(project.path)) {
                    deleting = false
                    _ui.update { it.copy(message = "这个工程正在导出，先等它结束或取消再删。") }
                    return@launch
                }
                // Every media file any project names, read from the documents
                // on disk: the recents list is capped at forty, the folders
                // are not. If a folder cannot be read, no media is deleted.
                val own = mediaPathsOf(project.path)
                var complete = own != null
                val elsewhere = mutableSetOf<String>()
                val others = app.projectsDir.listFiles().orEmpty().filter { dir ->
                    dir.isDirectory && canonical(dir.path) != canonical(project.path) &&
                        (File(dir, "project.concat").exists() || File(dir, "concat.json").exists() || File(dir, "wolfcut.json").exists())
                }
                for (dir in others) {
                    val paths = mediaPathsOf(dir.path)
                    if (paths == null) {
                        complete = false
                        break
                    }
                    elsewhere += paths
                }
                val running = app.exports.state.value is ExportState.Running
                var removed = 0
                withContext(Dispatchers.IO) {
                    if (complete && !running) {
                        // Only files inside the app's own bin, and only ones
                        // no other project names.
                        val pool = canonical(app.mediaDir.absolutePath) + File.separator
                        own.orEmpty()
                            .filter { it !in elsewhere && it.startsWith(pool) }
                            .forEach { if (runCatching { File(it).delete() }.getOrDefault(false)) removed += 1 }
                    }
                    File(project.path).deleteRecursively()
                }
                note = when {
                    running -> "正在导出，工程已删除，素材先保留。"
                    !complete -> "有工程读不出来，素材已保留。"
                    removed > 0 -> "已删除工程，并清掉 $removed 个只被它使用的素材。"
                    else -> "已删除工程。"
                }
            } catch (error: Exception) {
                note = error.message ?: "删除没有完成。"
            }
            deleting = false
            _ui.update { it.copy(message = note) }
            reload()
        }
    }

    fun dismissMessage() = _ui.update { it.copy(message = null) }
}

/**
 * Home: a big New project card, quick actions, and the projects as a grid
 * of cards with their frames, lengths and dates. A long press on a card
 * renames, duplicates or deletes it.
 */
@Composable
fun ProjectsScreen(
    onOpen: (path: String, tool: String?, initialImport: PendingImport?) -> Unit,
    onSettings: () -> Unit = {},
    model: ProjectsViewModel = viewModel(),
) {
    val ui by model.ui.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var pickingForTool by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<ProjectInfo?>(null) }
    var deleting by remember { mutableStateOf<ProjectInfo?>(null) }
    var templatesOpen by remember { mutableStateOf(false) }
    var applyingTemplate by remember { mutableStateOf<TemplateInfo?>(null) }
    var deletingTemplate by remember { mutableStateOf<TemplateInfo?>(null) }
    LaunchedEffect(Unit) { model.reload() }
    val shown = ui.projects.filter { query.isBlank() || it.info.name.contains(query.trim(), ignoreCase = true) }

    Box(Modifier.fillMaxSize().background(ConcatColors.page)) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .then(if (pickingForTool != null) Modifier.clearAndSetSemantics {} else Modifier),
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text("Concat", style = ConcatType.display, color = ConcatColors.fg, modifier = Modifier.weight(1f))
                    GhostButton(
                        if (ui.templates.isEmpty()) "我的模板" else "模板 ${ui.templates.size}",
                        onClick = { templatesOpen = true },
                        icon = ConcatIcons.Slot,
                        height = 36.dp,
                    )
                    IconAction(ConcatIcons.Settings, "设置", onSettings)
                }
                if (ui.fake) {
                    Text("内存引擎：未包含原生库", style = ConcatType.caption, color = ConcatColors.fgDim)
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { NewProjectCard { pickingForTool = "" } }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                QuickAction(ConcatIcons.Razor, "剪口播", Modifier.weight(1f)) { pickingForTool = "talkcut" }
                QuickAction(ConcatIcons.Captions, "做字幕", Modifier.weight(1f)) { pickingForTool = "captions" }
                QuickAction(ConcatIcons.Mic, "文字朗读", Modifier.weight(1f)) {
                    model.createDefault { path -> onOpen(path, "speech", null) }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.padding(top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("项目", style = ConcatType.title, color = ConcatColors.fg, modifier = Modifier.semantics { heading() })
                if (ui.projects.isNotEmpty()) {
                    Text("  ${ui.projects.size}", style = ConcatType.label, color = ConcatColors.fgDim)
                }
                Spacer(Modifier.weight(1f))
                IconAction(if (searching) ConcatIcons.Close else ConcatIcons.Search, if (searching) "停止搜索" else "搜索", {
                    searching = !searching
                    if (!searching) query = ""
                }, size = 20.dp)
            }
        }
        if (searching) {
            item(span = { GridItemSpan(maxLineSpan) }) { SearchField(query) { query = it } }
        }
        if (!ui.loading && shown.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (ui.projects.isEmpty()) "还没有项目，从上面新建一个。" else "没有匹配 \"$query\"。",
                    style = ConcatType.body,
                    color = ConcatColors.fgMuted,
                    modifier = Modifier.padding(vertical = Spacing.xl),
                )
            }
        }
        items(shown, key = { it.info.path }) { card ->
            ProjectTile(
                card,
                onOpen = { onOpen(card.info.path, null, null) },
                onRename = { renaming = card.info },
                onDuplicate = { model.duplicate(card.info) },
                onDelete = { deleting = card.info },
            )
        }
    }

    pickingForTool?.let { tool ->
        MediaPicker(
            onDismiss = { pickingForTool = null },
            onPicked = { uris, original ->
                pickingForTool = null
                model.createDefault { path ->
                    onOpen(path, tool.ifEmpty { null }, PendingImport(uris, original))
                }
            },
            onBlankProject = if (tool.isEmpty()) ({
                pickingForTool = null
                model.createDefault { path -> onOpen(path, null, null) }
            }) else null,
            videosOnly = tool == "talkcut" || tool == "captions",
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        )
    }
    }
    renaming?.let { project ->
        NameDialog("重命名项目", project.name, "重命名", onDismiss = { renaming = null }) {
            model.rename(project, it)
            renaming = null
        }
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("删除 \"${project.name}\"？", style = ConcatType.title) },
            text = {
                Text(
                    "项目文件夹，以及只被它使用的应用内素材（含录音和朗读音频），会被永久删除，无法恢复。从手机相册选的原文件不受影响。",
                    style = ConcatType.body,
                    color = ConcatColors.fgMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    model.delete(project)
                    deleting = null
                }) { Text("永久删除", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("保留") } },
        )
    }
    if (templatesOpen) {
        TemplatesSheet(
            templates = ui.templates,
            onApply = { tpl ->
                templatesOpen = false
                applyingTemplate = tpl
            },
            onDelete = { tpl -> deletingTemplate = tpl },
            onDismiss = { templatesOpen = false },
        )
    }
    applyingTemplate?.let { tpl ->
        val defaultProjectName = "${tpl.name} " + SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date())
        NameDialog("从模板新建项目", defaultProjectName, "创建并打开", onDismiss = { applyingTemplate = null }) { projectName ->
            applyingTemplate = null
            model.createFromTemplate(tpl, projectName) { path -> onOpen(path, null, null) }
        }
    }
    deletingTemplate?.let { tpl ->
        AlertDialog(
            onDismissRequest = { deletingTemplate = null },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("删除模板「${tpl.name}」？", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = {
                Text(
                    "删除后模板文件会从手机移除，已用它创建的项目不受影响。",
                    style = ConcatType.body,
                    color = ConcatColors.fgMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    model.deleteTemplate(tpl)
                    deletingTemplate = null
                }) { Text("删除模板", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingTemplate = null }) { Text("保留") } },
        )
    }
    ui.message?.let { message ->
        AlertDialog(
            onDismissRequest = model::dismissMessage,
            containerColor = ConcatColors.dialogSurface,
            confirmButton = { TextButton(onClick = model::dismissMessage) { Text("确定") } },
            text = { Text(message) },
        )
    }
}

@Composable
private fun TemplatesSheet(
    templates: List<TemplateCard>,
    onApply: (TemplateInfo) -> Unit,
    onDelete: (TemplateInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    ConcatBottomSheet(
        title = "我的模板",
        onDismiss = onDismiss,
    ) {
        if (templates.isEmpty()) {
            Text(
                "还没有模板，可在「画布与项目 → 存为我的模板」里保存。",
                style = ConcatType.bodySmall,
                color = ConcatColors.fgMuted,
                modifier = Modifier.padding(vertical = Spacing.md),
            )
            return@ConcatBottomSheet
        }
        for (card in templates) {
            val tpl = card.info
            val shape = RoundedCornerShape(Radii.lg)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(ConcatColors.controlWell)
                    .border(1.dp, ConcatColors.line, shape)
                    .padding(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(Radii.sm))
                        .background(ConcatColors.chrome),
                    contentAlignment = Alignment.Center,
                ) {
                    if (card.poster != null) {
                        Image(card.poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        ConcatIcon(ConcatIcons.Slot, tint = ConcatColors.fgMuted, size = 22.dp)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        tpl.name,
                        style = ConcatType.body,
                        color = ConcatColors.fgHot,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val usable = tpl.slots.isEmpty()
                    val slotNote = if (usable) "直接套用" else "含 ${tpl.slots.size} 个占位槽，暂不支持手机套用"
                    Text(
                        "${tpl.width}×${tpl.height} · $slotNote",
                        style = ConcatType.caption,
                        color = if (usable) ConcatColors.fgMuted else ConcatColors.warn,
                    )
                }
                AccentButton(
                    if (tpl.slots.isEmpty()) "套用" else "暂不支持",
                    onClick = { onApply(tpl) },
                    enabled = tpl.slots.isEmpty(),
                    height = 36.dp,
                    modifier = Modifier.semantics {
                        contentDescription = if (tpl.slots.isEmpty()) "套用模板 ${tpl.name}" else "模板 ${tpl.name} 含占位槽，暂不支持手机套用"
                    },
                )
                IconAction(
                    ConcatIcons.Trash,
                    "删除模板 ${tpl.name}",
                    { onDelete(tpl) },
                    tint = ConcatColors.danger,
                    size = 18.dp,
                    box = 44.dp,
                )
            }
        }
    }
}

@Composable
private fun NewProjectCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radii.xl)
    Box(
        Modifier.fillMaxWidth().height(104.dp).clip(shape)
            .background(Brush.linearGradient(listOf(ConcatColors.accentSoft, ConcatColors.dockSurface, ConcatColors.chrome)))
            .border(1.dp, ConcatColors.rimHighlight, shape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "新建项目" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.padding(horizontal = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(50.dp).clip(CircleShape).background(ConcatColors.accent), contentAlignment = Alignment.Center) {
                ConcatIcon(ConcatIcons.Plus, tint = ConcatColors.onAccent, size = 26.dp)
            }
            Spacer(Modifier.width(Spacing.md))
            Text("新建项目", style = ConcatType.title.copy(fontSize = ConcatType.title.fontSize * 1.15f), color = ConcatColors.fgHot, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, modifier: Modifier, note: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radii.lg)
    Column(
        modifier.height(78.dp).clip(shape)
            .background(ConcatColors.dockSurface)
            .border(1.dp, ConcatColors.line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = if (note != null) "$label，$note" else label }
            .padding(Spacing.md),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(ConcatColors.controlFill), contentAlignment = Alignment.Center) {
                ConcatIcon(icon, tint = if (enabled) ConcatColors.accent else ConcatColors.fgDim, size = 16.dp)
            }
            Spacer(Modifier.weight(1f))
            if (note != null) {
                Text(note, style = ConcatType.badge, color = ConcatColors.fgDim,
                    modifier = Modifier.clip(RoundedCornerShape(Radii.xs)).background(ConcatColors.controlFill).padding(horizontal = 5.dp, vertical = 2.dp).clearAndSetSemantics {})
            }
        }
        Text(label, style = ConcatType.label, color = if (enabled) ConcatColors.fgHot else ConcatColors.fgDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = ConcatType.body.copy(color = ConcatColors.fg),
        cursorBrush = SolidColor(ConcatColors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = Modifier.focusRequester(focus),
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(Radii.md)).background(ConcatColors.launchField).padding(start = Spacing.md, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConcatIcon(ConcatIcons.Search, tint = ConcatColors.fgDim, size = 18.dp)
                Spacer(Modifier.width(Spacing.sm))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("搜索项目", style = ConcatType.body, color = ConcatColors.fgDim)
                    field()
                }
                if (query.isNotEmpty()) {
                    IconAction(ConcatIcons.Close, "清空搜索", { onChange("") }, size = 16.dp, box = 40.dp)
                }
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectTile(card: ProjectCard, onOpen: () -> Unit, onRename: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val project = card.info
    val shapeLabel = when {
        project.width == project.height -> "方形"
        project.width > project.height -> "横屏"
        else -> "竖屏"
    }
    val spoken = buildString {
        append(project.name)
        card.duration?.let { append("，时长 ${app.concat.editor.ui.spokenSeconds(it)}") }
        append("，$shapeLabel")
        val opened = openedLabel(project.openedAt)
        if (opened.isNotBlank()) append("，$opened")
    }
    Column(
        Modifier.clip(RoundedCornerShape(Radii.lg)).combinedClickable(
            onClick = onOpen,
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menu = true
            },
            onLongClickLabel = "更多",
        ).semantics {
            contentDescription = spoken
            customActions = listOf(
                CustomAccessibilityAction("重命名") { onRename(); true },
                CustomAccessibilityAction("复制") { onDuplicate(); true },
                CustomAccessibilityAction("删除") { onDelete(); true },
            )
        },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.92f).clip(RoundedCornerShape(Radii.lg)).background(ConcatColors.launchPanel)) {
            if (card.thumbnail != null) {
                Image(card.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                val hue = (project.name.hashCode() and 0xff) * 360f / 256f
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsv(hue, 0.35f, 0.32f), Color.hsv((hue + 40) % 360f, 0.4f, 0.14f)))),
                    contentAlignment = Alignment.Center,
                ) { ConcatIcon(ConcatIcons.Film, tint = Color.White.copy(alpha = 0.5f), size = 28.dp) }
            }
            card.duration?.let {
                Text(
                    secondsLabel(it),
                    style = ConcatType.badge.copy(fontFeatureSettings = "tnum"),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.sm)
                        .clip(RoundedCornerShape(Radii.xs)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 5.dp, vertical = 2.dp).clearAndSetSemantics {},
                )
            }
            Text(
                "${project.width}x${project.height}",
                style = ConcatType.badge,
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopStart).padding(Spacing.sm)
                    .clip(RoundedCornerShape(Radii.xs)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 5.dp, vertical = 2.dp).clearAndSetSemantics {},
            )
            Box(Modifier.align(Alignment.TopEnd)) {
                IconAction(ConcatIcons.More, "${project.name}，更多操作", { menu = true }, tint = Color.White, size = 18.dp, box = 44.dp)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = ConcatColors.dialogSurface) {
                    DropdownMenuItem(text = { Text("重命名") }, leadingIcon = { ConcatIcon(ConcatIcons.TextMark, size = 18.dp) }, onClick = {
                        menu = false
                        onRename()
                    })
                    DropdownMenuItem(text = { Text("复制") }, leadingIcon = { ConcatIcon(ConcatIcons.Copy, size = 18.dp) }, onClick = {
                        menu = false
                        onDuplicate()
                    })
                    DropdownMenuItem(text = { Text("删除", color = ConcatColors.danger) }, leadingIcon = { ConcatIcon(ConcatIcons.Trash, tint = ConcatColors.danger, size = 18.dp) }, onClick = {
                        menu = false
                        onDelete()
                    })
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(project.name, style = ConcatType.label.copy(fontSize = ConcatType.body.fontSize), color = ConcatColors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp).clearAndSetSemantics {})
        Text(openedLabel(project.openedAt), style = ConcatType.caption, color = ConcatColors.fgDim, modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp).clearAndSetSemantics {})
    }
}

/** When it was last opened: recents give milliseconds (the in-memory engine) or seconds (the engine). */
private fun openedLabel(openedAt: Long): String {
    if (openedAt <= 0) return ""
    val ms = if (openedAt < 100_000_000_000L) openedAt * 1000 else openedAt
    return DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
}

@Composable
private fun NameDialog(title: String, current: String, action: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.dialogSurface,
        title = { Text(title, style = ConcatType.title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onDone(name) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
