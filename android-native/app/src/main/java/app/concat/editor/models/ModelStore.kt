// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.models

import android.content.Context
import android.util.Log
import app.concat.editor.api.ConcatApi
import app.concat.editor.api.ModelInfo
import app.concat.editor.api.ModelsInfo
import app.concat.editor.api.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** How far one model's download is. */
data class ModelDownload(
    val received: Long,
    val total: Long,
    val unpacking: Boolean,
    val cancellable: Boolean = false,
) {
    val fraction: Float get() = if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else 0f
}

data class ModelsState(
    val info: ModelsInfo = ModelsInfo.EMPTY,
    val loaded: Boolean = false,
    /** Running downloads, by model id. */
    val downloads: Map<String, ModelDownload> = emptyMap(),
    val error: String? = null,
)

/**
 * The speech models as every screen sees them: `models.list`, and the
 * downloads running, from `models.progress` / `models.done` /
 * `models.failed`. Lives in the application, so a download started on the
 * captions sheet carries on when it closes and shows in Settings.
 */
class ModelStore(private val context: Context, private val api: ConcatApi, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(ModelsState())
    val state: StateFlow<ModelsState> = _state
    private val localJobs = ConcurrentHashMap<String, Job>()

    init {
        scope.launch { api.rawEvents.collect(::handle) }
    }

    private fun handle(event: JSONObject) {
        val id = event.optString("id")
        when (event.optString("event")) {
            "models.progress" -> _state.update {
                it.copy(downloads = it.downloads + (id to ModelDownload(event.optLong("received"), event.optLong("total"), event.optBoolean("unpacking"))))
            }
            "models.done" -> {
                _state.update { it.copy(downloads = it.downloads - id) }
                refresh()
            }
            "models.failed" -> _state.update { it.copy(downloads = it.downloads - id, error = event.errorMessage()) }
        }
    }

    fun refresh() {
        scope.launch {
            try {
                val info = api.models()
                _state.update { it.copy(info = withSherpa(info), loaded = true) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "models.list failed", error)
                _state.update { it.copy(loaded = true, error = error.message) }
            }
        }
    }

    /** The phone's own recognisers, and nothing else: the engine's whisper list is retired. */
    private fun withSherpa(info: ModelsInfo): ModelsInfo =
        info.copy(transcribers = SherpaModels.entries(context))

    /** "transcriber" for a captions model, "speech" for a reading one. */
    fun kindOf(model: ModelInfo): String = if (_state.value.info.transcribers.any { it.id == model.id }) "transcriber" else "speech"

    fun download(model: ModelInfo) {
        if (model.id in _state.value.downloads) return
        val local = SherpaModels.find(model.id)
        _state.update { it.copy(downloads = it.downloads + (model.id to ModelDownload(0, model.sizeBytes, false, cancellable = local != null))) }
        if (local != null) {
            downloadLocal(local, model)
            return
        }
        scope.launch {
            try {
                api.modelsDownload(kindOf(model), model.id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(downloads = it.downloads - model.id, error = error.message) }
            }
        }
    }

    private fun downloadLocal(local: SherpaModel, model: ModelInfo) {
        val job = scope.launch(Dispatchers.IO) {
            try {
                SherpaModels.install(context, local) { received, total, unpacking ->
                    _state.update {
                        it.copy(downloads = it.downloads + (model.id to ModelDownload(received, total, unpacking, cancellable = true)))
                    }
                }
                _state.update { it.copy(downloads = it.downloads - model.id) }
                refresh()
            } catch (error: CancellationException) {
                _state.update { it.copy(downloads = it.downloads - model.id) }
                throw error
            } catch (_: InterruptedException) {
                _state.update { it.copy(downloads = it.downloads - model.id) }
            } catch (error: Exception) {
                Log.w(TAG, "could not install ${model.id}", error)
                _state.update { it.copy(downloads = it.downloads - model.id, error = error.message ?: "模型下载失败。") }
            } finally {
                localJobs.remove(model.id)
            }
        }
        localJobs[model.id] = job
    }

    /** Cancels an active local Sherpa model download and clears its progress entry. */
    fun cancelDownload(modelId: String) {
        val job = localJobs.remove(modelId)
        job?.cancel()
        if (job != null) {
            _state.update { it.copy(downloads = it.downloads - modelId) }
        }
    }

    fun delete(model: ModelInfo) {
        val local = SherpaModels.find(model.id)
        if (local != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    SherpaModels.remove(context, local)
                } catch (error: Exception) {
                    _state.update { it.copy(error = error.message) }
                }
                refresh()
            }
            return
        }
        scope.launch {
            try {
                api.modelsDelete(kindOf(model), model.id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(error = error.message) }
            }
            refresh()
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private companion object {
        const val TAG = "concat-models"
    }
}

/** "142 MB". */
fun sizeLabel(bytes: Long): String = when {
    bytes <= 0 -> "内置"
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    else -> "${(bytes / 1_000_000).coerceAtLeast(1)} MB"
}
