// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.cloud

/**
 * Edge's `Sec-MS-GEC` token. Edge derives it from the time rounded to five
 * minutes plus its trusted token, through a modified SHA-256 (different
 * initial state and two tweaked round constants) mixed with a 64-bit
 * checksum. The server rejects a plain SHA-256, so the oddities here are
 * deliberate; the reference is the `drm` module of edge-tts.
 */
object EdgeDrm {
    private const val WIN_EPOCH = 11_644_473_600L
    private const val SALT = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val MASK = 0xFFFFFFFFL

    private val ROUND = longArrayOf(
        0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5, 0x3956C25B, 0x59F111F1,
        0x923F82A4, 0xAB1C5ED5, 0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3,
        0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174, 0xE49B69C1, 0xEFBE4786,
        0x0FC19DC6, 0x240CA1CC, 0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
        0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7, 0xC6E00BF3, 0xD5A79147,
        0x06CA6351, 0x14292967, 0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13,
        0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85, 0xA2BFE8A1, 0xA81A664B,
        0xC24B8B70, 0xC76C51A3, 0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
        0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5, 0x391C0CB3, 0x4ED8AA4A,
        0x5B9CCA4F, 0x682E6FF3, 0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208,
        0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2,
    )
    private const val ADJUSTMENT = 0xC9DC06A7L
    private const val SIGMA0_ADJUSTMENT = 0x059C0B80L
    private const val SIGMA1_ADJUSTMENT = 0x000B92C0L

    private val BLOCK = ROUND.copyOf().also { it[14] = ADJUSTMENT }
    private val INITIAL = longArrayOf(
        0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A,
        0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19,
    )
    private val STATE = longArrayOf(
        0xFD9FBEA2, 0x91243CE7, 0xBE499094, 0xCD2E1E0A,
        0x6C006F49, 0x04BD35AB, 0xFEB0A7E4, 0x03EFFBD2,
    )
    private val SCHEDULE = longArrayOf(
        0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA, 0xA622EE8C, 0xD1DD9491,
        0xC0DD25A0, 0xF9E70AB6, 0xF0C31573, 0x7058CE4E, 0x7188E606, 0x00E5AB33,
        0xD258B060, 0x72766564,
    )

    private val CS64_COEFFICIENTS = longArrayOf(
        0xE82E91B1, 0x44DE24C6, 0x3BEB65BC, 0xC89C5933, 0x8D1EC211, 0x314EF5D5,
        0xE92491B1, 0xF0A5B9D5, 0x06064CF3, 0xDA79FA60, 0xBED20560, 0x89F9C9F8,
        0x35FA38C6, 0xCB49E3C6,
    )
    private val CS64_OFFSETS = longArrayOf(
        0xB32700D0, 0x88DFF51D, 0x29514038, 0xB328CBDF, 0xD405B4D5, 0x26E55F3C,
        0x607801C6, 0x82B2C1FB, 0xFA51A3DA, 0x207CC464, 0x3C3C74F3, 0xD2D14B61,
        0xBB04A2C1, 0xC5626167,
    )
    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJUSTMENT0 = 0xF2F90B1AL
    private const val CS64_ADJUSTMENT1 = 0x0B1A0000L

    /** The token for the five-minute window [nowMs] falls in. */
    fun secMsGec(nowMs: Long = System.currentTimeMillis()): String {
        var ticks = nowMs / 1000.0 + WIN_EPOCH
        ticks -= ticks % 300.0
        val hashed = "${(ticks * 10_000_000).toLong()}$SALT".toByteArray(Charsets.US_ASCII)
        val digest = sha256Digest(hashed)
        val (a, b) = cs64Digest(hashed, digest)
        return "${littleEndianHex(a)}${littleEndianHex(b)}-${bigEndianHex(digest)}"
    }

    private fun rol16(value: Long): Long =
        (((value and MASK) shl 16) or ((value and MASK) ushr 16)) and MASK

    private fun sigma0(v: Long): Long =
        ((v ushr 7) xor (v shl 25) xor (v ushr 18) xor (v shl 14) xor (v ushr 3)) and MASK

    private fun sigma1(v: Long): Long =
        ((v ushr 17) xor (v shl 15) xor (v ushr 19) xor (v shl 13) xor (v ushr 10)) and MASK

