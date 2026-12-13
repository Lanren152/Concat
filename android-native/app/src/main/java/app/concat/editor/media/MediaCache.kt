// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.media

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.concat.editor.ConcatNative
import app.concat.editor.api.ConcatApi
import app.concat.editor.api.Peaks
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** One strip as asked for: the file, the stretch of it, how many pictures and how tall. */
data class StripKey(val file: String, val from: Double, val to: Double, val count: Int, val height: Int) {
    /** The same strip at any count: what stands in while the right count loads. */
    val range get() = RangeKey(file, from, to, height)
}

data class RangeKey(val file: String, val from: Double, val to: Double, val height: Int)

/** A strip with the count it was made at: a stand-in holds another count than asked. */
class Strip(val image: ImageBitmap, val count: Int)

/**
 * The timeline's pictures and sound outlines (`media.filmstrip`,
 * `media.peaks`), fetched once and kept in memory, least recently used
 * first out. Reads come from drawing code on the main thread and never
 * block: a miss starts the request and returns what it has, and
 * [version] changes when something lands so whatever drew it draws again.
 */
class MediaCache(
    private val api: ConcatApi,
    private val scope: CoroutineScope,
    /** Where strips are kept between runs, so an evicted one comes back without the engine. */
    private val disk: File? = null,
) {
    /** Read by whatever draws from the cache, so a load redraws it. */
    var version by mutableIntStateOf(0)
        private set

    private val strips = object : LruCache<StripKey, Strip>(STRIP_BYTES) {
        override fun sizeOf(key: StripKey, value: Strip) = value.image.width * value.image.height * 4
    }
    private val nearest = object : LruCache<RangeKey, Strip>(STRIP_BYTES / 4) {
        override fun sizeOf(key: RangeKey, value: Strip) = value.image.width * value.image.height * 4
    }
    private val peaks = LruCache<String, Peaks>(48)
    private val pending = HashSet<Any>()
    /** When a failed ask may be tried again, and how many times it has failed. */
    private val retry = HashMap<Any, Pair<Long, Int>>()
    private val gate = Semaphore(2)

    init {
        if (disk != null) scope.launch(Dispatchers.IO) { prune(disk) }
    }

    /** The strip for [key], or the nearest one held for the same stretch, or null while it loads. */
    fun strip(key: StripKey): Strip? {
        strips.get(key)?.let { return it }
        val standIn = nearest.get(key.range)
        // Nothing stands in yet: ask for a coarse strip of the same stretch
        // first, so the clip shows pictures in a fraction of the time; the
        // draw that lands it asks for the fine count and replaces it.
        val ask = if (standIn == null && key.count > COARSE) key.copy(count = COARSE) else key
        if (ask !in pending && mayAsk(ask)) {
            pending += ask
            scope.launch(Dispatchers.Main) {
                var wait = 0L
                try {
                    val started = SystemClock.uptimeMillis()
                    val image = gate.withPermit { load(ask) }
                    val took = SystemClock.uptimeMillis() - started
                    if (took >= SLOW_ASK_MS) {
                        note("filmstrip ${ask.file} ${ask.from}..${ask.to} took ${took}ms")
                    }
                    if (image != null) {
                        retry.remove(ask)
                        val held = Strip(image, ask.count)
                        strips.put(ask, held)
                        nearest.put(ask.range, held)
                        version++
                    } else {
                        wait = failed(ask)
                    }
                } catch (error: Exception) {
                    // An engine without the method, a file that will not decode:
                    // the clip keeps its plain colour until a later try lands.
                    Log.w(TAG, "no filmstrip for ${ask.file}: ${error.message}")
                    note("filmstrip ${ask.file} failed: ${error.message}")
                    wait = failed(ask)
                } finally {
                    pending -= ask
                }
                if (wait > 0) {
                    // Nothing draws while paused; nudge the redraw that asks again.
                    delay(wait)
                    version++
                }
            }
        }
        return standIn
    }

    /** [file]'s sound outline, or null while it loads. */
    fun peaks(projectPath: String?, file: String): Peaks? {
        peaks.get(file)?.let { return it }
        val key = "peaks:$file"
        if (key !in pending && mayAsk(key)) {
            pending += key
            scope.launch(Dispatchers.Main) {
                var wait = 0L
                try {
                    val outline = gate.withPermit { api.mediaPeaks(projectPath, file, PER_SECOND) }
                    retry.remove(key)
                    peaks.put(file, outline)
                    version++
                } catch (error: Exception) {
                    Log.w(TAG, "no peaks for $file: ${error.message}")
                    wait = failed(key)
                } finally {
                    pending -= key
                }
                if (wait > 0) {
                    delay(wait)
                    version++
                }
            }
        }
        return null
    }

    /** Whether [key] may be asked for now: not while another ask is due anyway. */
    private fun mayAsk(key: Any): Boolean {
        val next = retry[key]?.first ?: return true
        return SystemClock.uptimeMillis() >= next
    }

    /** Records a miss: backs off 2s, 4s, 8s, 16s and then every 30s; answers the wait. */
    private fun failed(key: Any): Long {
        val count = (retry[key]?.second ?: 0) + 1
        val wait = minOf(2000L shl (count - 1).coerceAtMost(4), 30_000L)
        retry[key] = SystemClock.uptimeMillis() + wait to count
        return wait
    }

    /** A strip from disk if it is there, else from the engine, then kept on disk. */
    private suspend fun load(key: StripKey): ImageBitmap? {
        val file = diskFile(key)
        if (file != null && file.isFile) {
            val held = withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            }
            if (held != null) return held
        }
        val bytes = api.mediaFilmstrip(key.file, key.from, key.to, key.count, key.height)
        return withContext(Dispatchers.Default) {
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            if (image != null && file != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        file.parentFile?.mkdirs()
                        file.writeBytes(bytes)
                    }
                }
            }
            image
        }
    }

    private fun diskFile(key: StripKey): File? {
        val dir = disk ?: return null
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("${key.file}|${key.from}|${key.to}|${key.count}|${key.height}".toByteArray())
        return File(dir, digest.joinToString("") { "%02x".format(it) } + ".png")
    }

    /** Keeps the folder under its budget, oldest first: a cache, not a store. */
    private fun prune(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_BYTES) return
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_BYTES) break
            total -= file.length()
            file.delete()
        }
    }

    /** A line in the run's log, which Settings shares; nothing on screen. */
    private fun note(text: String) {
        runCatching { ConcatNative.note(text) }
    }

    companion object {
        private const val TAG = "concat-media"
        private const val STRIP_BYTES = 64 * 1024 * 1024
        private const val DISK_BYTES = 64L * 1024 * 1024
        private const val SLOW_ASK_MS = 1500L
        const val PER_SECOND = 20

        /** The strip counts asked for: a few sizes, so zooming reuses strips rather than asking anew at every step. */
        private val COUNTS = intArrayOf(1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 60)

        /** The first strip asked for when nothing stands in: few tiles decode fast. */
        private const val COARSE = 12

        fun bucket(wanted: Int): Int = COUNTS.firstOrNull { it >= wanted } ?: COUNTS.last()
    }
}
