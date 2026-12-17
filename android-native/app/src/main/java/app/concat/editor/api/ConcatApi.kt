// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.api

import android.util.Log
import app.concat.editor.engine.EngineBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A file's sound outline: `media.peaks`. */
class Peaks(val min: FloatArray, val max: FloatArray, val perSecond: Float)

/** One detected musical beat from `media.beats` (Beat This! small0). */
data class BeatPoint(val time: Double, val confidence: Float, val downbeat: Boolean)

/** `media.beats` result: beat times, optional BPM tempo, and analysed duration. */
data class BeatsInfo(val beats: List<BeatPoint>, val tempo: Double?, val seconds: Double)

/** A refusal from the API: its `code` ("refused", "notOpen", ...) and a Chinese sentence to show. */
class ApiException(val code: String, override val message: String) : Exception(message)

/** One placeholder media slot inside a saved template (`template.list`). */
data class TemplateSlot(
    val mediaId: String,
    val name: String,
    val kind: String,
    val seconds: Double,
)

/** One saved project template bundle (`template.list` / `template.save`). */
data class TemplateInfo(
    val path: String,
    val name: String,
    val width: Int,
    val height: Int,
    val rateNum: Long,
    val rateDen: Long,
    val slots: List<TemplateSlot>,
    val hasPoster: Boolean,
) {
    companion object {
        fun from(json: JSONObject): TemplateInfo {
            val slotsArray = json.optJSONArray("slots")
            val slots = if (slotsArray == null) {
                emptyList()
            } else {
                (0 until slotsArray.length()).mapNotNull { i ->
                    val s = slotsArray.optJSONObject(i) ?: return@mapNotNull null
                    TemplateSlot(
                        mediaId = s.optString("mediaId"),
                        name = s.optString("name"),
                        kind = s.optString("kind"),
                        seconds = s.optDouble("seconds", 0.0),
                    )
                }
            }
            return TemplateInfo(
                path = json.optString("path"),
                name = json.optString("name"),
                width = json.optInt("width", 1080),
                height = json.optInt("height", 1920),
                rateNum = json.optLong("rateNum", 30),
                rateDen = json.optLong("rateDen", 1),
                slots = slots,
                hasPoster = json.optBoolean("hasPoster", false),
            )
        }
    }
}

/**
 * The API's requests as Kotlin calls, each one JSON object through
 * [EngineBridge.call] on the IO dispatcher. The request shapes are
 * concat-api's `Request` (tagged by `method`, camelCase fields), and an
 * edit is concat-api's wire `Command` (tagged by `op`, times in seconds),
 * as [Commands] builds them.
 */
class ConcatApi(val engine: EngineBridge) {
    val events: Flow<ApiEvent> = engine.events.mapNotNull { ApiEvent.parse(it) }

    /** Every event as its JSON object: captions, models and speech read these. */
    val rawEvents: Flow<JSONObject> = engine.events.mapNotNull {
        try {
            JSONObject(it)
        } catch (_: Exception) {
            null
        }
    }

    /** Sends one request; its `result`, or the error thrown (translated to Chinese via ErrorMessages). */
    suspend fun request(request: JSONObject): Any = withContext(Dispatchers.IO) {
        val text = request.toString()
        val reply = JSONObject(engine.call(text))
        reply.optJSONObject("error")?.let { error ->
            Log.w(TAG, "${request.optString("method")} refused: $error")
            val code = error.optString("code", "failed")
            val raw = error.optString("message", "")
            throw ApiException(code, ErrorMessages.zh(raw, code))
        }
        reply.opt("result") ?: JSONObject()
    }

    private suspend fun view(request: JSONObject) = ProjectView.from(request(request) as JSONObject)

    suspend fun listProjects(): List<ProjectInfo> =
        (request(method("project.list")) as? JSONArray)?.objects()?.map(ProjectInfo::from) ?: emptyList()

    /** Saved template bundles (`template.list`). */
    suspend fun listTemplates(): List<TemplateInfo> =
        (request(method("template.list")) as? JSONArray)?.objects()?.map(TemplateInfo::from) ?: emptyList()

    /** Packs an open project into a reusable template bundle (`template.save`). */
    suspend fun saveTemplate(path: String, name: String): TemplateInfo =
        TemplateInfo.from(
            request(method("template.save").put("path", path).put("name", name.trim())) as JSONObject,
        )

