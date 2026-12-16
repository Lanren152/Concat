// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Concat contributors

package app.concat.editor.models

import app.concat.editor.api.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SherpaModelsTest {
    private fun info(id: String, downloaded: Boolean): ModelInfo {
        val spec = SherpaModels.find(id)!!
        return ModelInfo(
            id = spec.id,
            label = spec.label,
            blurb = spec.blurb,
            family = "sherpa",
            englishOnly = spec.englishOnly,
            sizeBytes = spec.totalBytes,
            downloaded = downloaded,
        )
    }

    @Test fun registryInvariantsHold() {
        val ids = SherpaModels.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (model in SherpaModels.ALL) {
            assertTrue("${model.id} must declare files", model.files.isNotEmpty())
            assertTrue("${model.id} must have positive size", model.totalBytes > 0L)
            assertTrue("${model.id} must have Chinese label", model.label.isNotBlank())
        }
        assertTrue(SherpaModels.find(SherpaModels.FIRERED2)!!.hasWordTimestamps)
        assertTrue(SherpaModels.find(SherpaModels.SENSEVOICE)!!.hasWordTimestamps)
        assertTrue(SherpaModels.find(SherpaModels.PARAKEET)!!.hasWordTimestamps)
        assertFalse(SherpaModels.find(SherpaModels.QWEN3)!!.hasWordTimestamps)
    }

    @Test fun recommendedModelMatchesDeviceRamTier() {
        assertEquals(SherpaModels.SENSEVOICE, SherpaModels.recommendedIdForRam(4))
        assertEquals(SherpaModels.SENSEVOICE, SherpaModels.recommendedIdForRam(6))
        assertEquals(SherpaModels.FIRERED2, SherpaModels.recommendedIdForRam(8))
        assertEquals(SherpaModels.FIRERED2, SherpaModels.recommendedIdForRam(12))
    }

    @Test fun talkCutPrefersWordTimestampModelsOverQwen3() {
        val installed = listOf(
            info(SherpaModels.QWEN3, downloaded = true),
            info(SherpaModels.SENSEVOICE, downloaded = true),
            info(SherpaModels.FIRERED2, downloaded = false),
        )
        val forTalkCut = SherpaModels.preferredInstalledForRam(12, installed, requireWordTimestamps = true)
        assertEquals(SherpaModels.SENSEVOICE, forTalkCut?.id)

        val withFireRed = listOf(
            info(SherpaModels.QWEN3, downloaded = true),
            info(SherpaModels.SENSEVOICE, downloaded = true),
            info(SherpaModels.FIRERED2, downloaded = true),
        )
        val flagshipPick = SherpaModels.preferredInstalledForRam(12, withFireRed, requireWordTimestamps = true)
        assertEquals(SherpaModels.FIRERED2, flagshipPick?.id)

        val lowRamPick = SherpaModels.preferredInstalledForRam(6, withFireRed, requireWordTimestamps = false)
        assertEquals(SherpaModels.SENSEVOICE, lowRamPick?.id)
    }

    @Test fun lowRamDevicesHideHeavyModelsUnlessAlreadyInstalled() {
        val lowRamFresh = SherpaModels.availableForRam(ramGb = 6).map { it.id }
        assertEquals(listOf(SherpaModels.SENSEVOICE), lowRamFresh)

        val lowRamWithLegacy = SherpaModels.availableForRam(ramGb = 6, installedIds = setOf(SherpaModels.QWEN3)).map { it.id }
        assertEquals(listOf(SherpaModels.SENSEVOICE, SherpaModels.QWEN3), lowRamWithLegacy)

        val flagship = SherpaModels.availableForRam(ramGb = 8).map { it.id }
        assertEquals(4, flagship.size)
        assertTrue(SherpaModels.FIRERED2 in flagship)
        assertTrue(SherpaModels.PARAKEET in flagship)
    }
}
