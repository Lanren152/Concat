// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.api

import org.json.JSONArray
import org.json.JSONObject

/*
 * What the app reads out of the API's replies (concat-api's message.rs).
 * An editor view's `project` is the phone's view of the edit, made by the
 * engine for this app (concat-mobile's view.rs, which says what each field
 * is and its unit): times in seconds, ids as strings handed back as they
 * are. Only the fields the phone shows; the rest of each object is
 * ignored, and kept where a command needs it back whole (a title's style,
 * a chain, a mask), in the spelling the command takes.
 */

/** One recents entry: `project.list`. */
data class ProjectInfo(
    val path: String,
    val name: String,
    val width: Int,
    val height: Int,
    val rateNum: Long,
    val rateDen: Long,
    val openedAt: Long,
) {
    companion object {
        fun from(json: JSONObject) = ProjectInfo(
            path = json.optString("path"),
            name = json.optString("name"),
            width = json.optInt("width"),
            height = json.optInt("height"),
            rateNum = json.optLong("rateNum", 30),
            rateDen = json.optLong("rateDen", 1).coerceAtLeast(1),
            openedAt = json.optLong("openedAt"),
        )
    }
}

enum class ClipKind {
    Video, Audio, Image, Text, Shape, Layer, SoundLayer, Transition, Other;

    /** Whether the clip plays sound of its own: what captions can hear. */
    val hasSound get() = this == Video || this == Audio
}

/**
 * One link of a clip's effect chain (`AppliedFilter`): the package, its
 * knobs as set, and the whole object, so a chain sent back keeps what the
 * phone does not edit (keys).
 */
data class AppliedEffect(val id: String, val params: Map<String, Double>, val enabled: Boolean, val raw: JSONObject) {
    /** The same link with one knob set. */
    fun withParam(key: String, value: Double): JSONObject {
        val out = JSONObject(raw.toString())
        val params = out.optJSONObject("params") ?: JSONObject()
        out.put("params", params.put(key, value))
        return out
    }

    companion object {
        fun from(json: JSONObject): AppliedEffect {
            val params = json.optJSONObject("params")
            val map = LinkedHashMap<String, Double>()
            params?.keys()?.forEach { key -> map[key] = params.optDouble(key) }
            return AppliedEffect(json.optString("id"), map, json.optBoolean("enabled", true), json)
        }

        /** A new link at the package's defaults. */
        fun fresh(id: String): JSONObject = JSONObject().put("id", id).put("params", JSONObject()).put("enabled", true)

        fun list(array: JSONArray?): List<AppliedEffect> = array?.objects()?.map(::from) ?: emptyList()
    }
}

/** One sound stream a file holds, as its probe numbers them. */
data class AudioTrack(
    val index: Int,
    val channels: Int,
    val sampleRate: Int,
    val codec: String,
    val language: String,
    val title: String,
)

data class MediaItem(
    val id: String,
    val path: String,
    val name: String,
    val kind: String,
    val duration: Double?,
    /** The picture's size, when the probe found one. */
    val width: Int = 0,
    val height: Int = 0,
    /** Every sound stream the probe listed; empty for a file it did not list. */
    val audioTracks: List<AudioTrack> = emptyList(),
)

/** A mark on a clip's own time: [at] seconds from its start, [length] zero for a place. */
data class ClipMarker(val id: String, val at: Double, val length: Double, val name: String)

/** One lane; [captions] is a caption lane's shared look (`{style, offsetY}`), none for any other. */
data class Track(val id: String, val visible: Boolean, val muted: Boolean, val captions: JSONObject? = null)