    /** Instantiates a template into a new project folder under [location] and returns its path. */
    suspend fun instantiateTemplate(
        templatePath: String,
        location: String,
        name: String,
        fills: List<Pair<String, String>> = emptyList(),
    ): String {
        val trimmed = name.trim()
        val fillArray = JSONArray().apply {
            fills.forEach { (mediaId, file) -> put(JSONObject().put("mediaId", mediaId).put("file", file)) }
        }
        request(
            method("template.instantiate")
                .put("template", templatePath)
                .put("location", location)
                .put("name", trimmed)
                .put("fills", fillArray),
        )
        return findCreatedProject(location, trimmed)
            ?: throw ApiException("failed", "模板创建的新工程未出现在列表里。")
    }

    /** Makes a project folder named after [name] under [location], opens it and says where it is. */
    suspend fun createProject(location: String, name: String, width: Int, height: Int, fps: Int): String {
        val trimmed = name.trim()
        request(
            method("project.create")
                .put("location", location)
                .put("name", trimmed)
                .put("video", JSONObject().put("width", width).put("height", height).put("rateNum", fps).put("rateDen", 1)),
        )
        return findCreatedProject(location, trimmed)
            ?: throw ApiException("failed", "新建工程未出现在项目列表中，请刷新重试。")
    }

    /** P1-5: Prefer matching the created project by location + name before falling back to recents head. */
    private suspend fun findCreatedProject(location: String, name: String): String? {
        val projects = listProjects()
        val locCanonical = runCatching { File(location).canonicalPath }.getOrDefault(location)
        val matched = projects.firstOrNull { info ->
            val parent = runCatching { File(info.path).parentFile?.canonicalPath }.getOrNull()
            info.name == name && (parent == null || parent == locCanonical)
        } ?: projects.firstOrNull { it.name == name }
        return matched?.path ?: projects.firstOrNull()?.path
    }

    suspend fun open(path: String) = view(method("project.open").put("path", path))
    suspend fun get(path: String) = view(method("project.get").put("path", path))
    suspend fun save(path: String) = request(method("project.save").put("path", path))

    /**
     * Every file the project's document refers to: clips on all timelines,
     * background pictures and a picture cover. Read from the disk without
     * opening the project, so the recents order and any open session stay
     * as they are.
     */
    suspend fun mediaPaths(path: String): List<String> {
        val reply = request(method("project.media").put("path", path)) as? JSONObject ?: return emptyList()
        val paths = reply.optJSONArray("paths") ?: return emptyList()
        return (0 until paths.length()).mapNotNull { index -> paths.optString(index).ifBlank { null } }
    }

    /** Writes the document under a new name: `project.save` with `name`. */
    suspend fun rename(path: String, name: String) = request(method("project.save").put("path", path).put("name", name))

    /** Sets the active timeline's frame and rate, one undo step: `project.setVideo`. */
    suspend fun setVideo(path: String, width: Int, height: Int, rateNum: Long, rateDen: Long) = view(
        method("project.setVideo").put("path", path)
            .put("video", JSONObject().put("width", width).put("height", height).put("rateNum", rateNum).put("rateDen", rateDen)),
    )

    // -- pictures and sound outlines for the timeline --
    //
    // Plain JSON requests like every other, so both bridges carry them
    // without a binding of their own.

    /**
     * `media.filmstrip`: [count] pictures of [file] side by side at
     * [height] pixels, evenly across [from]..[to] seconds of it, as PNG
     * bytes. The reply's picture is `png` (concat-api's `Picture`); an
     * older build's `pngBase64` is read too.
     */
    suspend fun mediaFilmstrip(file: String, from: Double, to: Double, count: Int, height: Int): ByteArray {
        val reply = request(
            method("media.filmstrip").put("file", file).put("from", from).put("to", to)
                .put("count", count.coerceIn(1, 60)).put("height", height.coerceIn(16, 240)),
        ) as JSONObject
        return decodePicture(reply)
    }

