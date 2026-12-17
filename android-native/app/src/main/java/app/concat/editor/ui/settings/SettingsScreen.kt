// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.settings

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.concat.editor.BuildConfig
import app.concat.editor.EditorPrefs
import app.concat.editor.api.ModelInfo
import app.concat.editor.api.VersionInfo
import app.concat.editor.concat
import app.concat.editor.models.ModelDownload
import app.concat.editor.models.sizeLabel
import org.json.JSONObject
import app.concat.editor.ui.components.DangerButton
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.editor.ModelFacts
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.concat
    val models = app.models
    val fake get() = app.api.engine.isFake
    private val _version = MutableStateFlow<VersionInfo?>(null)
    val version: StateFlow<VersionInfo?> = _version
    private val _storage = MutableStateFlow<StorageReport?>(null)
    val storage: StateFlow<StorageReport?> = _storage
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _extraModels = MutableStateFlow<List<ExtraModelItem>>(emptyList())
    val extraModels: StateFlow<List<ExtraModelItem>> = _extraModels

    fun load() {
        models.refresh()
        refreshExtraModels()
        viewModelScope.launch {
            _version.value = try {
                app.api.version()
            } catch (_: Exception) {
                null
            }
        }
    }

    fun refreshExtraModels() {
        viewModelScope.launch {
            _extraModels.value = withContext(Dispatchers.IO) { scanExtraModels() }
        }
    }

    fun deleteExtraModel(item: ExtraModelItem, onResult: (String) -> Unit) {
        viewModelScope.launch {
            var freed = 0L
            withContext(Dispatchers.IO) {
                for (path in item.paths) {
                    val f = File(path)
                    if (f.isFile) {
                        val len = f.length()
                        if (runCatching { f.delete() }.getOrDefault(false)) freed += len
                    }
                }
            }
            _extraModels.value = withContext(Dispatchers.IO) { scanExtraModels() }
            onResult("已删除「${item.label}」，释放 ${storageLabel(freed)}。")
        }
    }

    private fun scanExtraModels(): List<ExtraModelItem> {
        val dir = File(app.filesDir, "app.concat.editor/cutout-models")
        if (!dir.isDirectory) return emptyList()
        val groups = listOf(
            Triple("portrait-cutout", "视频人像抠像", listOf("rvm-mobilenetv3.onnx", "rvm-resnet50.onnx")),
            Triple("object-cutout", "物体与照片抠像", listOf("isnet-general-use.onnx", "birefnet-v2-lite-int8.onnx")),
            Triple("brush-cutout", "画笔修正", listOf("slimsam-77-encoder.onnx", "slimsam-77-decoder.onnx")),
            Triple("enhance", "画质增强", listOf("realesr-general-x4v3.onnx")),
            Triple("vocals", "歌曲人声与伴奏分离", listOf("spleeter-2stems-vocals.fp16.onnx", "spleeter-2stems-accompaniment.fp16.onnx")),
        )
        return groups.mapNotNull { (id, label, names) ->
            val files = names.map { File(dir, it) }.filter { it.isFile }
            if (files.isEmpty()) null
            else ExtraModelItem(id, label, files.sumOf { it.length() }, files.map { it.absolutePath })
        }
    }

    /** Talks to the engine's read-only media scan: no project is opened. */
    private suspend fun mediaOf(path: String): List<String>? = runCatching { app.api.mediaPaths(path) }.getOrNull()

    /** Walks every project and the shared media pool, reading each project's document from disk. */
    fun scanStorage() {
        if (_scanning.value) return
        _scanning.value = true
        viewModelScope.launch {
            _storage.value = withContext(Dispatchers.IO) { readStorage() }
            _scanning.value = false
        }
    }

    /**
     * Deletes media files no project names, and only the ones the person
     * confirmed: the list on screen and the fresh scan are intersected.
     * Refuses when any project cannot be read.
     */
    fun cleanUnused(confirmed: List<String>, onResult: (String) -> Unit) {
        if (_scanning.value) return
        _scanning.value = true
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) { readStorage() }
            if (!report.complete) {
                _storage.value = report
                _scanning.value = false
                onResult("有工程读不出来，为了安全没有删除任何素材。")
                return@launch
            }
            val still = report.unusedPaths.toSet()
            var deleted = 0
            var failed = 0
            var bytes = 0L
            withContext(Dispatchers.IO) {
                for (path in confirmed) {
                    if (path !in still) continue
                    val file = File(path)
                    val length = file.length()
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        deleted += 1
                        bytes += length
                    } else {
                        failed += 1
                    }
                }
            }
            _storage.value = withContext(Dispatchers.IO) { readStorage() }
            _scanning.value = false
            onResult(
                when {
                    deleted == 0 && failed == 0 -> "没有可清理的素材。"
                    failed > 0 -> "已删除 $deleted 个未使用素材，释放 ${storageLabel(bytes)}；另有 $failed 个删不掉。"
                    else -> "已删除 $deleted 个未使用素材，释放 ${storageLabel(bytes)}。"
                },
            )
        }
    }

    /** Clears rebuildable proxy, filmstrip thumbnail cache and unreferenced temp copies. */
    fun cleanCache(confirmed: List<String>, onResult: (String) -> Unit) {
        if (_scanning.value) return
        _scanning.value = true
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) { readStorage() }
            val still = report.cachePaths.toSet()
            var deleted = 0
            var bytes = 0L
            withContext(Dispatchers.IO) {
                for (path in confirmed) {
                    if (path !in still) continue
                    val file = File(path)
                    val length = file.length()
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        deleted += 1
                        bytes += length
                    }
                }
            }
            _storage.value = withContext(Dispatchers.IO) { readStorage() }
            _scanning.value = false
            onResult(
                if (deleted == 0) "没有可清理的缓存。"
                else "已清理 $deleted 个缓存文件，释放 ${storageLabel(bytes)}。",
            )
        }
    }

    private suspend fun readStorage(): StorageReport {
        val dirs = app.projectsDir.listFiles()
            ?.filter { dir ->
                dir.isDirectory && (
                    File(dir, "project.concat").exists() ||
                        File(dir, "concat.json").exists() ||
                        File(dir, "wolfcut.json").exists()
                    )
            }
            .orEmpty()
        val recentsNames = runCatching { app.api.listProjects() }
            .getOrDefault(emptyList())
            .associate { canonical(it.path) to it.name }
        fun displayName(dir: File): String {
            recentsNames[canonical(dir.path)]?.takeIf { it.isNotBlank() }?.let { return it }
            for (fname in listOf("project.concat", "concat.json", "wolfcut.json")) {
                val f = File(dir, fname)
                if (f.isFile && f.length() < 2 * 1024 * 1024) {
                    val parsed = runCatching { JSONObject(f.readText()).optString("name") }.getOrNull()
                    if (!parsed.isNullOrBlank()) return parsed
                }
            }
            return dir.name
        }
        val projects = mutableListOf<ProjectStorage>()
        val used = mutableSetOf<String>()
        var complete = true
        for (dir in dirs) {
            // The engine reads the document itself: every timeline's clips,
            // background pictures and a picture cover, without opening the
            // project or touching the recents order.
            val paths = mediaOf(dir.path)
            if (paths == null) {
                // A project that cannot be read might use any file: no cleanup.
                complete = false
                projects += ProjectStorage(displayName(dir), folderBytes(dir), 0, 0)
                continue
            }
            val named = paths.mapTo(mutableSetOf()) { canonical(it) }
            used += named
            projects += ProjectStorage(
                name = displayName(dir),
                folderBytes = folderBytes(dir),
                mediaCount = named.size,
                mediaBytes = named.sumOf { File(it).length() },
            )
        }
        val pool = app.mediaDir.listFiles()?.filter { it.isFile }.orEmpty()
        val unused = pool.filter { canonical(it.absolutePath) !in used }
        val cacheFiles = mutableListOf<File>()
        // 1. Rebuildable proxy files under each project's cache/proxy/
        for (dir in dirs) {
            val proxyDir = File(dir, "cache/proxy")
            if (proxyDir.isDirectory) {
                proxyDir.walkTopDown().filter { it.isFile }.forEach { cacheFiles += it }
            }
            // 2. Unreferenced temp copies (enhance-*, reversed-*) directly under cache/
            if (complete) {
                File(dir, "cache").listFiles()?.filter { f ->
                    f.isFile && (f.name.startsWith("enhance-") || f.name.startsWith("reversed-")) &&
                        canonical(f.absolutePath) !in used
                }?.forEach { cacheFiles += it }
            }
        }
        // 3. Filmstrip disk cache
        val filmstrips = File(app.cacheDir, "filmstrips")
        if (filmstrips.isDirectory) {
            filmstrips.walkTopDown().filter { it.isFile }.forEach { cacheFiles += it }
        }
        return StorageReport(
            projects = projects.sortedBy { it.name },
            folderBytes = projects.sumOf { it.folderBytes },
            mediaCount = pool.size,
            mediaBytes = pool.sumOf { it.length() },
            unusedCount = unused.size,
            unusedBytes = unused.sumOf { it.length() },
            unusedPaths = unused.map { it.absolutePath },
            cacheCount = cacheFiles.size,
            cacheBytes = cacheFiles.sumOf { it.length() },
            cachePaths = cacheFiles.map { it.absolutePath },
            complete = complete,
        )
    }

    private fun canonical(path: String): String = runCatching { File(path).canonicalPath }.getOrDefault(path)

    private fun folderBytes(dir: File): Long =
        runCatching { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
}

