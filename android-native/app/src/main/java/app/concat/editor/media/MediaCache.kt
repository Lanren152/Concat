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
import kotlin.math.ceil
import kotlin.math.floor

/**
 * One strip as asked for: the file, a fixed window of its own time, and how
 * tall. The window is aligned to [MediaCache.WINDOW_SECONDS], so trimming,
 * moving or zooming a clip never changes the key - the same strip serves
 * every clip that shows that stretch of the file.
 */
data class StripKey(val file: String, val from: Double, val to: Double, val height: Int)

/** A strip with the stretch of source it covers and the count it was made at. */
class Strip(val image: ImageBitmap, val count: Int, val from: Double, val to: Double)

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
    /**
     * The last strip that landed for each file and height. A window not
     * loaded yet draws this, its edge repeated, so a scroll or a zoom
     * never leaves a hole where pictures were. Bounded at 16MB (P1-6).
     */
    private val lastByFile = object : LruCache<String, Strip>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Strip) = value.image.width * value.image.height * 4
    }
    private val peaks = LruCache<String, Peaks>(48)
    private val pending = HashSet<Any>()
    /** When a failed ask may be tried again, and how many times it has failed. */
    private val retry = HashMap<Any, Pair<Long, Int>>()
    private val stripGate = Semaphore(2)
    private val peakGate = Semaphore(1)
    private var versionJob: kotlinx.coroutines.Job? = null

    /** Releases in-memory bitmap caches under system memory pressure (P1-6). */
    fun trimMemory() {
        strips.evictAll()
        lastByFile.evictAll()
    }

    private fun bumpVersion() {
        if (versionJob?.isActive == true) return
        versionJob = scope.launch(Dispatchers.Main) {
            delay(40)
            version++
        }
    }

    init {
        if (disk != null) scope.launch(Dispatchers.IO) { prune(disk) }
    }

    /**
     * The strip for [key], or the file's last strip standing in while it
     * loads. A window's key never changes with the clip, so a stretch of a
     * file is loaded once and serves every clip that shows it.
     */
    fun strip(key: StripKey): Strip? {
        strips.get(key)?.let { return it }
        val standIn = lastByFile.get(fileKey(key))
        if (key !in pending && mayAsk(key)) {
            requestStrip(key, prefetchNeighbours = true)
        }
        return standIn
    }

    private fun requestStrip(key: StripKey, prefetchNeighbours: Boolean) {
        if (key in pending || strips.get(key) != null || !mayAsk(key)) return
        pending += key
        scope.launch(Dispatchers.Main) {
            var wait = 0L
            try {
                val started = SystemClock.uptimeMillis()
                val image = stripGate.withPermit { load(key) }
                val took = SystemClock.uptimeMillis() - started
                if (took >= SLOW_ASK_MS) {
                    note("filmstrip ${key.file} ${key.from}..${key.to} took ${took}ms")
                }
                if (image != null) {
                    retry.remove(key)
                    val held = Strip(image, tilesFor(key.to - key.from), key.from, key.to)
                    strips.put(key, held)
                    lastByFile.put(fileKey(key), held)
                    bumpVersion()
                    if (prefetchNeighbours && key.to > key.from && pending.size <= 2) {
                        val nextKey = StripKey(key.file, key.to, key.to + WINDOW_SECONDS, key.height)
                        if (strips.get(nextKey) == null) requestStrip(nextKey, prefetchNeighbours = false)
                        if (key.from >= WINDOW_SECONDS) {
                            val prevFrom = key.from - WINDOW_SECONDS
                            val prevKey = StripKey(key.file, prevFrom, key.from, key.height)
                            if (strips.get(prevKey) == null) requestStrip(prevKey, prefetchNeighbours = false)
                        }
                    }
                } else {
                    wait = failed(key)
                }
            } catch (error: Exception) {
                Log.w(TAG, "no filmstrip for ${key.file}: ${error.message}")
                note("filmstrip ${key.file} failed: ${error.message}")
                wait = failed(key)
            } finally {
                pending -= key
            }
            if (wait > 0) {
                delay(wait)
                bumpVersion()
            }
        }
    }

    /**
     * The strip for [key] only if it is already in hand: no ask, no load.
     * A drag draws these, so the lane keeps its pictures while the finger
     * moves without starting a decode behind it.
     */
    fun peek(key: StripKey): Strip? = strips.get(key) ?: lastByFile.get(fileKey(key))

    /** [file]'s sound outline, or null while it loads. */
    fun peaks(projectPath: String?, file: String): Peaks? {
        peaks.get(file)?.let { return it }
        val key = "peaks:$file"
        if (key !in pending && mayAsk(key)) {
            pending += key
            scope.launch(Dispatchers.Main) {
                var wait = 0L
                try {
                    val outline = peakGate.withPermit { api.mediaPeaks(projectPath, file, PER_SECOND) }
                    retry.remove(key)
                    peaks.put(file, outline)
                    bumpVersion()
                } catch (error: Exception) {
                    Log.w(TAG, "no peaks for $file: ${error.message}")
                    wait = failed(key)
                } finally {
                    pending -= key
                }
                if (wait > 0) {
                    delay(wait)
                    bumpVersion()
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
        val bytes = api.mediaFilmstrip(key.file, key.from, key.to, tilesFor(key.to - key.from), key.height)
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
            .digest("${key.file}|${key.from}|${key.to}|${key.height}|v2".toByteArray())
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

        /** The source seconds one strip covers; clips reuse these windows. */
        const val WINDOW_SECONDS = 6.0

        /** Pictures per second of source in a window. */
        private const val TILES_PER_SECOND = 2.0

        /** The start of the window that holds [seconds]. */
        fun windowStart(seconds: Double): Double = floor(seconds / WINDOW_SECONDS) * WINDOW_SECONDS

        /** A lane's height, bucketed so a pixel of layout does not refetch. */
        fun heightBucket(height: Int): Int = ((height.coerceIn(16, 240) + 15) / 16) * 16

        /** How many pictures a window of [span] seconds holds. */
        private fun tilesFor(span: Double): Int =
            if (span <= 0.0) 1 else ceil(span * TILES_PER_SECOND).toInt().coerceIn(1, 60)

        private fun fileKey(key: StripKey) = "${key.file}|${key.height}"
    }
}