    /** `media.peaks`: the loudness outline of [file]'s sound, [perSecond] slices a second. */
    suspend fun mediaPeaks(path: String?, file: String, perSecond: Int = 20): Peaks {
        val reply = request(
            method("media.peaks").put("path", path ?: JSONObject.NULL).put("file", file)
                .put("stream", JSONObject.NULL).put("perSecond", perSecond),
        ) as JSONObject
        fun floats(name: String): FloatArray {
            val array = reply.optJSONArray(name) ?: return FloatArray(0)
            return FloatArray(array.length()) { array.optDouble(it).toFloat() }
        }
        return Peaks(floats("min"), floats("max"), reply.optDouble("perSecond", perSecond.toDouble()).toFloat())
    }

    /** `media.beats`: Beat This! small0 musical beats & downbeats for [file]. */
    suspend fun mediaBeats(path: String?, file: String, stream: Int? = null): BeatsInfo {
        val reply = request(
            method("media.beats")
                .put("path", path ?: JSONObject.NULL)
                .put("file", file)
                .put("stream", stream ?: JSONObject.NULL),
        ) as JSONObject
        val arr = reply.optJSONArray("beats")
        val beats = if (arr == null) {
            emptyList()
        } else {
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                BeatPoint(
                    time = obj.optDouble("time", 0.0),
                    confidence = obj.optDouble("confidence", 0.0).toFloat(),
                    downbeat = obj.optBoolean("downbeat", false),
                )
            }
        }
        val tempo = if (reply.isNull("tempo")) null else reply.optDouble("tempo").takeIf { !it.isNaN() && it > 0.0 }
        return BeatsInfo(beats, tempo, reply.optDouble("seconds", 0.0))
    }

    /** `preview.frame`: the true frame at [time], written to [output] as a PNG. */
    suspend fun previewFrameTo(path: String, time: Double, output: String, width: Int, height: Int) = request(
        method("preview.frame").put("path", path).put("time", time).put("output", output).put("width", width).put("height", height),
    )

    private fun decodePicture(reply: JSONObject): ByteArray {
        val text = reply.optString("png").ifEmpty { reply.optString("pngBase64") }
        if (text.isEmpty()) throw ApiException("failed", "画面帧数据为空，请重试。")
        return android.util.Base64.decode(text, android.util.Base64.DEFAULT)
    }
    suspend fun close(path: String, save: Boolean) = request(method("project.close").put("path", path).put("save", save))
    suspend fun undo(path: String) = view(method("edit.undo").put("path", path))
    suspend fun redo(path: String) = view(method("edit.redo").put("path", path))
    suspend fun import(path: String, file: String) = view(method("media.import").put("path", path).put("file", file))

    /**
     * Files into the bin and onto a sound lane in one request: one undo
     * takes the clips and their files away together.
     */
    suspend fun placeSoundFiles(
        path: String,
        files: List<String>,
        start: Double,
        name: String? = null,
    ) = view(
        method("sound.placeFiles").put("path", path)
            .put("files", org.json.JSONArray(files)).put("start", start)
            .put("name", name ?: JSONObject.NULL),
    )

    suspend fun apply(path: String, command: JSONObject) =
        view(method("edit.apply").put("path", path).put("command", command))

    /** Starts an export; the job's name. */
    suspend fun exportRun(
        path: String,
        output: String,
        width: Int,
        height: Int,
        crf: Int,
        preset: String,
        codec: String = "h264",
        tenBit: Boolean = false,
        colorRange: String = "limited",
        fps: Int? = null,
        hdr: Boolean? = null,
    ): String {
        val call = method("export.run")
            .put("path", path)
            .put("output", output)
            .put("width", width)
            .put("height", height)
            .put("crf", crf)
            .put("preset", preset)
            .put("codec", codec)
            .put("tenBit", tenBit)
            .put("colorRange", colorRange)
        if (fps != null) {
            call.put("rateNum", fps.toLong()).put("rateDen", 1)
        }
        if (hdr != null) call.put("hdr", hdr)
        val started = request(call) as JSONObject
        return started.getString("job")
    }

    suspend fun exportCancel(job: String) = request(method("export.cancel").put("job", job))

    /** `cutout.analyse`: finds every mask the active timeline's cutouts still need; the job's name. */
    suspend fun cutoutAnalyse(path: String, force: Boolean = false, media: String? = null): String {
        val call = method("cutout.analyse").put("path", path).put("force", force)
        if (media != null) call.put("media", media)
        val started = request(call) as JSONObject
        return started.getString("job")
    }

    /** `cutout.brush`: reads the regions under the timeline's smart brush strokes; the job's name. */
    suspend fun cutoutBrush(path: String, media: String? = null, seedOnly: Boolean = false): String {
        val call = method("cutout.brush").put("path", path)
        if (media != null) call.put("media", media)
        if (seedOnly) call.put("seedOnly", true)
        val started = request(call) as JSONObject
        return started.getString("job")
    }

    /**
     * `cutout.mask`: the mask the preview cuts [clip] with at [at] seconds
     * of its source, as PNG bytes - the model's mask, the brush strokes
     * and the feather, the same mask the preview draws. Fails while the
     * instant is not analysed yet.
     */
    suspend fun cutoutMask(path: String, clip: String, at: Double): ByteArray {
        val reply = request(
            method("cutout.mask").put("path", path).put("clip", clip).put("at", at),
        ) as JSONObject
        return decodePicture(reply)
    }

    /**
     * `export.status`: how any job stands, a brush reading as well as an
     * export: `running`, `done`, `cancelled` or `failed`. Jobs that ended
     * long ago are gone, and that reads as done.
     */
    suspend fun jobState(job: String): String = try {
        (request(method("export.status").put("job", job)) as JSONObject).optString("state", "done")
    } catch (error: ApiException) {
        if (error.code == "notFound") "done" else throw error
    }

    /** Stops the analysis job; its events end cancelled. */
    suspend fun cutoutCancel(job: String) = exportCancel(job)

    suspend fun version(): VersionInfo {
        val json = request(method("version")) as JSONObject
        val caps = json.optJSONArray("capabilities")
        return VersionInfo(
            json.optString("apiVersion"),
            json.optString("concat"),
            caps?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
        )
    }

    /** The packages of one kind ("effect", "filter", "audio", "transition"), or all. */
    suspend fun catalogue(kind: String? = null): List<PackageInfo> {
        val request = method("catalogue.list").apply { if (kind != null) put("kind", kind) }
        return (request(request) as? JSONArray)?.objects()?.map(PackageInfo::from) ?: emptyList()
    }

    /** `project.cover`: the cover written to [output] as a PNG of [width] × [height]. */
    suspend fun projectCover(path: String, output: String, width: Int, height: Int) = request(
        method("project.cover").put("path", path).put("output", output).put("width", width).put("height", height),
    )

    // -- stickers and bounds --

    /** `shapes.list`: the Stickers page's cards, in order. */
    suspend fun shapes(): List<ShapeCard> =
        (request(method("shapes.list")) as? JSONArray)?.objects()?.map { ShapeCard(it.getString("id"), it.getJSONObject("style")) }
            ?: emptyList()

    /** `clips.bounds`: each title's and shape's painted block, by clip id. */
    suspend fun bounds(path: String): Map<String, ClipBounds> =
        (request(method("clips.bounds").put("path", path)) as? JSONArray)?.objects()?.associate {
            it.getString("clipId") to ClipBounds(it.optDouble("width"), it.optDouble("height"), it.optDouble("offsetX", 0.0), it.optDouble("offsetY", 0.0))
        } ?: emptyMap()

    // -- speech models --

    suspend fun models(): ModelsInfo = ModelsInfo.from(request(method("models.list")) as JSONObject)

    /** The families a title or caption can be set in, as the build's own faces name them. */
    suspend fun fontFamilies(): List<String> {
        val json = request(method("fonts.list")) as JSONObject
        val families = json.optJSONArray("families") ?: JSONArray()
        return (0 until families.length()).mapNotNull { families.optString(it).takeIf { name -> name.isNotBlank() } }
    }

    /** Starts a download; the job's name. [kind] is "transcriber" or "speech". */
    suspend fun modelsDownload(kind: String, id: String): String =
        (request(method("models.download").put("kind", kind).put("id", id)) as JSONObject).getString("job")

    suspend fun modelsDelete(kind: String, id: String) = request(method("models.delete").put("kind", kind).put("id", id))

    // -- captions --

    /** Starts hearing [clipId]; the job's name. Its words come in `captions.done`. */
    suspend fun captionsTranscribe(path: String, clipId: String, model: String, language: String?): String {
        val request = method("captions.transcribe").put("path", path).put("clipId", clipId).put("model", model)
        if (!language.isNullOrBlank()) request.put("language", language)
        return (request(request) as JSONObject).getString("job")
    }

    /** Writes [clipId]'s sound to [output] as 16 kHz mono WAV; how long it is, in seconds. */
    suspend fun captionsAudio(path: String, clipId: String, output: String): Double {
        val reply = request(method("captions.audio").put("path", path).put("clipId", clipId).put("output", output)) as JSONObject
        return reply.optDouble("seconds", 0.0)
    }

    /** Puts [segments] over [clipId] as titles, one undo step. */
    suspend fun captionsPlace(path: String, clipId: String, segments: List<CaptionSegment>, placement: String, size: String) = view(
        method("captions.place").put("path", path).put("clipId", clipId)
            .put("segments", JSONArray().apply { segments.forEach { put(it.toJson()) } })
            .put("placement", placement).put("size", size),
    )

    suspend fun captionsCancel(job: String) = request(method("captions.cancel").put("job", job))

    /** Places a SubRip file's cues on the timeline as captions; the file's times are the timeline's. */
    suspend fun captionsImportSrt(path: String, file: String, placement: String, size: String) = view(
        method("captions.importSrt").put("path", path).put("file", file)
            .put("placement", placement).put("size", size),
    )

    /** Writes the timeline's captions to a SubRip file. */
    suspend fun captionsExportSrt(path: String, file: String) =
        request(method("captions.exportSrt").put("path", path).put("file", file))

    // -- reading aloud --

    /** Starts reading [text] into a file in the project; the job's name. */
    suspend fun speechSpeak(path: String, text: String, model: String, voice: Int, speed: Double): String =
        (request(
            method("speech.speak").put("path", path).put("text", text).put("model", model)
                .put("voice", voice).put("speed", speed),
        ) as JSONObject).getString("job")

    suspend fun speechCancel(job: String) = request(method("speech.cancel").put("job", job))

    // -- clip operations that need the host: a frame grabbed, a file probed or written --

    /** The picture at [time] held for [duration] seconds: split, hold, ripple, one undo step. */
    suspend fun clipsFreeze(path: String, clipId: String, time: Double, duration: Double = 1.0) = view(
        method("clips.freeze").put("path", path).put("clipId", clipId).put("time", time).put("duration", duration),
    )

    /** The clip pointed at [file], keeping its place, length and look. */
    suspend fun clipsReplace(path: String, clipId: String, file: String) = view(
        method("clips.replace").put("path", path).put("clipId", clipId).put("file", file),
    )

    /** Starts writing the clip's span backwards; the job's name. `reverse.done` then says where. */
    suspend fun clipsReverse(path: String, clipId: String): String =
        (request(method("clips.reverse").put("path", path).put("clipId", clipId)) as JSONObject).getString("job")

    /** The clip shown from the copy a `reverse.done` [event] named. */
    suspend fun clipsUseReversed(path: String, event: JSONObject) = view(
        method("clips.useReversed").put("path", path).put("clipId", event.getString("clipId"))
            .put("file", event.getString("file")).put("sourceStart", event.getDouble("sourceStart"))
            .put("covered", event.getDouble("covered")),
    )

    suspend fun reverseCancel(job: String) = request(method("reverse.cancel").put("job", job))

    /** Queues background intra-frame proxy generation for all videos in the open project. */
    suspend fun projectEnsureProxies(path: String) {
        request(method("project.ensureProxies").put("path", path))
    }

    /** Starts voice/vocal stem separation on [clipId]; returns the job id. */
    suspend fun voiceIsolate(path: String, clipId: String, kind: String): String =
        (request(method("voice.isolate").put("path", path).put("clipId", clipId).put("kind", kind)) as JSONObject).getString("job")

    suspend fun voiceCancel(job: String) = request(method("voice.cancel").put("job", job))

    /** Starts AI enhance on [clipId]; returns the job id. */
    suspend fun clipsEnhance(path: String, clipId: String, scale: Double = 0.0, strength: Double = 0.75): String =
        (request(
            method("clips.enhance").put("path", path).put("clipId", clipId)
                .put("scale", scale).put("strength", strength),
        ) as JSONObject).getString("job")

    /** Attaches the enhanced file from `enhance.done` [event] onto the clip. */
    suspend fun clipsUseEnhanced(path: String, event: JSONObject) = view(
        method("clips.useEnhanced").put("path", path).put("clipId", event.getString("clipId"))
            .put("file", event.getString("file")).put("copyStart", event.optDouble("copyStart", 0.0)),
    )

    suspend fun enhanceCancel(job: String) = request(method("enhance.cancel").put("job", job))

    private fun method(name: String) = JSONObject().put("method", name)

    private companion object {
        const val TAG = "concat-api"
    }
}