data class ProjectStorage(val name: String, val folderBytes: Long, val mediaCount: Int, val mediaBytes: Long)

data class ExtraModelItem(val id: String, val label: String, val sizeBytes: Long, val paths: List<String>)

data class StorageReport(
    val projects: List<ProjectStorage>,
    val folderBytes: Long,
    val mediaCount: Int,
    val mediaBytes: Long,
    val unusedCount: Int,
    val unusedBytes: Long,
    val unusedPaths: List<String>,
    val cacheCount: Int = 0,
    val cacheBytes: Long = 0L,
    val cachePaths: List<String> = emptyList(),
    val complete: Boolean,
)

/** Bytes as a person reads them; zero is "0 B", not a model's "内置". */
private fun storageLabel(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "${(bytes / 1000).coerceAtLeast(1)} KB"
    else -> "$bytes B"
}

/**
 * Settings: the speech models (download, delete) and what this build is.
 * There is no log to share: the API offers none, so the engine's lines go
 * to logcat only.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, model: SettingsViewModel = viewModel()) {
    val context = LocalContext.current
    val highRam = remember(context) { app.concat.editor.models.SherpaModels.isHighRamDevice(context) }
    val models by model.models.state.collectAsStateWithLifecycle()
    val extraModels by model.extraModels.collectAsStateWithLifecycle()
    val version by model.version.collectAsStateWithLifecycle()
    val screenView = LocalView.current
    var deleting by remember { mutableStateOf<ModelInfo?>(null) }
    var deletingExtra by remember { mutableStateOf<ExtraModelItem?>(null) }
    LaunchedEffect(Unit) { model.load() }
    BackHandler(onBack = onBack)

    Column(
        Modifier
            .fillMaxSize()
            .background(ConcatColors.page)
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).background(ConcatColors.chrome).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(ConcatIcons.ChevronLeft, "返回", onBack, box = 44.dp)
            Text("设置", style = ConcatType.title, color = ConcatColors.fgHot)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            item { Heading("编辑与播报") }
            item { BehaviorSection() }
            item { Heading("字幕模型") }
            items(models.info.transcribers, key = { "t-${it.id}" }) { info ->
                ModelRow(
                    info,
                    models.downloads[info.id],
                    onDownload = { model.models.download(info) },
                    onCancel = { model.models.cancelDownload(info.id) },
                    onDelete = { deleting = info },
                )
            }
            item { Heading("朗读模型") }
            items(models.info.speech, key = { "s-${it.id}" }) { info ->
                ModelRow(
                    info,
                    models.downloads[info.id],
                    onDownload = { model.models.download(info) },
                    onCancel = { model.models.cancelDownload(info.id) },
                    onDelete = { deleting = info },
                )
            }
            if (!models.loaded) item { Text("加载中…", color = ConcatColors.fgMuted, style = ConcatType.caption) }
            if (extraModels.isNotEmpty()) {
                item { Heading("画面与音频模型") }
                items(extraModels, key = { "extra-${it.id}" }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg))
                            .background(ConcatColors.dockSurface)
                            .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.lg))
                            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.label, color = ConcatColors.fg, style = ConcatType.body.copy(fontWeight = FontWeight.Medium))
                            Text(storageLabel(item.sizeBytes), color = ConcatColors.fgMuted, style = ConcatType.caption)
                        }
                        TextButton(
                            onClick = { deletingExtra = item },
                            modifier = Modifier.semantics { contentDescription = "删除${item.label}模型" },
                        ) { Text("删除", color = ConcatColors.danger, modifier = Modifier.clearAndSetSemantics {}) }
                    }
                }
            }
            item { Heading("云端语音（小米 MiMo）") }
            item {
                val context = LocalContext.current
                var hasKey by remember { mutableStateOf(app.concat.editor.cloud.MiMoTts.hasKey(context)) }
                var value by remember { mutableStateOf("") }
                var showKey by remember { mutableStateOf(false) }
                var confirmClearKey by remember { mutableStateOf(false) }
                var testNote by remember { mutableStateOf<String?>(null) }
                var testing by remember { mutableStateOf(false) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val view = androidx.compose.ui.platform.LocalView.current
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg))
                        .background(ConcatColors.dockSurface)
                        .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.lg))
                        .padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (hasKey) "已保存 API Key，输入新的可以替换。" else "填入小米 MiMo 开放平台的 API Key，云端朗读才会启用。",
                        color = ConcatColors.fgMuted,
                        style = ConcatType.caption,
                    )
                    OutlinedTextField(
                        value = value,
                        onValueChange = {
                            value = it
                            testNote = null
                        },
                        singleLine = true,
                        label = { Text("API Key") },
                        visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        trailingIcon = {
                            IconAction(
                                if (showKey) ConcatIcons.EyeOff else ConcatIcons.Eye,
                                if (showKey) "隐藏 API Key" else "显示 API Key",
                                { showKey = !showKey },
                                size = 18.dp,
                                box = 44.dp,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton(
                            "保存",
                            onClick = {
                                app.concat.editor.cloud.MiMoTts.saveKey(context, value)
                                value = ""
                                testNote = null
                                hasKey = app.concat.editor.cloud.MiMoTts.hasKey(context)
                            },
                            enabled = value.isNotBlank(),
                        )
                        if (hasKey) {
                            TextButton(onClick = { confirmClearKey = true }) { Text("清除", color = ConcatColors.danger) }
                        }
                if (confirmClearKey) {
                    AlertDialog(
                        onDismissRequest = { confirmClearKey = false },
                        containerColor = ConcatColors.dialogSurface,
                        title = { Text("清除 API Key", style = ConcatType.title, color = ConcatColors.fgHot) },
                        text = { Text("清除已保存的小米 MiMo API Key？清除后云端朗读将暂停使用，直到重新填写。") },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmClearKey = false
                                app.concat.editor.cloud.MiMoTts.saveKey(context, "")
                                hasKey = false
                                value = ""
                                testNote = null
                            }) { Text("清除", color = ConcatColors.danger) }
                        },
                        dismissButton = { TextButton(onClick = { confirmClearKey = false }) { Text("保留") } },
                    )
                }
                        GhostButton(
                            if (testing) "正在测试…" else "测试",
                            onClick = {
                                val key = value.trim().ifBlank { app.concat.editor.cloud.MiMoTts.key(context) }
                                testing = true
                                testNote = "正在测试…"
                                view.announceForAccessibility("正在测试小米云端语音。")
                                scope.launch {
                                    val result = runCatching {
                                        app.concat.editor.cloud.MiMoTts.synthesize(key, "你好，这是云端语音测试。", app.concat.editor.cloud.MiMoTts.voice(context))
                                    }
                                    testing = false
                                    result.onSuccess { audio ->
                                        val size = "${(audio.size + 1023) / 1024} KB"
                                        testNote = "测试成功：云端返回了 $size 音频，Key 有效。"
                                        view.announceForAccessibility("测试成功，云端返回了 $size 音频，Key 有效。")
                                    }.onFailure { error ->
                                        val message = error.message ?: "未知错误"
                                        testNote = "测试失败：$message"
                                        view.announceForAccessibility("测试失败：$message")
                                    }
                                }
                            },
                            enabled = !testing && (value.isNotBlank() || hasKey),
                        )
                    }
                    testNote?.let { Text(it, color = ConcatColors.fgMuted, style = ConcatType.caption) }
                    Text("Key 用系统密钥库加密，只存在这台手机；云端朗读会把文字发到小米服务器。", color = ConcatColors.fgMuted, style = ConcatType.caption)
                }
            }
            item { Heading("存储管理") }
            item { StorageSection(model) }
            item { Heading("关于") }
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg))
                        .background(ConcatColors.dockSurface)
                        .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.lg))
                        .padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    About("应用", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    About("引擎", version?.concat ?: "...")
                    About("API", version?.apiVersion ?: "...")
                    About("运行于", if (model.fake) "内存引擎" else "原生引擎")
                    if (!version?.capabilities.isNullOrEmpty()) About("能力", version?.capabilities.orEmpty().joinToString(", "))
                }
            }
            item {
                val context = LocalContext.current
                var noLog by remember { mutableStateOf(false) }
                GhostButton("分享日志", onClick = { noLog = !shareLatestLog(context) }, modifier = Modifier.fillMaxWidth())
                if (noLog) Text("还没有日志。", color = ConcatColors.fgMuted, style = ConcatType.caption)
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    deleting?.let { info ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = ConcatColors.dialogSurface,
            confirmButton = {
                TextButton(onClick = {
                    model.models.delete(info)
                    deleting = null
                }) { Text("删除", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("保留") } },
            text = { Text("删除 ${info.localLabel}？可释放 ${sizeLabel(info.sizeBytes)}，之后可以重新下载。") },
        )
    }
    deletingExtra?.let { item ->
        AlertDialog(
            onDismissRequest = { deletingExtra = null },
            containerColor = ConcatColors.dialogSurface,
            confirmButton = {
                TextButton(onClick = {
                    model.deleteExtraModel(item) { msg -> screenView.announceForAccessibility(msg) }
                    deletingExtra = null
                }) { Text("删除", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingExtra = null }) { Text("保留") } },
            text = { Text("删除「${item.label}」模型？可释放 ${storageLabel(item.sizeBytes)}，下次使用会自动重新下载。") },
        )
    }
    models.error?.let { message ->
        AlertDialog(
            onDismissRequest = model.models::dismissError,
            containerColor = ConcatColors.dialogSurface,
            confirmButton = { TextButton(onClick = model.models::dismissError) { Text("确定") } },
            text = { Text(message) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageSection(model: SettingsViewModel) {
    val report by model.storage.collectAsStateWithLifecycle()
    val scanning by model.scanning.collectAsStateWithLifecycle()
    val view = LocalView.current
    var confirming by remember { mutableStateOf(false) }
    var confirmingCache by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (model.storage.value == null) model.scanStorage() }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg))
            .background(ConcatColors.dockSurface)
            .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.lg))
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (report == null) {
            Text(if (scanning) "正在计算占用…" else "还没有计算。", color = ConcatColors.fgMuted, style = ConcatType.caption)
        }
        report?.let { r ->
            Text("工程文件夹：${storageLabel(r.folderBytes)}", color = ConcatColors.fg, style = ConcatType.bodySmall)
            Text("素材库：${r.mediaCount} 个文件 · ${storageLabel(r.mediaBytes)}", color = ConcatColors.fg, style = ConcatType.bodySmall)
            Text("预览与处理缓存：${r.cacheCount} 个文件 · ${storageLabel(r.cacheBytes)}", color = ConcatColors.fg, style = ConcatType.bodySmall)
            Text(
                if (r.complete) "没有被任何工程使用：${r.unusedCount} 个 · ${storageLabel(r.unusedBytes)}"
                else "有工程读不出来，为了安全暂时不能清理。",
                color = if (r.complete) ConcatColors.fgMuted else ConcatColors.warn,
                style = ConcatType.caption,
            )
            for (p in r.projects) {
                Text(
                    "${p.name} · 工程 ${storageLabel(p.folderBytes)} · 引用素材 ${p.mediaCount} 个 · ${storageLabel(p.mediaBytes)}",
                    color = ConcatColors.fgMuted,
                    style = ConcatType.caption,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GhostButton(
                    if (scanning) "正在计算…" else "重新计算",
                    onClick = { model.scanStorage() },
                    enabled = !scanning,
                )
                GhostButton(
                    "清理预览与处理缓存",
                    onClick = { confirmingCache = true },
                    enabled = !scanning && r.cacheCount > 0,
                )
            }
            DangerButton(
                "永久清理闲置文件",
                onClick = { confirming = true },
                enabled = !scanning && r.complete && r.unusedCount > 0,
            )
        }
        result?.let {
            Text(
                it,
                color = ConcatColors.fgMuted,
                style = ConcatType.caption,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    if (confirming && report != null) {
        val r = report!!
        AlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("永久清理闲置文件", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("永久删除 ${r.unusedCount} 个没有被任何工程使用的文件？可释放 ${storageLabel(r.unusedBytes)}，删除后不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    model.cleanUnused(r.unusedPaths) { message ->
                        result = message
                        view.announceForAccessibility(message)
                    }
                }) { Text("永久删除", color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("保留") } },
        )
    }
    if (confirmingCache && report != null) {
        val r = report!!
        AlertDialog(
            onDismissRequest = { confirmingCache = false },
            containerColor = ConcatColors.dialogSurface,
            title = { Text("清理预览与处理缓存", style = ConcatType.title, color = ConcatColors.fgHot) },
            text = { Text("清理 ${r.cacheCount} 个缓存文件（约 ${storageLabel(r.cacheBytes)}）？不会影响原素材和已保存的工程。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingCache = false
                    model.cleanCache(r.cachePaths) { message ->
                        result = message
                        view.announceForAccessibility(message)
                    }
                }) { Text("清理", color = ConcatColors.accent) }
            },
            dismissButton = { TextButton(onClick = { confirmingCache = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun BehaviorSection() {
    val context = LocalContext.current
    val highRam = remember(context) { app.concat.editor.models.SherpaModels.isHighRamDevice(context) }
    var continueAfterMove by remember { mutableStateOf(EditorPrefs.continuePlayAfterMove(context)) }
    var announce by remember { mutableStateOf(EditorPrefs.announce(context)) }
    var toast by remember { mutableStateOf(EditorPrefs.toastHints(context)) }
    var autoProxy by remember { mutableStateOf(EditorPrefs.autoProxyPreview(context)) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg))
            .background(ConcatColors.dockSurface)
            .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.lg))
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SettingSwitch(
            "移动素材后继续播放",
            "关掉后，拖动或移动片段后停在当前位置。",
            continueAfterMove,
        ) {
            continueAfterMove = !continueAfterMove
            EditorPrefs.setContinuePlayAfterMove(context, continueAfterMove)
        }
        SettingSwitch(
            "操作播报（屏幕朗读）",
            "撤销、还原、播放、暂停、导入等由读屏软件朗读，屏幕上不出现浮窗。",
            announce,
        ) {
            announce = !announce
            EditorPrefs.setAnnounce(context, announce)
        }
        SettingSwitch(
            "屏幕浮窗提示",
            "操作结果在屏幕底部显示小浮窗；关掉后只有读屏播报。",
            toast,
        ) {
            toast = !toast
            EditorPrefs.setToastHints(context, toast)
        }
        if (highRam) {
            SettingSwitch(
                "自动代理预览",
                "",
                autoProxy,
            ) {
                autoProxy = !autoProxy
                EditorPrefs.setAutoProxyPreview(context, autoProxy)
            }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, hint: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) {
                contentDescription = if (hint.isNotBlank()) "$title。$hint" else title
                stateDescription = if (checked) "已开启" else "已关闭"
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = ConcatColors.fg, style = ConcatType.body.copy(fontWeight = FontWeight.Medium))
            if (hint.isNotBlank()) {
                Text(hint, color = ConcatColors.fgMuted, style = ConcatType.caption)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ConcatColors.onAccent,
                checkedTrackColor = ConcatColors.accent,
                uncheckedThumbColor = ConcatColors.fgMuted,
                uncheckedTrackColor = ConcatColors.controlFill,
                uncheckedBorderColor = ConcatColors.lineStrong,
            ),
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun Heading(text: String) =
    Text(
        text,
        color = ConcatColors.fgMuted,
        style = ConcatType.sectionTitle,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp).semantics { heading() },
    )

@Composable
private fun About(label: String, value: String) {
    Row {
        Text(label, color = ConcatColors.fgMuted, style = ConcatType.bodySmall, modifier = Modifier.width(88.dp))
        Text(value, color = ConcatColors.fg, style = ConcatType.bodySmall)
    }
}

@Composable
private fun ModelRow(
    info: ModelInfo,
    download: ModelDownload?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg))
            .background(ConcatColors.dockSurface)
            .border(1.dp, ConcatColors.line, RoundedCornerShape(Radii.lg))
            .padding(Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Column(Modifier.weight(1f)) {
                Text(info.localLabel, color = ConcatColors.fgHot, style = ConcatType.body.copy(fontWeight = FontWeight.Medium))
                ModelFacts(info)
            }
            when {
                download != null -> {
                    Text(
                        if (download.unpacking) "解压中" else "${(download.fraction * 100).toInt()}%",
                        color = ConcatColors.accent,
                        style = ConcatType.timecode,
                    )
                    if (!download.unpacking) {
                        GhostButton("取消", onClick = onCancel, height = 36.dp)
                    }
                }
                info.downloaded && info.sizeBytes > 0 -> DangerButton("删除", onClick = onDelete, height = 36.dp)
                info.downloaded -> Text("已就绪", color = ConcatColors.fgMuted, style = ConcatType.caption)
                else -> GhostButton("下载", onClick = onDownload, height = 36.dp)
            }
        }
        if (download != null) {
            Spacer(Modifier.height(8.dp))
            if (download.unpacking) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).clearAndSetSemantics {},
                    color = ConcatColors.accent,
                    trackColor = ConcatColors.controlFill,
                )
            } else {
                LinearProgressIndicator(
                    progress = { download.fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).clearAndSetSemantics {},
                    color = ConcatColors.accent,
                    trackColor = ConcatColors.controlFill,
                )
            }
        }
    }
}

/**
 * Hands this run's log - the newest file in the engine's log folder - to
 * the share sheet, for a bug report. False when there is none.
 */
private fun shareLatestLog(context: Context): Boolean {
    val folder = File(context.filesDir, "app.concat.editor/logs")
    val newest = folder.listFiles { file -> file.isFile && file.name.endsWith(".log") }
        ?.maxByOrNull { it.lastModified() }
        ?: return false
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", newest)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Concat 日志 ${newest.name}")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser reads the file too, for its preview; the grant reaches
    // it through the clip.
    send.clipData = ClipData.newRawUri(newest.name, uri)
    context.startActivity(Intent.createChooser(send, "分享日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return true
}