data class Clip(
    val id: String,
    val trackId: String,
    val mediaId: String,
    val name: String,
    val kind: ClipKind,
    val start: Double,
    val duration: Double,
    val sourceStart: Double,
    val volume: Double,
    /** Left/right balance: -1 hard left, 0 centred, 1 hard right. */
    val pan: Double = 0.0,
    val speed: Double,
    /** A title's whole style, as the document holds it. */
    val text: JSONObject?,
    /** The picture's chain, in order; a transition clip's package is its first link, which no chain edit changes. */
    val videoEffects: List<AppliedEffect> = emptyList(),
    /** The sound's chain, in order. */
    val filters: List<AppliedEffect> = emptyList(),
    /** Placement: a multiplier over the fitted size. */
    val scale: Double = 1.0,
    /** Offset from centred, as a fraction of the frame's width; positive is right. */
    val offsetX: Double = 0.0,
    /** The same down the frame's height; positive is down. */
    val offsetY: Double = 0.0,
    /** Clockwise degrees about the picture's centre. */
    val rotation: Double = 0.0,
    val opacity: Double = 1.0,
    /** How its colour meets what is beneath: `normal`, `multiply`, `screen`, `add`, `lighten`, `darken`. */
    val blend: String = "normal",
    /** The shake is taken out when it is exported. */
    val stabilize: Boolean = false,
    /** Which sound stream of the file it plays; null is the file's first. */
    val audioStream: Int? = null,
    /** The marks on its own time. */
    val markers: List<ClipMarker> = emptyList(),
    /** The speed graph a curve was drawn from, `[at, speed]` pairs; empty for a constant speed. */
    val speedCurve: List<Pair<Double, Double>> = emptyList(),
    val muted: Boolean = false,
    /** Voices kept at their pitch when the speed is not 1. */
    val keepPitch: Boolean = true,
    val flipH: Boolean = false,
    val fadeIn: Double = 0.0,
    val fadeOut: Double = 0.0,
    /** The instants keyed, `0..=1` into the clip, of each property that has keys. */
    val keys: Map<String, List<Double>> = emptyMap(),
    /** The crop (`left`, `top`, `right`, `bottom`, each `0..1` cut off), or none. */
    val crop: JSONObject? = null,
    /** The cutout (`mode`, `subject`, `feather`, `strokes`), or none. */
    val cutout: JSONObject? = null,
    /** The masks, top first, as the document holds them. */
    val masks: List<JSONObject> = emptyList(),
    /** The entrance (`in`), exit (`out`) and loop (`loop`), or none. */
    val motion: JSONObject? = null,
    /** Voice / vocal stem isolation mix, or none. */
    val voice: ClipVoice? = null,
    /** AI super-resolution / enhanced copy state, or none. */
    val enhanced: ClipEnhanced? = null,
) {
    val end get() = start + duration

    /** Whether the preview can move it about: a title, a picture, a layer over the main track. */
    val placeable get() = kind == ClipKind.Text || kind == ClipKind.Shape || kind == ClipKind.Image || kind == ClipKind.Video || kind == ClipKind.Other

    /** Whether any property is keyed within half a frame of [at] (0..1 into the clip). */
    fun keyedAt(at: Double, tolerance: Double): Boolean = keys.values.any { list -> list.any { kotlin.math.abs(it - at) <= tolerance } }
}

data class ClipVoice(
    /** `"speech"` (DFN3) or `"vocals"` (Spleeter 2-stems). */
    val kind: String,
    /** Voice/vocals gain (`0.0..=2.0`, 1.0 as recorded). */
    val voice: Double,
    /** Background/accompaniment gain (`0.0..=2.0`, 1.0 as recorded). */
    val background: Double,
)

data class ClipEnhanced(
    val on: Boolean,
    val copyId: String,
)