/** The edit commands as `edit.apply` carries them (concat-api's wire.rs): `{"op": ..., camelCase fields}`. */
object Commands {
    private fun op(name: String) = JSONObject().put("op", name)
    private fun ids(ids: List<String>) = JSONArray().apply { ids.forEach { put(it) } }

    fun addClipsInSequence(mediaIds: List<String>, start: Double, trackId: String? = null, ripple: Boolean = trackId != null) =
        op("addClipsInSequence").put("mediaIds", ids(mediaIds)).put("start", start)
            .put("trackId", trackId ?: JSONObject.NULL).put("ripple", ripple)

    /** Sound onto a sound lane above the pictures; the engine picks or makes the lane. */
    fun placeSound(mediaIds: List<String>, start: Double, name: String? = null) =
        op("placeSound").put("mediaIds", ids(mediaIds)).put("start", start)
            .put("name", name ?: JSONObject.NULL)

    fun addClip(mediaId: String, trackId: String, start: Double, ripple: Boolean) =
        op("addClip").put("mediaId", mediaId).put("trackId", trackId).put("start", start).put("ripple", ripple)

    fun addTextClip(start: Double, style: JSONObject, duration: Double? = null, trackId: String? = null) =
        op("addTextClip").put("trackId", trackId ?: JSONObject.NULL).put("above", true).put("start", start)
            .put("style", style).apply { if (duration != null) put("duration", duration) }

