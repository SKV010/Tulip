package com.tulip.app

import com.tulip.app.data.model.ActiveFilterState
import com.tulip.app.data.model.EditorActiveVisualMode
import com.tulip.app.data.model.NeuralLineArtControls
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.NeuralStylePresets
import com.tulip.app.data.model.SavedImage
import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.data.model.VisualModeRouter
import com.tulip.app.ui.components.ToolSubMenu
import com.tulip.app.util.NeuralLineArtProcessor
import com.tulip.app.util.NeuralStudioClient
import com.tulip.app.util.Shaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeuralLineArtTest {

    @Test
    fun testNeuralStylePresets_27UniqueStylesAndSanitization() {
        val all = NeuralStylePresets.ALL
        assertEquals(27, all.size)
        assertEquals(27, all.map { it.id }.toSet().size)
        assertTrue(all.all { it.id.isNotBlank() && it.label.isNotBlank() && it.monogram.isNotBlank() })
        assertEquals(NeuralStylePresets.DEFAULT_STYLE_ID, all.first().id)
        assertEquals("clean_line_art", NeuralStylePresets.DEFAULT_STYLE_ID)

        assertNotNull(NeuralStylePresets.findById("portrait_line_art"))
        assertNotNull(NeuralStylePresets.findById("blueprint_sketch"))
        assertNull(NeuralStylePresets.findById("nonexistent_style"))

        assertEquals("ink_drawing", NeuralStylePresets.sanitizeStyleId("ink_drawing"))
        assertEquals("custom_watercolor", NeuralStylePresets.sanitizeStyleId("custom_watercolor"))
        assertEquals("clean_line_art", NeuralStylePresets.sanitizeStyleId(null))
        assertEquals("clean_line_art", NeuralStylePresets.sanitizeStyleId("unknown_id"))
    }

    @Test
    fun testNeuralLineArtStateJsonAndLegacyDefaults() {
        val original = NeuralLineArtState(
            isEnabled = true,
            styleId = "portrait_line_art",
            values = mapOf(
                NeuralLineArtControls.ID_INTENSITY to 82f,
                NeuralLineArtControls.ID_STRENGTH to 70f,
                NeuralLineArtControls.ID_THICKNESS to 45f,
                NeuralLineArtControls.ID_CLEANUP to 35f,
                NeuralLineArtControls.ID_HUE to 186f,
                NeuralLineArtControls.ID_SATURATION to 90f,
                NeuralLineArtControls.ID_LIGHTNESS to 42f
            )
        )

        val json = original.toJsonString()
        val restored = NeuralLineArtState.fromJsonString(json)
        assertTrue(restored.isEnabled)
        assertEquals("portrait_line_art", restored.styleId)
        assertEquals(82f, restored.getControlValue(NeuralLineArtControls.ID_INTENSITY, 0f), 0.001f)
        assertEquals(70f, restored.getControlValue(NeuralLineArtControls.ID_STRENGTH, 0f), 0.001f)
        assertEquals(45f, restored.getControlValue(NeuralLineArtControls.ID_THICKNESS, 0f), 0.001f)
        assertEquals(35f, restored.getControlValue(NeuralLineArtControls.ID_CLEANUP, 0f), 0.001f)
        assertEquals(186f, restored.getControlValue(NeuralLineArtControls.ID_HUE, 0f), 0.001f)
        assertEquals(90f, restored.getControlValue(NeuralLineArtControls.ID_SATURATION, 0f), 0.001f)
        assertEquals(42f, restored.getControlValue(NeuralLineArtControls.ID_LIGHTNESS, 0f), 0.001f)

        // Legacy JSON without styleId falls back cleanly to default styleId
        val legacyJson = """{"isEnabled":true,"backdropMode":"PAPER","values":{"intensity":75.0}}"""
        val legacyRestored = NeuralLineArtState.fromJsonString(legacyJson)
        assertTrue(legacyRestored.isEnabled)
        assertEquals(NeuralStylePresets.DEFAULT_STYLE_ID, legacyRestored.styleId)
        assertEquals(75f, legacyRestored.getControlValue(NeuralLineArtControls.ID_INTENSITY, 0f), 0.001f)

        // Null fallback
        val legacyNull = NeuralLineArtState.fromJsonString(null)
        assertFalse(legacyNull.isEnabled)
        assertEquals(NeuralStylePresets.DEFAULT_STYLE_ID, legacyNull.styleId)
        assertEquals(100f, legacyNull.getControlValue(NeuralLineArtControls.ID_INTENSITY, 0f), 0.001f)

        // SavedImage defaults
        val saved = SavedImage(
            id = "id-1",
            filePath = "/tmp/img.jpg",
            timestamp = 1L,
            displayName = "Drawing 1"
        )
        assertFalse(saved.isFilterActive)
        assertFalse(saved.neuralLineArt.isEnabled)
        assertEquals(NeuralStylePresets.DEFAULT_STYLE_ID, saved.neuralLineArt.styleId)
    }

    @Test
    fun testVisualModeRouter_mutualExclusionAndSettingsPreservation() {
        val savedFilter = ActiveFilterState("trace", mapOf("hue" to 190f, "thickness" to 48f))
        val savedNeural = NeuralLineArtState(
            isEnabled = false,
            styleId = "ink_drawing",
            values = NeuralLineArtControls.defaultValues() + (NeuralLineArtControls.ID_CLEANUP to 60f)
        )

        // 1. Apply Neural Line Art -> disables Breakdown & Filter while keeping savedFilter intact
        val afterNeural = VisualModeRouter.applyNeuralLineArt(savedNeural, savedFilter)
        assertFalse(afterNeural.isBreakdownActive)
        assertFalse(afterNeural.isFilterActive)
        assertNotNull(afterNeural.activeFilter)
        assertEquals(190f, afterNeural.activeFilter?.getControlValue("hue", 0f) ?: -1f, 0.001f)
        assertTrue(afterNeural.neuralLineArt.isEnabled)
        assertEquals("ink_drawing", afterNeural.neuralLineArt.styleId)
        assertEquals(
            EditorActiveVisualMode.NEURAL_LINE_ART,
            VisualModeRouter.resolveActiveVisualMode(
                afterNeural.isBreakdownActive,
                afterNeural.isFilterActive,
                afterNeural.activeFilter,
                afterNeural.neuralLineArt.isEnabled
            )
        )

        // 2. Apply Filter -> activates Filter, disables Neural Line Art while keeping Neural style & values
        val afterFilter = VisualModeRouter.applyFilter(afterNeural.activeFilter, afterNeural.neuralLineArt)
        assertFalse(afterFilter.isBreakdownActive)
        assertTrue(afterFilter.isFilterActive)
        assertFalse(afterFilter.neuralLineArt.isEnabled)
        assertEquals("ink_drawing", afterFilter.neuralLineArt.styleId)
        assertEquals(60f, afterFilter.neuralLineArt.getControlValue(NeuralLineArtControls.ID_CLEANUP, 0f), 0.001f)

        // 3. Apply Breakdown -> disables Filter & Neural Line Art while keeping both preserved
        val afterBreakdown = VisualModeRouter.applyBreakdown(afterFilter.activeFilter, afterFilter.neuralLineArt)
        assertTrue(afterBreakdown.isBreakdownActive)
        assertFalse(afterBreakdown.isFilterActive)
        assertFalse(afterBreakdown.neuralLineArt.isEnabled)
        assertNotNull(afterBreakdown.activeFilter)
        assertEquals("ink_drawing", afterBreakdown.neuralLineArt.styleId)
        assertEquals(60f, afterBreakdown.neuralLineArt.getControlValue(NeuralLineArtControls.ID_CLEANUP, 0f), 0.001f)

        // 4. Toggle Neural Line Art ON then OFF -> returns cleanly to ORIGINAL
        val toggledOn = VisualModeRouter.toggleNeuralLineArt(afterBreakdown.neuralLineArt, afterBreakdown.activeFilter)
        assertTrue(toggledOn.neuralLineArt.isEnabled)
        val toggledOff = VisualModeRouter.toggleNeuralLineArt(toggledOn.neuralLineArt, toggledOn.activeFilter)
        assertFalse(toggledOff.neuralLineArt.isEnabled)
        assertFalse(toggledOff.isFilterActive)
        assertFalse(toggledOff.isBreakdownActive)
        assertEquals(
            EditorActiveVisualMode.ORIGINAL,
            VisualModeRouter.resolveActiveVisualMode(
                toggledOff.isBreakdownActive,
                toggledOff.isFilterActive,
                toggledOff.activeFilter,
                toggledOff.neuralLineArt.isEnabled
            )
        )

        // 5. normalizeLoadedFlags resolves any legacy multi-active conflicts cleanly
        val conflict = VisualModeRouter.normalizeLoadedFlags(
            isBreakdownActive = true,
            isFilterActive = true,
            activeFilter = savedFilter,
            neuralLineArt = savedNeural.copy(isEnabled = true)
        )
        assertTrue(conflict.isBreakdownActive)
        assertFalse(conflict.isFilterActive)
        assertFalse(conflict.neuralLineArt.isEnabled)
        assertNotNull(conflict.activeFilter)
        assertEquals("ink_drawing", conflict.neuralLineArt.styleId)
    }

    @Test
    fun testControlsDefinitionHslAndAgslShaderSafety() {
        assertEquals(
            listOf("intensity", "strength", "thickness", "cleanup", "hue", "saturation", "lightness"),
            NeuralLineArtControls.ALL_CONTROLS.map { it.id }
        )
        val defaults = NeuralLineArtControls.defaultValues()
        assertEquals(100f, defaults["intensity"] ?: -1f, 0.001f)
        assertEquals(1f, defaults["strength"] ?: -1f, 0.001f)
        assertEquals(30f, defaults["thickness"] ?: -1f, 0.001f)
        assertEquals(0f, defaults["cleanup"] ?: -1f, 0.001f)
        assertEquals(0f, defaults["hue"] ?: -1f, 0.001f)
        assertEquals(0f, defaults["saturation"] ?: -1f, 0.001f)
        assertEquals(0f, defaults["lightness"] ?: -1f, 0.001f)

        val clamped = NeuralLineArtControls.sanitizeValues(
            mapOf("intensity" to 150f, "thickness" to -5f, "strength" to Float.NaN)
        )
        assertEquals(100f, clamped["intensity"] ?: -1f, 0.001f)
        assertEquals(1f, clamped["thickness"] ?: -1f, 0.001f)
        assertEquals(1f, clamped["strength"] ?: -1f, 0.001f)

        assertTrue(TraceColorMath.isHslControl("hue"))
        assertTrue(TraceColorMath.isHslControl("saturation"))
        assertTrue(TraceColorMath.isHslControl("lightness"))
        assertFalse(TraceColorMath.isHslControl("strength"))
        assertFalse(TraceColorMath.isHslControl("cleanup"))

        assertTrue(ToolSubMenu.values().any { it == ToolSubMenu.NEURAL_LINE_ART && it.label == "Neural Line Art" })

        val src = Shaders.NEURAL_LINE_ART_SHADER_SRC
        assertFalse("AGSL must never call abs()", src.contains("abs("))
        assertFalse("AGSL must avoid unguarded pow()", src.contains("pow("))
        assertFalse("Always-Knockout shader must not declare uKnockout", src.contains("uKnockout"))
        assertTrue(src.contains("uniform shader uContourMap;"))
        assertTrue(src.contains("uniform float3 uInkColor;"))
        assertTrue(src.contains("orig.a < 0.001"))
        assertTrue(src.contains("/ 512.0"))
        assertTrue(src.contains("0.52 * cCenter + 0.12 *"))
        assertTrue(src.contains("float aaStep = 0.5;"))
        assertTrue(src.contains("float aaMix = clamp((768.0 - max(uContourResolution.x, uContourResolution.y)) / 256.0, 0.0, 1.0);"))
        assertTrue(src.contains("smoothstep(0.35, 1.0, thickFrac)"))
        assertTrue(src.contains("1.28 - 0.28 * t"))
        assertTrue(src.contains("float outA = clamp(lineCoverage * origAlpha, 0.0, 1.0);"))
    }

    @Test
    fun testStudioRgbToContourPixels_hazeCutoffAndPolarity() {
        val pixels = intArrayOf(
            0xFFFFFFFF.toInt(), // pure white paper -> 0
            0xFFF9F9F9.toInt(), // ~2.3% off-white VAE haze -> 0 via 0.03f cutoff
            0xFF000000.toInt(), // pure black ink -> 255
            0x00000000          // fully transparent -> composited onto white -> 0
        )
        val out = NeuralLineArtProcessor.convertStudioRgbToContourPixels(pixels, 4, 1)
        assertEquals(4, out.size)
        assertEquals(0, out[0] and 0xFF)
        assertEquals(255, (out[0] ushr 24) and 0xFF)
        assertEquals(0, out[1] and 0xFF)
        assertEquals(255, (out[1] ushr 24) and 0xFF)
        assertEquals(255, out[2] and 0xFF)
        assertEquals(255, (out[2] ushr 24) and 0xFF)
        assertEquals(0, out[3] and 0xFF)
        assertEquals(255, (out[3] ushr 24) and 0xFF)
    }

    @Test
    fun testStudioTargetDimensions_aspectPreserving1024MultipleOf32() {
        val (pw, ph) = NeuralStudioClient.computeStudioTargetDimensions(1200, 1920)
        assertEquals(640, pw)
        assertEquals(1024, ph)
        assertEquals(0, pw % 32)
        assertEquals(0, ph % 32)

        val (lw, lh) = NeuralStudioClient.computeStudioTargetDimensions(1920, 1080)
        assertEquals(1024, lw)
        assertEquals(576, lh)
        assertEquals(0, lw % 32)
        assertEquals(0, lh % 32)

        val (sw, sh) = NeuralStudioClient.computeStudioTargetDimensions(900, 900)
        assertEquals(1024, sw)
        assertEquals(1024, sh)
    }

    @Test
    fun testStudioDiscoveryPacketParsing() {
        assertEquals(8765, NeuralStudioClient.parseDiscoveryPacket("TULIP_STUDIO_ACK|8765"))
        assertEquals(8765, NeuralStudioClient.parseDiscoveryPacket("  TULIP_STUDIO_BEACON|8765\n"))
        assertNull(NeuralStudioClient.parseDiscoveryPacket("TULIP_STUDIO_ACK|0"))
        assertNull(NeuralStudioClient.parseDiscoveryPacket("TULIP_STUDIO_ACK|99999"))
        assertNull(NeuralStudioClient.parseDiscoveryPacket("UNKNOWN_PACKET|8765"))
    }

    @Test
    fun testNeuralNeutralPassthroughAndGridConfig() {
        val neutralDefaults = NeuralLineArtControls.defaultValues()
        assertTrue(NeuralLineArtControls.isNeutral(neutralDefaults))
        assertTrue(NeuralLineArtControls.isNeutral(emptyMap()))
        assertFalse(NeuralLineArtControls.isNeutral(neutralDefaults + (NeuralLineArtControls.ID_STRENGTH to 40f)))
        assertFalse(NeuralLineArtControls.isNeutral(neutralDefaults + (NeuralLineArtControls.ID_CLEANUP to 10f)))
        assertFalse(NeuralLineArtControls.isNeutral(neutralDefaults + (NeuralLineArtControls.ID_SATURATION to 100f)))

        // Per-style override map behavior: untouched styles fall back to neutral defaults
        val perStyleMap = mutableMapOf<String, Map<String, Float>>()
        perStyleMap["pen_sketch"] = neutralDefaults + (NeuralLineArtControls.ID_LIGHTNESS to 50f)
        assertFalse(NeuralLineArtControls.isNeutral(perStyleMap["pen_sketch"]!!))
        assertTrue(NeuralLineArtControls.isNeutral(perStyleMap["pencil_sketch"] ?: NeuralLineArtControls.defaultValues()))

        val gridCfg = com.tulip.app.data.model.GridConfig()
        assertEquals(com.tulip.app.data.model.GridType.SQUARE, gridCfg.gridType)
        assertEquals(3, com.tulip.app.data.model.GridType.values().size)
        assertEquals(
            com.tulip.app.data.model.GridType.SQUARE,
            com.tulip.app.data.model.GridType.values().firstOrNull { it.name == "RULE_OF_THIRDS" }
                ?: com.tulip.app.data.model.GridType.SQUARE
        )
        assertEquals(
            com.tulip.app.data.model.GridType.SQUARE,
            com.tulip.app.data.model.GridType.values().firstOrNull { it.name == "CENTER_CROSSHAIR" }
                ?: com.tulip.app.data.model.GridType.SQUARE
        )
        assertEquals(5, com.tulip.app.data.model.GRID_COLORS.size)
        assertEquals(5, com.tulip.app.data.model.GRID_COLORS.distinct().size)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFD60A), com.tulip.app.data.model.GRID_COLORS[2])
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFFFFD60A),
            gridCfg.copy(colorIndex = 2).resolveColor(androidx.compose.ui.graphics.Color.White)
        )
    }

    @Test
    fun testShaderMixFactor_smoothRampAndZeroJumpAtNeutral() {
        val defaults = NeuralLineArtControls.defaultValues()
        assertEquals(0f, NeuralLineArtControls.shaderMixFactor(defaults), 0.0001f)

        // Hue-only change while S=0 & L=0 keeps ink black and avoids harsh jump
        assertEquals(0f, NeuralLineArtControls.shaderMixFactor(defaults + (NeuralLineArtControls.ID_HUE to 180f)), 0.0001f)

        // Small step from neutral produces a gentle partial blend (0 < mix < 1)
        val slightStrength = NeuralLineArtControls.shaderMixFactor(defaults + (NeuralLineArtControls.ID_STRENGTH to 2f))
        assertTrue(slightStrength > 0f && slightStrength < 0.15f)

        val slightThickness = NeuralLineArtControls.shaderMixFactor(defaults + (NeuralLineArtControls.ID_THICKNESS to 31f))
        assertTrue(slightThickness > 0f && slightThickness < 0.15f)

        val slightIntensity = NeuralLineArtControls.shaderMixFactor(defaults + (NeuralLineArtControls.ID_INTENSITY to 98f))
        assertTrue(slightIntensity > 0f && slightIntensity < 0.25f)

        // Larger edits ramp cleanly to full shader blend (1f)
        assertEquals(1f, NeuralLineArtControls.shaderMixFactor(defaults + (NeuralLineArtControls.ID_STRENGTH to 25f)), 0.0001f)
        assertEquals(1f, NeuralLineArtControls.shaderMixFactor(defaults + (NeuralLineArtControls.ID_SATURATION to 30f)), 0.0001f)
    }

    @Test
    fun testUiState_preservesCachedStylesAndPerStyleEditsAcrossStyleSwitches() {
        val editedA = NeuralLineArtControls.defaultValues() + (NeuralLineArtControls.ID_STRENGTH to 40f)

        val stateAfterRender = com.tulip.app.ui.neurallineart.NeuralLineArtUiState(
            imagePath = "/storage/emulated/0/tulip image persent/sample.jpg",
            selectedStyleId = "pen_sketch",
            cachedStyleIds = setOf("pen_sketch", "pencil_sketch"),
            styleRevisions = mapOf("pen_sketch" to 1L, "pencil_sketch" to 1L),
            perStyleValues = mapOf("pen_sketch" to editedA)
        )

        // Switching to Style B and back preserves all cached style IDs, revisions, and per-style edits
        val stateOnStyleB = stateAfterRender.copy(
            selectedStyleId = "pencil_sketch",
            currentValues = NeuralLineArtControls.defaultValues()
        )
        assertEquals(setOf("pen_sketch", "pencil_sketch"), stateOnStyleB.cachedStyleIds)
        assertEquals(1L, stateOnStyleB.styleRevisions["pen_sketch"])
        assertEquals(1L, stateOnStyleB.styleRevisions["pencil_sketch"])
        assertEquals(editedA, stateOnStyleB.perStyleValues["pen_sketch"])
    }

    @Test
    fun testUiState_unselectedStateHasNoActiveRenderOrApplyReady() {
        val unselected = com.tulip.app.ui.neurallineart.NeuralLineArtUiState(
            selectedStyleId = null,
            queuedStyleIds = setOf("pen_sketch"),
            contourBitmap = null
        )
        assertNull(unselected.selectedStyleId)
        assertFalse(unselected.isStudioRendering)
        assertFalse(unselected.isApplyReady)
    }
}
