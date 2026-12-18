// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import app.concat.editor.ui.icons.ConcatIcons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.concat.editor.api.AppliedEffect
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.PackageInfo
import app.concat.editor.api.ParamInfo
import app.concat.editor.concat
import app.concat.editor.ui.components.ApplyScope
import app.concat.editor.ui.components.ConcatBottomSheet
import app.concat.editor.ui.components.ScopePicker
import app.concat.editor.ui.components.SegmentedControl
import app.concat.editor.ui.components.ValueSlider
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import androidx.compose.foundation.layout.imePadding
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class CatalogueUi(val packages: List<PackageInfo> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/** Every package the build knows (`catalogue.list`), read once per editor. */
class CatalogueViewModel(application: Application) : AndroidViewModel(application) {
    private val api = application.concat.api
    private val _ui = MutableStateFlow(CatalogueUi())
    val ui: StateFlow<CatalogueUi> = _ui

    fun load() {
        if (_ui.value.loaded && _ui.value.error == null) return
        viewModelScope.launch {
            try {
                val packages = api.catalogue()
                _ui.update { CatalogueUi(packages, loaded = true) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _ui.update { it.copy(loaded = true, error = error.message ?: "目录加载失败。") }
            }
        }
    }

    fun find(id: String): PackageInfo? = _ui.value.packages.firstOrNull { it.id == id }
}

/** Built-in packages that already have dedicated panels, hidden from generic browse shelves to prevent duplicate stacking. */
internal val DEDICATED_PANEL_PACKAGE_IDS = setOf(
    "concat.adjust",
    "concat.beauty",
    "concat.chroma-key",
    "concat.remove-black",
)

/** Which packages a sheet shows, and what it is called. */
enum class Shelf(val title: String) { Effects("特效"), Filters("滤镜"), Transitions("转场") }

/** The package kinds a shelf offers for [clip]. */
fun Shelf.kinds(clip: Clip?): List<String> = when (this) {
    Shelf.Effects -> when (clip?.kind) {
        ClipKind.Audio -> listOf("audio")
        ClipKind.Video -> listOf("effect", "audio")
        else -> listOf("effect")
    }
    Shelf.Filters -> listOf("filter")
    Shelf.Transitions -> listOf("transition")
}

/**
 * A shelf of the catalogue: Browse, a searchable grid grouped by
 * category, where a tap applies the package to the selected clip; and
 * Adjust, the selected clip's chain links of this shelf's kinds, each
 * with sliders from its parameters that change the picture as they move.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogueSheet(
    shelf: Shelf,
    catalogue: CatalogueViewModel,
    editor: EditorViewModel,
    adjustFirst: Boolean,
    onDismiss: () -> Unit,
    scope: ApplyScope = ApplyScope.Clip,
) {
    val state by catalogue.ui.collectAsStateWithLifecycle()
    val editorUi by editor.ui.collectAsStateWithLifecycle()
    val clip = editorUi.view?.clip(editorUi.selected)
    val kinds = shelf.kinds(clip)
    var tab by remember { mutableStateOf(if (adjustFirst) 1 else 0) }
    var activeScope by remember(scope) { mutableStateOf(scope) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { catalogue.load() }

    val filterIds = remember(state.packages) {
        state.packages.filter { it.kind == "filter" && it.id !in DEDICATED_PANEL_PACKAGE_IDS }.map { it.id }.toSet()
    }
    val offered = state.packages.filter { it.kind in kinds && it.id !in DEDICATED_PANEL_PACKAGE_IDS }
    val shown = offered.filter { pkg ->
        (category == null || pkg.category == category) &&
            (query.isBlank() || listOf(pkg.name, pkg.category, pkg.description, zhPackageName(pkg.id, pkg.name), zhCategory(pkg.category))
                .any { it.contains(query.trim(), ignoreCase = true) })
    }
    val categories = offered.map { it.category }.distinct().sorted()

    ConcatBottomSheet(
        title = shelf.title,
        scope = if (shelf == Shelf.Transitions) "作用于：当前转场切点" else "作用于：${activeScope.spoken}",
        scroll = false,
        onDismiss = onDismiss,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val tabs = if (clip != null) listOf(0, 1) else listOf(0)
            if (tab !in tabs) tab = 0
            SegmentedControl(
                options = tabs,
                selected = tab,
                label = { if (it == 0) "浏览" else "调整" },
                onSelect = { tab = it },
            )
            if (tab == 0 && shelf != Shelf.Transitions && clip != null) {
                ScopePicker(activeScope) { activeScope = it }
            }
            if (tab == 0) {
                val keyboard = LocalSoftwareKeyboardController.current
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(ConcatIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    trailingIcon = if (query.isNotEmpty()) ({
                        app.concat.editor.ui.components.IconAction(
                            ConcatIcons.Close,
                            "清空搜索",
                            { query = "" },
                            size = 18.dp,
                            box = 44.dp,
                        )
                    }) else null,
                    placeholder = { Text("搜索${shelf.title}") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                )
                ChoiceChips(listOf<String?>(null) + categories, category, { it?.let(::zhCategory) ?: "全部" }) { category = it }
                when {
                    !state.loaded -> SectionLabel("加载中…")
                    state.error != null -> SectionLabel(state.error ?: "")
                    shown.isEmpty() -> SectionLabel("没有匹配。")
                }
                if (shelf != Shelf.Transitions && clip == null) SectionLabel("先选中一个片段再应用。")
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(92.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for ((group, packages) in shown.groupBy { it.category }.toSortedMap()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "header-$group") {
                            Text(zhCategory(group), style = ConcatType.sectionTitle, color = ConcatColors.fgMuted, modifier = Modifier.padding(top = 6.dp))
                        }
                        items(packages, key = { it.id }) { pkg ->
                            PackageTile(pkg, enabled = clip != null || shelf == Shelf.Transitions) {
                                editor.applyPackage(
                                    pkg.kind,
                                    pkg.id,
                                    zhPackageName(pkg.id, pkg.name),
                                    activeScope,
                                    replaceFilterIds = if (pkg.kind == "filter") filterIds else emptySet(),
                                )
                            }
                        }
                    }
                }
            } else {
                AdjustChain(clip, kinds, catalogue, editor, fill = true)
            }
        }
    }
}

/** F-W1: In-memory cache for the 132 pre-rendered effect/filter/transition cards in assets/cards/. */
private object PackageCardCache {
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = ((value.width * value.height * 4) / 1024).coerceAtLeast(1)
    }
    @Volatile private var available: Set<String>? = null

    fun hasAsset(context: Context, id: String): Boolean {
        val set = available ?: synchronized(this) {
            available ?: (runCatching { context.assets.list("cards")?.toSet() }.getOrNull() ?: emptySet())
                .also { available = it }
        }
        return "$id.jpg" in set
    }

    fun peek(id: String): ImageBitmap? = cache.get(id)

    fun clear() = cache.evictAll()

    fun load(context: Context, id: String): ImageBitmap? {
        cache.get(id)?.let { return it }
        if (!hasAsset(context, id)) return null
        val decoded = runCatching {
            context.assets.open("cards/$id.jpg").use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull() ?: return null
        cache.put(id, decoded)
        return decoded
    }
}

internal fun clearPackageCardCache() = PackageCardCache.clear()

@Composable
internal fun rememberPackageCard(packageId: String?): ImageBitmap? {
    if (packageId.isNullOrBlank()) return null
    val context = LocalContext.current.applicationContext
    val cached = remember(packageId) { PackageCardCache.peek(packageId) }
    val state = produceState(initialValue = cached, key1 = packageId) {
        if (value == null) {
            // P1-7: Always run assets.list and bitmap decode on Dispatchers.IO.
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                PackageCardCache.load(context, packageId)
            }
        }
    }
    return state.value
}

@Composable
private fun PackageTile(pkg: PackageInfo, enabled: Boolean, onClick: () -> Unit) {
    val name = zhPackageName(pkg.id, pkg.name)
    val hue = (pkg.id.hashCode() and 0xff) * 360f / 256f
    val card = rememberPackageCard(pkg.id)
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = name }.padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                .background(Color.hsv(hue, 0.45f, if (enabled) 0.55f else 0.3f)),
            contentAlignment = Alignment.Center,
        ) {
            if (card != null) {
                Image(
                    bitmap = card,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).alpha(if (enabled) 1f else 0.45f),
                )
            } else {
                Text(name.take(2), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics {})
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(name, style = ConcatType.caption, color = ConcatColors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** The selected clip's links of [kinds], newest first, each with its knobs. */
@Composable
internal fun ColumnScope.AdjustChain(
    clip: Clip?,
    kinds: List<String>,
    catalogue: CatalogueViewModel,
    editor: EditorViewModel,
    fill: Boolean = false,
) {
    if (clip == null) {
        SectionLabel("先选中一个片段再调整。")
        return
    }
    // (field, index in that chain, link): indices are the chain's own, as updateClip replaces it whole.
    val links = buildList {
        if ("audio" in kinds) clip.filters.forEachIndexed { i, link -> add(Triple("filters", i, link)) }
        clip.videoEffects.forEachIndexed { i, link ->
            val kind = catalogue.find(link.id)?.kind
            val fits = when {
                clip.kind == ClipKind.Transition -> "transition" in kinds
                kind == null -> "effect" in kinds
                else -> kind in kinds
            }
            if (fits) add(Triple("videoEffects", i, link))
        }
    }.reversed()
    if (links.isEmpty()) {
        SectionLabel("还没有应用任何效果，在“浏览”里选一个。")
        return
    }
    val sizing = if (fill) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().heightIn(max = 480.dp)
    LazyColumn(sizing, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(links, key = { "${clip.id}/${it.first}/${it.second}/${it.third.id}" }) { (field, index, link) ->
            LinkCard(clip, field, index, link, catalogue.find(link.id), editor, removable = clip.kind != ClipKind.Transition)
        }
    }
}

@Composable
private fun LinkCard(clip: Clip, field: String, index: Int, link: AppliedEffect, pkg: PackageInfo?, editor: EditorViewModel, removable: Boolean) {
    val rawKey = link.raw.toString()
    val values = remember(clip.id, field, index, link.id, rawKey) {
        mutableStateMapOf<String, Double>().apply { putAll(link.params) }
    }
    var enabled by remember(clip.id, field, index, link.id, rawKey) { mutableStateOf(link.enabled) }
    fun send() {
        val params = JSONObject()
        values.forEach { (key, value) -> params.put(key, value) }
        if (clip.kind == ClipKind.Transition) {
            // A transition's package is the clip itself; its knobs go to the clip, not a chain.
            editor.setTransitionParams(clip.id, params)
            return
        }
        val out = JSONObject(link.raw.toString())
        out.put("params", params).put("enabled", enabled)
        editor.setLink(clip.id, field, index, out)
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ConcatColors.controlWell).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val name = zhPackageName(link.id, pkg?.name ?: link.id)
            if (clip.kind != ClipKind.Transition) {
                Row(
                    Modifier
                        .weight(1f)
                        .toggleable(value = enabled, role = Role.Switch) {
                            enabled = it
                            send()
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = name
                            stateDescription = if (enabled) "已开启" else "已关闭"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        name,
                        style = ConcatType.body.copy(fontWeight = FontWeight.SemiBold),
                        color = ConcatColors.fgHot,
                        modifier = Modifier.weight(1f).clearAndSetSemantics {},
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = null,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            } else {
                Text(name, style = ConcatType.body.copy(fontWeight = FontWeight.SemiBold), color = ConcatColors.fgHot, modifier = Modifier.weight(1f))
            }
            if (removable) {
                TextButton(
                    onClick = { editor.removeLink(clip.id, field, index) },
                    modifier = Modifier.semantics { contentDescription = "移除$name" },
                ) { Text("移除", color = ConcatColors.danger, modifier = Modifier.clearAndSetSemantics {}) }
            }
        }
        val params = pkg?.params?.filter { it.sliderable }.orEmpty()
        if (params.isEmpty()) SectionLabel(pkg?.description?.ifBlank { null } ?: "没有可调整的。")
        for (param in params) {
            ParamControl(
                param = param,
                value = values[param.key] ?: param.default,
                onChange = { values[param.key] = it },
                onDone = ::send,
            )
        }
    }
}

/** One knob: a slider for a number (commits on release, P-02), a switch for a flag, chips for a choice. */
@Composable
private fun ParamControl(
    param: ParamInfo,
    value: Double,
    onChange: (Double) -> Unit,
    onDone: () -> Unit,
) {
    val label = zhLabel(param.label)
    when (param.type) {
        "bool" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = ConcatType.bodySmall, color = ConcatColors.fg, modifier = Modifier.weight(1f))
            Switch(
                checked = value != 0.0,
                onCheckedChange = {
                    onChange(if (it) 1.0 else 0.0)
                    onDone()
                },
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
        "enum" -> Column {
            SectionLabel(label)
            val options = param.values.indices.toList()
            val current = param.values.indexOfFirst { it == value }.coerceAtLeast(0)
            ChoiceChips(options, current, { param.labels.getOrNull(it)?.let(::zhOption) ?: param.values[it].toString() }) {
                onChange(param.values[it])
                onDone()
            }
        }
        else -> Column {
            val low = param.min.toFloat()
            val high = param.max.toFloat().coerceAtLeast(low + 1e-3f)
            val step = if (param.type == "int") param.step.coerceAtLeast(1.0) else param.step
            val steps = if (step > 0) (((high - low) / step).roundToInt() - 1).coerceIn(0, 200) else 0
            ValueSlider(
                label,
                value.toFloat().coerceIn(low, high),
                low..high,
                { raw -> (if (param.type == "int" || step >= 1) "%.0f".format(raw) else "%.2f".format(raw)) + param.unit },
                onChange = { raw ->
                    var next = raw.toDouble()
                    if (step > 0) next = param.min + ((next - param.min) / step).roundToInt() * step
                    onChange(next.coerceIn(param.min, param.max))
                },
                onDone = onDone,
                steps = steps,
            )
        }
    }
}