    /** A caption lane's look ([look] is `{style, offsetY}`), every caption on it restyled to match, words kept. */
    fun setCaptionLook(trackId: String, look: JSONObject) = op("setCaptionLook").put("trackId", trackId).put("look", look)

    /** The project's cover: a frame at [time], a picture at [picture], or with neither back to a frame early in. */
    fun setCover(time: Double? = null, picture: String? = null) = op("setCover").put(
        "cover",
        when {
            picture != null -> JSONObject().put("kind", "picture").put("path", picture)
            time != null -> JSONObject().put("kind", "frame").put("time", time)
            else -> JSONObject.NULL
        },
    )

    /** A sticker over the picture, on the first free lane above it: [style] is the card's, [name] what the lane calls it. */
    fun addShapeClip(start: Double, style: JSONObject, name: String, duration: Double? = null) =
        op("addShapeClip").put("trackId", JSONObject.NULL).put("above", true).put("start", start)
            .put("style", style).put("name", name).apply { if (duration != null) put("duration", duration) }

    /** A treatment of the sound under it for its span: a sound layer when [sound]. */
    fun addLayerClip(effectId: String, name: String, start: Double, duration: Double, sound: Boolean = false) =
        op("addLayerClip").put("effectId", effectId).put("name", name).put("start", start)
            .put("duration", duration).put("sound", sound)