/** `EditorView`: what every project and edit method replies with. */
data class ProjectView(
    val name: String,
    val width: Int,
    val height: Int,
    val rateNum: Long,
    val rateDen: Long,
    /** The timeline's output colour: `sdr`, `hlg` or `pq`. */
    val colorSpace: String = "sdr",
    val canUndo: Boolean,
    val canRedo: Boolean,
    /** The engine's name for what undo would take back, in English; see [EditLabels]. */
    val undoLabel: String? = null,
    /** The same for redo. */
    val redoLabel: String? = null,
    val media: List<MediaItem>,
    /** The active timeline's lanes, bottom first: the last one is drawn on top. */
    val tracks: List<Track>,
    val clips: List<Clip>,
    val createdId: String?,
    /** The active timeline's id: what the timeline commands name. */
    val timelineId: String = "",
    /** The cover as the document holds it (`{"kind":"frame","time":s}` or `{"kind":"picture","path":..}`), or none. */
    val cover: JSONObject? = null,
    /** The canvas fill under the picture (`{"kind":"none"|"color"|"blur"|"picture",...}`), or none. */
    val background: JSONObject? = null,
) {
    val fps: Double get() = rateNum.toDouble() / rateDen.coerceAtLeast(1)
    /** Whether the timeline is an HDR one, so an export can keep it HDR or tone-map it. */
    val hdr: Boolean get() = colorSpace == "hlg" || colorSpace == "pq"
    val duration: Double get() = clips.maxOfOrNull { it.end } ?: 0.0

    /** Where the picture lanes end: where an import lands. */
    val pictureEnd: Double
        get() = clips.filter { it.kind == ClipKind.Video || it.kind == ClipKind.Image }.maxOfOrNull { it.end } ?: 0.0

    fun clip(id: String?) = clips.firstOrNull { it.id == id }
    fun mediaOf(clip: Clip) = media.firstOrNull { it.id == clip.mediaId }

    companion object {
        fun from(json: JSONObject): ProjectView {
            val project = json.optJSONObject("project") ?: JSONObject()
            val settings = json.optJSONObject("settings") ?: JSONObject()
            val timelines = project.optJSONArray("timelines") ?: JSONArray()
            val activeId = project.optString("activeTimelineId")
            var timeline: JSONObject? = null
            for (i in 0 until timelines.length()) {
                val candidate = timelines.getJSONObject(i)
                if (timeline == null || candidate.optString("id") == activeId) timeline = candidate
            }
            timeline = timeline ?: JSONObject()
            val video = timeline.optJSONObject("video")
            return ProjectView(
                name = settings.optString("name"),
                width = video?.optInt("width") ?: settings.optInt("width", 1080),
                height = video?.optInt("height") ?: settings.optInt("height", 1920),
                rateNum = video?.optLong("rateNum") ?: settings.optLong("rateNum", 30),
                rateDen = (video?.optLong("rateDen") ?: settings.optLong("rateDen", 1)).coerceAtLeast(1),
                colorSpace = video?.optString("colorSpace", "sdr")?.ifBlank { "sdr" } ?: "sdr",
                cover = project.optJSONObject("cover"),
                background = timeline.optJSONObject("background"),
                canUndo = json.optBoolean("canUndo"),
                canRedo = json.optBoolean("canRedo"),
                undoLabel = json.optString("undoLabel").ifBlank { null },
                redoLabel = json.optString("redoLabel").ifBlank { null },
                media = (project.optJSONArray("media") ?: JSONArray()).objects().map {
                    MediaItem(
                        id = it.optString("id"),
                        path = it.optString("path"),
                        name = it.optString("name"),
                        kind = it.optString("kind"),
                        duration = if (it.isNull("duration")) null else it.optDouble("duration"),
                        width = it.optInt("width"),
                        height = it.optInt("height"),
                        audioTracks = (it.optJSONArray("audioTracks") ?: JSONArray()).objects().map { track ->
                            AudioTrack(
                                index = track.optInt("index"),
                                channels = track.optInt("channels"),
                                sampleRate = track.optInt("sampleRate"),
                                codec = track.optString("codec"),
                                language = track.optString("language"),
                                title = track.optString("title"),
                            )
                        },
                    )
                },
                tracks = (timeline.optJSONArray("tracks") ?: JSONArray()).objects().map {
                    Track(it.optString("id"), it.optBoolean("visible", true), it.optBoolean("muted"), it.optJSONObject("captions"))
                },
                clips = (timeline.optJSONArray("clips") ?: JSONArray()).objects().map {
                    Clip(
                        id = it.optString("id"),
                        trackId = it.optString("trackId"),
                        mediaId = it.optString("mediaId"),
                        name = it.optString("name"),
                        kind = when (it.optString("kind")) {
                            "video" -> ClipKind.Video
                            "audio" -> ClipKind.Audio
                            "image" -> ClipKind.Image
                            "text" -> ClipKind.Text
                            "shape" -> ClipKind.Shape
                            "layer" -> ClipKind.Layer
                            "soundLayer" -> ClipKind.SoundLayer
                            "transition" -> ClipKind.Transition
                            else -> ClipKind.Other
                        },
                        start = it.optDouble("start", 0.0),
                        duration = it.optDouble("duration", 0.0),
                        sourceStart = it.optDouble("sourceStart", 0.0),
                        volume = it.optDouble("volume", 1.0),
                        pan = it.optDouble("pan", 0.0).takeIf { v -> !v.isNaN() }?.coerceIn(-1.0, 1.0) ?: 0.0,
                        speed = it.optDouble("speed", 1.0),
                        speedCurve = it.optJSONArray("speedCurve")?.let { list ->
                            (0 until list.length()).mapNotNull { i ->
                                val pair = list.optJSONArray(i) ?: return@mapNotNull null
                                pair.optDouble(0).takeIf { v -> !v.isNaN() }?.let { at -> at to pair.optDouble(1, 1.0) }
                            }
                        }.orEmpty(),
                        text = it.optJSONObject("text"),
                        videoEffects = AppliedEffect.list(it.optJSONArray("videoEffects")),
                        filters = AppliedEffect.list(it.optJSONArray("filters")),
                        scale = it.optDouble("scale", 1.0).takeIf { v -> !v.isNaN() } ?: 1.0,
                        offsetX = it.optDouble("offsetX", 0.0).takeIf { v -> !v.isNaN() } ?: 0.0,
                        offsetY = it.optDouble("offsetY", 0.0).takeIf { v -> !v.isNaN() } ?: 0.0,
                        rotation = it.optDouble("rotation", 0.0).takeIf { v -> !v.isNaN() } ?: 0.0,
                        opacity = it.optDouble("opacity", 1.0).takeIf { v -> !v.isNaN() } ?: 1.0,
                        blend = it.optString("blend", "normal").ifBlank { "normal" },
                        stabilize = it.optBoolean("stabilize"),
                        audioStream = if (it.isNull("audioStream")) null else it.optInt("audioStream"),
                        markers = (it.optJSONArray("markers") ?: JSONArray()).objects().map { marker ->
                            ClipMarker(
                                id = marker.optString("id"),
                                at = marker.optDouble("at", 0.0),
                                length = marker.optDouble("length", 0.0),
                                name = marker.optString("name"),
                            )
                        },
                        muted = it.optBoolean("muted"),
                        keepPitch = it.optBoolean("keepPitch", true),
                        flipH = it.optBoolean("flipH"),
                        fadeIn = it.optDouble("fadeIn", 0.0).takeIf { v -> !v.isNaN() } ?: 0.0,
                        fadeOut = it.optDouble("fadeOut", 0.0).takeIf { v -> !v.isNaN() } ?: 0.0,
                        keys = keysOf(it.optJSONArray("keys")),
                        crop = it.optJSONObject("crop"),
                        cutout = it.optJSONObject("cutout"),
                        masks = it.optJSONArray("masks")?.let { list -> (0 until list.length()).mapNotNull { i -> list.optJSONObject(i) } }.orEmpty(),
                        motion = it.optJSONObject("motion"),
                        voice = it.optJSONObject("voice")?.let { v ->
                            ClipVoice(
                                kind = v.optString("kind", "speech"),
                                voice = v.optDouble("voice", 1.0),
                                background = v.optDouble("background", 1.0),
                            )
                        },
                        enhanced = it.optJSONObject("enhanced")?.let { e ->
                            ClipEnhanced(
                                on = e.optBoolean("on", false),
                                copyId = e.optString("copyId"),
                            )
                        },
                    )
                }.sortedBy { it.start },
                createdId = json.optString("createdId").ifEmpty { null },
                timelineId = timeline.optString("id"),
            )
        }

        /** `[{"property": "scale", "at": 0.2, "value": 1.1, "ease": ...}]`: the instants each property is keyed at. */
        private fun keysOf(json: JSONArray?): Map<String, List<Double>> {
            if (json == null) return emptyMap()
            return json.objects().filter { !it.optDouble("at").isNaN() }
                .groupBy({ it.optString("property") }, { it.optDouble("at") })
        }
    }
}