    private fun expandSchedule(words: LongArray, first: Int = 16) {
        for (i in first until 64) {
            val x = words[i - 2]
            val y = words[i - 15]
            val s1 = (x ushr 17) xor (x shl 15) xor (x ushr 19) xor (x shl 13) xor (x ushr 10)
            val s0 = (y ushr 7) xor (y shl 25) xor (y ushr 18) xor (y shl 14) xor (y ushr 3)
            words[i] = (s1 + words[i - 7] + s0 + words[i - 16]) and MASK
        }
    }

    private fun rounds(state: LongArray, words: LongArray, firstRound: Int = 0): LongArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        val constants = if (firstRound == 14) BLOCK else ROUND
        val aligned = minOf(64, ((firstRound + 7) / 8) * 8)
        var index = firstRound
        while (index < aligned) {
            val rotE = e * 0x100000001L
            val rotA = a * 0x100000001L
            val t1 = h + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (g xor (e and (f xor g))) + constants[index] + words[index]
            val t2 = ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((a and b) or (c and (a or b)))
            h = g
            g = f
            f = e
            e = (d + t1) and MASK
            d = c
            c = b
            b = a
            a = (t1 + t2) and MASK
            index++
        }
        while (index < 64) {
            var rotE = e * 0x100000001L
            var rotA = a * 0x100000001L
            var t1 = h + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (g xor (e and (f xor g))) + constants[index] + words[index]
            d = (d + t1) and MASK
            h = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((a and b) or (c and (a or b)))) and MASK

