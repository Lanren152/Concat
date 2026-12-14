package app.concat.editor.media

/**
 * When an import is re-encoded on the way in, and to what size. Only a
 * file that is both large and larger than 1080p is re-encoded: compressing
 * a file that already fits the 1080p box loses quality and takes minutes
 * on a phone for nothing.
 */
object ImportRules {
    /** Files up to this size are imported as they are. */
    const val OVER_BYTES = 200L * 1024 * 1024

    /** The short side a re-encoded import is scaled down to. */
    const val SHORT_SIDE = 1080

    /** Whether an import of [bytes] whose picture shows at [width]×[height] is re-encoded. */
    fun needsCompress(bytes: Long, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return bytes > OVER_BYTES && minOf(width, height) > SHORT_SIDE
    }

    /** The picture's size as it shows: width and height swapped when the picture is turned on its side. */
    fun shownSize(width: Int, height: Int, rotation: Int): Pair<Int, Int> =
        if (rotation == 90 || rotation == 270) height to width else width to height

    /** The re-encoded picture's size: the short side brought down to 1080, both sides even. */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1920 to SHORT_SIDE
        val scale = minOf(1.0, SHORT_SIDE.toDouble() / minOf(width, height))
        val w = ((width * scale).toInt() and -2).coerceAtLeast(2)
        val h = ((height * scale).toInt() and -2).coerceAtLeast(2)
        return w to h
    }
}