/** Something that happened to an export job: message.rs's `Event`. */
sealed interface ApiEvent {
    val job: String

    data class Progress(override val job: String, val frame: Long, val total: Long, val stage: String) : ApiEvent
    data class Analysing(override val job: String, val what: String, val fraction: Double) : ApiEvent
    data class Done(override val job: String, val output: String, val width: Int, val height: Int) : ApiEvent
    data class Failed(override val job: String, val code: String, val message: String) : ApiEvent

    companion object {
        fun parse(text: String): ApiEvent? {
            val json = try {
                JSONObject(text)
            } catch (_: Exception) {
                return null
            }
            val job = json.optString("job")
            return when (json.optString("event")) {
                "export.progress" -> Progress(job, json.optLong("frame"), json.optLong("total"), json.optString("stage"))
                "cutout.progress" -> Analysing(job, "cutout", json.optDouble("fraction"))
                "stabilize.progress" -> Analysing(job, "stabilize", json.optDouble("fraction"))
                "export.done" -> Done(job, json.optString("output"), json.optInt("width"), json.optInt("height"))
                "export.failed" -> {
                    val error = json.optJSONObject("error") ?: JSONObject()
                    Failed(job, error.optString("code", "failed"), error.optString("message"))
                }
                else -> null
            }
        }
    }
}

