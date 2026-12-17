// SPDX-License-Identifier: AGPL-3.0-or-later
package app.concat.editor.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoCanvasSizeTest {

    @Test
    fun commonRatiosSnapToStandard1080p() {
        assertEquals(1080 to 1920, autoCanvasSize(1080, 1920))
        assertEquals(1080 to 1920, autoCanvasSize(2160, 3840))
        assertEquals(1920 to 1080, autoCanvasSize(3840, 2160))
        assertEquals(1920 to 1080, autoCanvasSize(1280, 720))
        assertEquals(1080 to 1080, autoCanvasSize(1440, 1440))
        assertEquals(1080 to 1440, autoCanvasSize(900, 1200))
        assertEquals(1440 to 1080, autoCanvasSize(1600, 1200))
    }

    @Test
    fun nonStandardRatiosPreserveAspectWithEvenCap() {
        assertEquals(1920 to 810, autoCanvasSize(2560, 1080))
        assertEquals(864 to 1920, autoCanvasSize(1080, 2400))
        assertEquals(1080 to 1350, autoCanvasSize(1080, 1350))
    }

    @Test
    fun invalidSizesReturnNull() {
        assertNull(autoCanvasSize(0, 1080))
        assertNull(autoCanvasSize(1080, 0))
        assertNull(autoCanvasSize(-10, 100))
    }
}