    fun splitClips(clipIds: List<String>, time: Double) = op("splitClips").put("clipIds", ids(clipIds)).put("time", time)

    fun duplicateClips(clipIds: List<String>) = op("duplicateClips").put("clipIds", ids(clipIds))

    fun removeClips(clipIds: List<String>, ripple: Boolean = true) =
        op("removeClips").put("clipIds", ids(clipIds)).put("ripple", ripple)

    /** The span [start]..[end] taken out of every lane; what follows is pulled onto the cut. */
    fun cutRange(start: Double, end: Double) = op("cutRange").put("start", start).put("end", end)

    fun setClipSpeed(clipId: String, speed: Double) =
        op("setClipSpeed").put("clipId", clipId).put("speed", speed).put("ripple", true)

    /** A speed graph over the clip: `[at, speed]` pairs, `at` 0..1, speed a sixteenth to sixteen; null back to one constant speed. */
    fun setClipSpeedCurve(clipId: String, curve: List<Pair<Double, Double>>?, ripple: Boolean = false) =
        op("setClipSpeedCurve").put("clipId", clipId).put("ripple", ripple)
            .apply {
                put(
                    "curve",
                    if (curve == null) JSONObject.NULL
                    else JSONArray().apply {
                        curve.forEach { (at, speed) -> put(JSONObject().put("at", at).put("speed", speed)) }
                    },
                )
            }