/** One speech model: `models.list`'s `ModelInfo`. */
data class ModelInfo(
    val id: String,
    val label: String,
    val blurb: String,
    val family: String,
    val englishOnly: Boolean,
    val sizeBytes: Long,
    val downloaded: Boolean,
) {
    /** The engine names its models in English; the phone says them in Chinese. */
    val localLabel: String
        get() = app.concat.editor.models.SherpaModels.find(id)?.label ?: when (id) {
            "tiny.en" -> "微型（英文）"
            "tiny" -> "微型（多语言）"
            "base.en" -> "基础（英文）"
            "base" -> "基础（多语言）"
            "small.en" -> "小型（英文）"
            "small" -> "小型（多语言）"
            "system-voice" -> "手机语音"
            "chatterbox-turbo-q8" -> "录音室语音"
            "kokoro", "kokoro-82m-v1.0" -> "多音色"
            else -> label
        }

    val localBlurb: String
        get() = app.concat.editor.models.SherpaModels.find(id)?.blurb ?: when (id) {
            "tiny.en" -> "最快草稿，人名和标点容易出错。"
            "tiny" -> "最快草稿，支持任意语言。"
            "base.en" -> "速度与质量较平衡，约为实时的 10 倍。"
            "base" -> "质量更稳，支持任意语言。"
            "small.en" -> "措辞明显更好，但慢几倍。"
            "small" -> "内置模型里质量最好，支持任意语言。"
            "system-voice" -> "用手机自带的语音，立即可用，无需下载。"
            "chatterbox-turbo-q8" -> "最接近录音室；可用内置音色或你自己的声音样本。英文，较慢，约 1 GB。"
            "kokoro", "kokoro-82m-v1.0" -> "54 种音色，其中 8 种中文。离线合成，随包内置。"
            else -> blurb
        }

    /** The language codes this recogniser takes, or null where whisper's full list applies. */
    val languages: List<String>?
        get() = app.concat.editor.models.SherpaModels.find(id)?.languages?.takeIf { it.isNotEmpty() }

    /** Whether a language choice changes anything; auto-detect models ignore hints. */
    val languageHint: Boolean
        get() = app.concat.editor.models.SherpaModels.find(id)?.languageHint ?: true

    /** Whether this recogniser emits reliable word/token timestamps for word-level talk-cut. */
    val hasWordTimestamps: Boolean
        get() = app.concat.editor.models.SherpaModels.find(id)?.hasWordTimestamps ?: true

    companion object {
        fun from(json: JSONObject) = ModelInfo(
            id = json.optString("id"),
            label = json.optString("label").ifBlank { json.optString("id") },
            blurb = json.optString("blurb"),
            family = json.optString("family"),
            englishOnly = json.optBoolean("englishOnly"),
            sizeBytes = json.optLong("sizeBytes"),
            downloaded = json.optBoolean("downloaded"),
        )
    }
}

data class VoiceItem(val id: Int, val name: String, val family: String, val language: String? = null)