            rotE = d * 0x100000001L
            rotA = h * 0x100000001L
            t1 = g + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (f xor (d and (e xor f))) + constants[index + 1] + words[index + 1]
            c = (c + t1) and MASK
            g = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((h and a) or (b and (h or a)))) and MASK

            rotE = c * 0x100000001L
            rotA = g * 0x100000001L
            t1 = f + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (e xor (c and (d xor e))) + constants[index + 2] + words[index + 2]
            b = (b + t1) and MASK
            f = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((g and h) or (a and (g or h)))) and MASK

            rotE = b * 0x100000001L
            rotA = f * 0x100000001L
            t1 = e + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (d xor (b and (c xor d))) + constants[index + 3] + words[index + 3]
            a = (a + t1) and MASK
            e = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((f and g) or (h and (f or g)))) and MASK

            rotE = a * 0x100000001L
            rotA = e * 0x100000001L
            t1 = d + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (c xor (a and (b xor c))) + constants[index + 4] + words[index + 4]
            h = (h + t1) and MASK
            d = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((e and f) or (g and (e or f)))) and MASK

            rotE = h * 0x100000001L
            rotA = d * 0x100000001L
            t1 = c + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (b xor (h and (a xor b))) + constants[index + 5] + words[index + 5]
            g = (g + t1) and MASK
            c = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((d and e) or (f and (d or e)))) and MASK

            rotE = g * 0x100000001L
            rotA = c * 0x100000001L
            t1 = b + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (a xor (g and (h xor a))) + constants[index + 6] + words[index + 6]
            f = (f + t1) and MASK
            b = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((c and d) or (e and (c or d)))) and MASK

            rotE = f * 0x100000001L
            rotA = b * 0x100000001L
            t1 = a + ((rotE ushr 6) xor (rotE ushr 11) xor (rotE ushr 25)) +
                (h xor (f and (g xor h))) + constants[index + 7] + words[index + 7]
            e = (e + t1) and MASK
            a = (t1 + ((rotA ushr 2) xor (rotA ushr 13) xor (rotA ushr 22)) +
                ((b and c) or (d and (b or c)))) and MASK
            index += 8
        }
        return longArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun sha256Init(first: ByteArray): LongArray {
        val words = LongArray(64)
        words[14] = be3(first, 0)
        words[15] = be4(first, 3)
        for (index in 16 until 30) {
            var value = SCHEDULE[index - 16]
            if (index - 2 >= 14) {
                value += if (index == 16) sigma1(words[index - 2]) xor SIGMA1_ADJUSTMENT
                else sigma1(words[index - 2])
            }
            if (index - 7 >= 14) value += words[index - 7]
            if (index - 15 >= 14) {
                value += if (index == 29) sigma0(words[index - 15]) xor SIGMA0_ADJUSTMENT
                else sigma0(words[index - 15])
            }
            words[index] = value and MASK
        }
        words[30] = (sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
            ADJUSTMENT - ROUND[14]) and MASK
        expandSchedule(words, 31)
        val working = rounds(STATE, words, 14)
        return LongArray(8) { (INITIAL[it] + working[it]) and MASK }
    }

    private fun sha256Digest(data: ByteArray): ByteArray {
        require(data.size >= 7)
        val length = 57 + data.size
        val padCount = (55 - length).mod(64)
        val padded = ByteArray(data.size - 7 + 1 + padCount + 8)
        System.arraycopy(data, 7, padded, 0, data.size - 7)
        padded[data.size - 7] = 0x80.toByte()
        var pos = padded.size - 8
        var bits = length.toLong() * 8
        for (i in 7 downTo 0) {
            padded[pos + i] = (bits and 0xFF).toByte()
            bits = bits ushr 8
        }
        var state = sha256Init(data.copyOfRange(0, 7))
        var offset = 0
        while (offset < padded.size) {
            val words = LongArray(64)
            for (i in 0 until 16) words[i] = be4(padded, offset + i * 4)
            expandSchedule(words)
            val working = rounds(state, words)
            state = LongArray(8) { (state[it] + working[it]) and MASK }
            offset += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            val v = state[i]
            out[i * 4] = (v ushr 24).toByte()
            out[i * 4 + 1] = (v ushr 16).toByte()
            out[i * 4 + 2] = (v ushr 8).toByte()
            out[i * 4 + 3] = v.toByte()
        }
        return out
    }

    private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<Long, Long> {
        var keyA = le4(digest, 0)
        var keyB = le4(digest, 4)
        keyA = keyA or 1
        keyB = keyB or 1
        val factors = longArrayOf((keyA * CS64_FACTOR) and MASK, (keyB * CS64_FACTOR) and MASK)
        val terms = ArrayList<Long>()
        val offsets = ArrayList<Long>()
        for (i in CS64_COEFFICIENTS.indices) {
            terms.add((CS64_COEFFICIENTS[i] * factors[i % 2]) and MASK)
            offsets.add(CS64_OFFSETS[i])
        }
        val padded = ByteArray((data.size + 1 + 3) / 4 * 4)
        System.arraycopy(data, 0, padded, 1, data.size)
        var index = 0
        var wordOffset = 0
        while (wordOffset < padded.size) {
            val word = le4(padded, wordOffset)
            var term = word * if (index % 2 == 0) keyA else keyB
            var offset = rol16(word) * if (index % 2 == 0) 0xEF0569FBL else 0xC31713DBL
            if (index == 0) {
                term += CS64_ADJUSTMENT0 * factors[0]
                offset += CS64_ADJUSTMENT1
            }
            terms.add(term and MASK)
            offsets.add(offset and MASK)
            index++
            wordOffset += 4
        }
        if (index % 2 == 1) {
            terms.add(0L)
            offsets.add(0L)
        }
        var swapAcc = 0L
        var swapLast = 0L
        var state = 0L
        var acc = 0L
        var i = 0
        while (i < terms.size) {
            val x = terms[i]
            val y = terms[i + 1]
            var t = rol16((offsets[i] + x) and MASK)
            var q = (t * 0x76F50F34L) and MASK
            swapAcc += (rol16(q) * 0xC3EFEA97L + q) and MASK
            t = rol16((offsets[i + 1] + y) and MASK)
            q = (t * 0x1881CE3CL) and MASK
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and MASK
            swapAcc = (swapAcc + swapLast) and MASK

            state = (state * keyA + x) and MASK
            state = (rol16(state) * 0xCF98B111L) and MASK
            state = (rol16(state) * 0x87085B9FL) and MASK
            state = (rol16(state) * 0x12CEB96DL) and MASK
            state = (rol16(state) * 0x257E1D83L) and MASK
            acc += state
            t = (state * keyB + y) and MASK
            t = (rol16(t) * 0xA27416F5L) and MASK
            t = (rol16(t) * 0xD38396FFL) and MASK
            state = (rol16((rol16(t) * 0x7C932B89L) and MASK) * 0xBFA49F69L) and MASK
            acc = (acc + state) and MASK
            i += 2
        }
        return Pair(swapLast xor state, (swapAcc xor acc) and MASK)
    }

    private fun be3(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 16) or
            ((b[at + 1].toLong() and 0xFF) shl 8) or (b[at + 2].toLong() and 0xFF)

    private fun be4(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    private fun le4(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)

    private fun littleEndianHex(v: Long): String {
        val sb = StringBuilder(8)
        for (i in 0 until 4) sb.append("%02X".format((v ushr (i * 8)) and 0xFF))
        return sb.toString()
    }

    private fun bigEndianHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append("%02X".format(b.toInt() and 0xFF))
        return sb.toString()
    }
}