    fun trimClip(clipId: String, edge: String, delta: Double, ripple: Boolean) =
        op("trimClip").put("clipId", clipId).put("edge", edge).put("delta", delta).put("ripple", ripple)

    fun updateClip(clipId: String, patch: JSONObject) = op("updateClip").put("clipId", clipId).put("patch", patch)

    /** How its colour meets the picture beneath: normal, multiply, screen, add, lighten, darken. */
    fun setBlend(clipId: String, blend: String) = updateClip(clipId, JSONObject().put("blend", blend))

    /** The shake taken out when it is exported; `on` false takes it off. */
    fun setStabilize(clipId: String, on: Boolean) = op("setClipStabilize").put("clipId", clipId).put(
        "stabilize",
        if (!on) JSONObject.NULL
        else JSONObject()
            .put("smoothness", 0.5)
            .put("maxZoom", 1.2)
            .put("keepRotation", false)
            .put("tripod", false),
    )

    /** The sound stream it plays; null is the file's first. */
    fun setAudioStream(clipId: String, index: Int?) =
        updateClip(clipId, JSONObject().put("audioStream", index ?: JSONObject.NULL))

    /** A mark [at] seconds into the clip; [length] null for a single place. */
    fun addMarker(clipId: String, at: Double, name: String, length: Double? = null) =
        op("addMarker").put("clipId", clipId).put("at", at).put("name", name)
            .put("length", length ?: JSONObject.NULL)

    fun removeMarker(clipId: String, markerId: String) =
        op("removeMarker").put("clipId", clipId).put("markerId", markerId)

    fun clearMarkers(clipId: String) = op("clearMarkers").put("clipId", clipId)

    /** Puts [file] in place of [clipId]'s sound; the clip stays, its picture and edits with it. */
    fun replaceClipMedia(clipId: String, file: String, seconds: Double) =
        op("replaceClipMedia").put("clipId", clipId).put(
            "item",
            JSONObject()
                .put("path", file)
                .put("name", File(file).name)
                .put("duration", seconds)
                .put("kind", "audio")
                .put("hasAudio", true)
                .put("origin", "speech"),
        ).put("enhanced", false).put("offset", 0.0).put("sourceStart", JSONObject.NULL)

    /** A video's sound lifted onto a sound lane, tied to the picture; the picture is left muted. */
    fun detachAudio(clipId: String) = op("detachAudio").put("clipId", clipId)

    /**
     * The picture's placement: concat-doc's `SetClipTransform` (the
     * transform is not in `ClipPatch`). Scale over the fitted size,
     * offsets as fractions of the frame (positive right and down),
     * clockwise degrees.
     */
    fun setClipTransform(clipId: String, scale: Double, offsetX: Double, offsetY: Double, rotation: Double) =
        op("setClipTransform").put("clipId", clipId).put("scale", scale).put("offsetX", offsetX)
            .put("offsetY", offsetY).put("rotation", rotation)

    /** The cutout: `{"mode":"auto","subject":"auto","feather":0.01,"strokes":[]}`, or null to remove it. */
    fun setClipCutout(clipId: String, cutout: JSONObject?) =
        op("setClipCutout").put("clipId", clipId).put("cutout", cutout ?: JSONObject.NULL)

    /** One brush stroke over a cutout: [points] and [size] as shares of the source picture. */
    fun addCutoutStroke(
        clipId: String,
        tool: String,
        size: Double,
        points: List<Pair<Double, Double>>,
        at: Double? = null,
    ) = op("addCutoutStroke").put("clipId", clipId).put(
        "stroke",
        JSONObject()
            .put("tool", tool)
            .put("size", size)
            .put("points", JSONArray().apply { points.forEach { (x, y) -> put(JSONArray().put(x).put(y)) } })
            .apply { if (at != null) put("at", at) },
    )

    /** One key on one property ("scale", "offsetX", "offsetY", "rotation", "opacity", "volume"), [at] 0..1 into the clip. */
    fun setClipKey(clipId: String, property: String, at: Double, value: Double, ease: JSONArray? = null) =
        op("setClipKey").put("clipId", clipId).put("property", property).put("at", at).put("value", value)
            .apply { if (ease != null) put("ease", ease) }

    fun clearClipKey(clipId: String, property: String, at: Double) =
        op("clearClipKey").put("clipId", clipId).put("property", property).put("at", at)