/** `models.list`: what hears (captions), what reads aloud, and the voices. */
data class ModelsInfo(val transcribers: List<ModelInfo>, val speech: List<ModelInfo>, val voices: List<VoiceItem>) {
    companion object {
        val EMPTY = ModelsInfo(emptyList(), emptyList(), emptyList())

        fun from(json: JSONObject) = ModelsInfo(
            transcribers = (json.optJSONArray("transcribers") ?: JSONArray()).objects().map(ModelInfo::from),
            speech = (json.optJSONArray("speech") ?: JSONArray()).objects().map(ModelInfo::from),
            voices = (json.optJSONArray("voices") ?: JSONArray()).objects().map {
                VoiceItem(
                    it.optInt("id"),
                    it.optString("name"),
                    it.optString("family"),
                    it.optString("language").ifBlank { null },
                )
            },
        )
    }
}

/** One knob of a package: `ParamInfo`. */
data class ParamInfo(
    val key: String,
    val label: String,
    val type: String,
    val min: Double,
    val max: Double,
    val default: Double,
    val step: Double,
    val unit: String,
    val values: List<Double>,
    val labels: List<String>,
) {
    /** What a slider can show: numbers, a switch, a choice. Colours and points are left to the desktop. */
    val sliderable get() = type == "float" || type == "int" || type == "bool" || type == "enum"

    companion object {
        fun from(json: JSONObject): ParamInfo {
            val values = json.optJSONArray("values")
            val labels = json.optJSONArray("labels")
            return ParamInfo(
                key = json.optString("key"),
                label = json.optString("label").ifBlank { json.optString("key") },
                type = json.optString("type", "float"),
                min = json.optDouble("min", 0.0),
                max = json.optDouble("max", 1.0),
                default = json.optDouble("default", 0.0),
                step = json.optDouble("step", 0.0),
                unit = json.optString("unit"),
                values = values?.let { a -> (0 until a.length()).map { a.optDouble(it) } } ?: emptyList(),
                labels = labels?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            )
        }
    }
}

/** One effect, filter, sound effect or transition: `catalogue.list`'s `PackageInfo`. */
data class PackageInfo(
    val id: String,
    val name: String,
    val kind: String,
    val category: String,
    val description: String,
    val intensity: String?,
    val params: List<ParamInfo>,
) {
    companion object {
        fun from(json: JSONObject) = PackageInfo(
            id = json.optString("id"),
            name = json.optString("name").ifBlank { json.optString("id") },
            kind = json.optString("kind"),
            category = json.optString("category").ifBlank { "Other" },
            description = json.optString("description"),
            intensity = if (json.isNull("intensity")) null else json.optString("intensity").ifEmpty { null },
            params = (json.optJSONArray("params") ?: JSONArray()).objects().map(ParamInfo::from),
        )
    }
}

/**
 * One spoken unit of a [CaptionSegment] with its own start and end, seconds
 * into the clip's sound. The text keeps the space a word's start carries
 * before an English word, so joining the units' texts spells the line.
 */
data class CaptionWord(val start: Double, val end: Double, val text: String) {
    companion object {
        fun list(array: JSONArray?): List<CaptionWord> = array?.objects()?.map {
            CaptionWord(it.optDouble("start"), it.optDouble("end"), it.optString("text"))
        } ?: emptyList()
    }
}

/**
 * One stretch of speech heard in a clip, seconds into the clip's sound.
 * [breaks] are the moments inside it where a word begins, so a line can be
 * cut where the speaker paused rather than in the middle of a word.
 * [words] carries every spoken unit with its own start and end when the
 * recogniser gives them; the line-reader (剪口播) cuts by these.
 */
data class CaptionSegment(
    val start: Double,
    val end: Double,
    val text: String,
    val breaks: List<Double> = emptyList(),
    val words: List<CaptionWord> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().put("start", start).put("end", end).put("text", text)

    companion object {
        fun list(array: JSONArray?): List<CaptionSegment> = array?.objects()?.map {
            CaptionSegment(
                it.optDouble("start"),
                it.optDouble("end"),
                it.optString("text"),
                words = CaptionWord.list(it.optJSONArray("words")),
            )
        } ?: emptyList()
    }
}

/** `version`: the build and the contract it speaks. */
data class VersionInfo(val apiVersion: String, val concat: String, val capabilities: List<String>)

