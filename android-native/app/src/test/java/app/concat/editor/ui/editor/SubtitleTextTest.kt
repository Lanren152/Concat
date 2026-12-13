// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTextTest {
    @Test
    fun vttToSrtSkipsHeaderNotesAndSettings() {
        val vtt = """
            WEBVTT - demo
            Kind: captions
            Language: zh

            NOTE this is a comment
            second line

            STYLE
            ::cue { color: yellow }

            intro
            00:01.000 --> 00:04.000 align:middle line:90%
            Hello <v Roger>world</v> &amp; friends

            00:00:05.500 --> 00:00:07.000
            <c.yellow>Second</c>
        """.trimIndent()
        val srt = SubtitleText.vttToSrt(vtt)
        assertEquals(
            """
            1
            00:00:01,000 --> 00:00:04,000
            Hello world & friends

            2
            00:00:05,500 --> 00:00:07,000
            Second

            """.trimIndent() + "\n",
            srt,
        )
    }

    @Test
    fun srtToVttDropsNumbersAndUsesDots() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            Hello

            2
            00:00:05,500 --> 00:00:07,000
            Second
        """.trimIndent()
        val vtt = SubtitleText.srtToVtt(srt)
        assertEquals(
            """
            WEBVTT

            00:00:01.000 --> 00:00:04.000
            Hello

            00:00:05.500 --> 00:00:07.000
            Second

            """.trimIndent() + "\n",
            vtt,
        )
    }

    @Test
    fun vttRoundTripKeepsCues() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:02.250
            One

            00:00:03.000 --> 00:00:04.000
            Two
        """.trimIndent()
        val back = SubtitleText.srtToVtt(SubtitleText.vttToSrt(vtt))
        assertTrue(back.startsWith("WEBVTT\n\n"))
        assertTrue(back.contains("00:00:01.000 --> 00:00:02.250\nOne"))
        assertTrue(back.contains("00:00:03.000 --> 00:00:04.000\nTwo"))
    }

    @Test
    fun vttWithBomStillReads() {
        val vtt = "\uFEFFWEBVTT\n\n00:01.000 --> 00:02.000\nHi"
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nHi\n\n", SubtitleText.vttToSrt(vtt))
    }
}