    /** Every key of one property off: the number goes back to its constant value. */
    fun clearClipKeys(clipId: String, property: String) =
        op("clearClipKeys").put("clipId", clipId).put("property", property)

    /** What fills the frame behind the lowest picture: `{"kind":"none"}`, `{"kind":"blur","amount":..}`, `{"kind":"color","color":"#rrggbb"}`. */
    fun setTimelineBackground(timelineId: String, background: JSONObject) =
        op("setTimelineBackground").put("timelineId", timelineId).put("background", background)

    /**
     * Clips to new starts and lanes in one undo step: `{"op":"moveClips","moves":[{clipId,start,trackId}]}`.
     * With [ripple], a clip coming onto the main lane makes room for itself (what follows
     * moves right, every lane with it) and the main lane closes up behind a clip leaving it.
     */
    fun moveClips(moves: List<Triple<String, Double, String>>, ripple: Boolean = false) = op("moveClips").put(
        "ripple", ripple,
    ).put(
        "moves",
        JSONArray().apply {
            moves.forEach { (clip, start, track) -> put(JSONObject().put("clipId", clip).put("start", start).put("trackId", track)) }
        },
    )

    /** Clips onto a lane made for them, on top unless [bottom]: the lane and the move are one undo step; [ripple] closes the main lane up behind them. */
    fun moveClipsToNewTrack(moves: List<Pair<String, Double>>, bottom: Boolean, ripple: Boolean = false) =
        op("moveClipsToNewTrack").put(
            "moves",
            JSONArray().apply { moves.forEach { (clip, start) -> put(JSONObject().put("clipId", clip).put("start", start)) } },
        ).put("bottom", bottom).put("ripple", ripple)

    /** A new lane, on top of the others unless [bottom]. */
    fun addTrack(bottom: Boolean) = op("addTrack").put("bottom", bottom)

    /** One of a lane's toggles: `setTrackFlag`, its picture shown or hidden, or its sound muted. */
    fun setTrackFlag(trackId: String, flag: String, value: Boolean) =
        op("setTrackFlag").put("trackId", trackId).put("flag", flag).put("value", value)

    /** A file out of the bin: `removeMedia`, every clip of it gone with it. */
    fun removeMedia(mediaId: String) = op("removeMedia").put("mediaId", mediaId)

    /** A transition as a clip of its own over the lanes beneath it. */
    fun addTransitionClip(transitionId: String, name: String, start: Double, duration: Double? = null, trackId: String? = null) =
        op("addTransitionClip").put("transitionId", transitionId).put("name", name).put("start", start)
            .put("trackId", trackId ?: JSONObject.NULL).apply { if (duration != null) put("duration", duration) }

    /** A whole chain as `updateClip` replaces it: [field] is "videoEffects" or "filters". */
    fun setChain(clipId: String, field: String, chain: List<JSONObject>) =
        updateClip(clipId, JSONObject().put(field, JSONArray().apply { chain.forEach { put(it) } }))

    fun batch(commands: List<JSONObject>) = op("batch").put("commands", JSONArray().apply { commands.forEach { put(it) } })

    /** A transition clip's knobs, its package kept. */
    fun setTransitionParams(clipId: String, params: JSONObject) =
        op("setTransitionParams").put("clipId", clipId).put("params", params)

    /** Sets or clears voice isolation mix on a clip. */
    fun setClipVoice(clipId: String, kind: String?, voice: Double = 1.0, background: Double = 0.0) =
        op("setClipVoice").put("clipId", clipId).put(
            "voice",
            if (kind == null) JSONObject.NULL
            else JSONObject().put("kind", kind).put("voice", voice).put("background", background),
        )

    /** Toggles whether a clip shows its enhanced copy or original. */
    fun setClipEnhanced(clipId: String, on: Boolean) =
        op("setClipEnhanced").put("clipId", clipId).put("on", on)

    /** A title's style: the document's `TextStyle`; fields left out take its defaults. */
    fun textStyle(content: String, fontSize: Double, color: String, base: JSONObject? = null, fontWeight: Double? = null): JSONObject =
        JSONObject(base?.toString() ?: "{}").put("content", content).put("fontSize", fontSize).put("color", color)
            .apply { if (fontWeight != null) put("fontWeight", fontWeight) }
}