/**
 * A title's or shape's block as the engine painted it (`clips.bounds`):
 * fractions of the frame, before the clip's scale; [offsetX]/[offsetY] are
 * where the block's centre sits from the clip's position.
 */
data class ClipBounds(val width: Double, val height: Double, val offsetX: Double, val offsetY: Double)

/** One Stickers card (`shapes.list`): its stable id and the look it places, as `addShapeClip`'s `style`. */
data class ShapeCard(val id: String, val style: JSONObject)

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** The engine's undo labels, in English, said the way the app says them. */
object EditLabels {
    private val SPOKEN = mapOf(
        "Import file" to "导入素材",
        "Remove file" to "移除素材",
        "Mark slot" to "标记素材位",
        "Fill slot" to "填充素材位",
        "Relink file" to "重新链接素材",
        "Set colour range" to "设置色域",
        "Mark beats" to "标记节拍",
        "Edit" to "编辑",
        "Add clip" to "添加片段",
        "Add clips" to "添加片段",
        "Add sound" to "添加声音",
        "Add title" to "添加文字",
        "Add shape" to "添加图形",
        "Add layer" to "添加图层",
        "Add transition" to "添加转场",
        "Adjust transition" to "调整转场",
        "Add captions" to "添加字幕",
        "Restyle captions" to "修改字幕样式",
        "Add key" to "添加关键帧",
        "Remove key" to "删除关键帧",
        "Remove keys" to "清除关键帧",
        "Remove background" to "抠像",
        "Stabilize" to "防抖",
        "Add marker" to "添加标记",
        "Remove marker" to "删除标记",
        "Clear markers" to "清除标记",
        "Isolate voice" to "人声分离",
        "Brush cutout" to "画笔修正",
        "Move clips" to "移动片段",
        "Trim clip" to "裁剪片段",
        "Split clip" to "分割片段",
        "Duplicate" to "复制片段",
        "Replace file" to "替换素材",
        "Enhance" to "画质增强",
        "Freeze frame" to "定格画面",
        "Merge clips" to "合并片段",
        "Consolidate clips" to "合成片段",
        "Delete" to "删除片段",
        "Cut range" to "剪掉区间",
        "Edit clip" to "修改片段",
        "Change volume" to "调整音量",
        "Balance sound" to "调整左右平衡",
        "Mute clip" to "静音",
        "Unmute clip" to "取消静音",
        "Rename clip" to "重命名片段",
        "Set opacity" to "调整不透明度",
        "Set fades" to "调整淡入淡出",
        "Edit title" to "修改文字",
        "Edit shape" to "修改图形",
        "Change sound" to "修改声音",
        "Change effects" to "修改画面效果",
        "Edit mask" to "修改蒙版",
        "Crop picture" to "裁剪画面",
        "Flip picture" to "翻转画面",
        "Pick sound track" to "选择音轨",
        "Set pitch" to "设置变调",
        "Set transition" to "设置转场",
        "Set animation" to "设置动画",
        "Set blend" to "设置混合",
        "Set background" to "设置背景",
        "Style words" to "修改文字样式",
        "Change speed" to "调整速度",
        "Speed ramp" to "设置变速曲线",
        "Remove speed ramp" to "清除变速曲线",
        "Move picture" to "移动画面",
        "Fit to frame" to "适应画幅",
        "Fill frame" to "填满画幅",
        "Detach audio" to "提取音频",
        "Reattach audio" to "恢复原声",
        "Add lane" to "添加轨道",
        "Delete lane" to "删除轨道",
        "Show lane" to "显示轨道",
        "Hide lane" to "隐藏轨道",
        "Mute lane" to "静音轨道",
        "Unmute lane" to "取消轨道静音",
        "New timeline" to "新建时间线",
        "Delete timeline" to "删除时间线",
        "Timeline format" to "修改画幅",
        "Timeline background" to "设置时间线背景",
        "Link lanes" to "设置轨道联动",
        "Rename timeline" to "重命名时间线",
        "Switch timeline" to "切换时间线",
        "Move tab" to "移动时间线",
        "Set cover" to "设置封面",
        "Add font" to "添加字体",
        "Remove font" to "移除字体",
    )

    fun spoken(label: String?): String? = label?.let { SPOKEN[it] ?: it }
}
