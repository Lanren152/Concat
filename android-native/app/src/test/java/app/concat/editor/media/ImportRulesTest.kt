package app.concat.editor.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportRulesTest {
    private val big = 250L * 1024 * 1024

    @Test fun aLarge1080pFileIsNotReEncoded() {
        assertFalse(ImportRules.needsCompress(big, 1920, 1080))
        assertFalse(ImportRules.needsCompress(big, 1080, 1920))
    }

    @Test fun aLarge4kFileIsReEncoded() {
        assertTrue(ImportRules.needsCompress(big, 3840, 2160))
        assertTrue(ImportRules.needsCompress(big, 2160, 3840))
        assertTrue(ImportRules.needsCompress(big, 2560, 1440))
    }

    @Test fun aSmall4kFileIsLeftAlone() {
        assertFalse(ImportRules.needsCompress(50L * 1024 * 1024, 3840, 2160))
    }

    @Test fun aFileJustOverTheLineCounts() {
        assertTrue(ImportRules.needsCompress(ImportRules.OVER_BYTES + 1, 3840, 2160))
        assertFalse(ImportRules.needsCompress(ImportRules.OVER_BYTES, 3840, 2160))
    }

    @Test fun anUnknownSizeIsLeftAlone() {
        assertFalse(ImportRules.needsCompress(big, 0, 0))
    }

    @Test fun rotationSwapsTheShownSize() {
        assertEquals(1080 to 1920, ImportRules.shownSize(1920, 1080, 90))
        assertEquals(1080 to 1920, ImportRules.shownSize(1920, 1080, 270))
        assertEquals(1920 to 1080, ImportRules.shownSize(1920, 1080, 0))
    }

    @Test fun theTargetSizeKeepsTheShapeAndEvenSides() {
        assertEquals(1920 to 1080, ImportRules.targetSize(3840, 2160))
        assertEquals(1080 to 1920, ImportRules.targetSize(2160, 3840))
        assertEquals(1080 to 1080, ImportRules.targetSize(4000, 4000))
        assertEquals(1916 to 1080, ImportRules.targetSize(3841, 2163))
        assertEquals(1080 to 1916, ImportRules.targetSize(2163, 3841))
        assertEquals(1918 to 1080, ImportRules.targetSize(3841, 2161))
    }
}
