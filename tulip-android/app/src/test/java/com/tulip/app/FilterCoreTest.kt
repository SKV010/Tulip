package com.tulip.app

import com.tulip.app.data.model.ActiveFilterState
import com.tulip.app.data.model.FilterRegistry
import com.tulip.app.data.model.SavedImage
import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.data.repository.SavedImageRepository
import com.tulip.app.util.FilterLogic
import com.tulip.app.util.VisitFilterMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilterCoreTest {

    // 1. Control definitions and clamping
    @Test
    fun testControlDefinitionsAndClamping() {
        val sketch = FilterRegistry.SKETCH_DESCRIPTOR
        assertEquals("sketch", sketch.id)
        assertEquals("Sketch", sketch.name)
        assertEquals(6, sketch.controls.size)

        assertEquals(
            listOf("intensity", "thickness", "detail", "darkness", "shading", "smoothness"),
            sketch.controls.map { it.id }
        )

        val expectedDefaults = mapOf(
            "intensity" to 100f,
            "thickness" to 30f,
            "detail" to 55f,
            "darkness" to 60f,
            "shading" to 35f,
            "smoothness" to 30f
        )
        for (def in sketch.controls) {
            assertEquals(expectedDefaults[def.id]!!, def.default, 0.001f)
            assertFalse(def.displayFormat(def.min).isBlank())
            assertFalse(def.displayFormat(def.max).isBlank())
        }

        val intensityDef = sketch.controls[0]
        assertEquals(0f, intensityDef.min, 0.001f)
        assertEquals(100f, intensityDef.max, 0.001f)
        assertEquals("100%", intensityDef.displayFormat(100f))

        val thicknessDef = sketch.controls[1]
        assertEquals(1f, thicknessDef.min, 0.001f)
        assertEquals(100f, thicknessDef.max, 0.001f)

        val shadingDef = sketch.controls[4]
        assertEquals(0f, shadingDef.min, 0.001f)
        assertEquals(100f, shadingDef.max, 0.001f)
        assertEquals(35f, shadingDef.default, 0.001f)

        // Clamping tests
        assertEquals(1f, FilterLogic.clampAndSnap(-50f, 1f, 100f, 1f), 0.001f)
        assertEquals(100f, FilterLogic.clampAndSnap(150f, 1f, 100f, 1f), 0.001f)
        assertEquals(35f, FilterLogic.clampAndSnap(34.8f, 1f, 100f, 1f), 0.001f)
        assertEquals(34f, FilterLogic.clampAndSnap(34.2f, 1f, 100f, 1f), 0.001f)
    }

    // 2. Gesture-to-value mapping (drag distance to value)
    @Test
    fun testHorizontalDragDistanceToValueMapping() {
        val previewWidth = 1000f
        val min = 0f
        val max = 100f

        // 75% of preview width = 750px spans 100 units
        val delta750 = FilterLogic.computeHorizontalDragDelta(750f, previewWidth, min, max)
        assertEquals(100f, delta750, 0.001f)

        // Half of 75% = 375px spans 50 units
        val delta375 = FilterLogic.computeHorizontalDragDelta(375f, previewWidth, min, max)
        assertEquals(50f, delta375, 0.001f)

        // Negative drag
        val deltaNeg = FilterLogic.computeHorizontalDragDelta(-375f, previewWidth, min, max)
        assertEquals(-50f, deltaNeg, 0.001f)
    }

    // 3. Vertical drag step distance & no wrapping
    @Test
    fun testVerticalDragSteppingAndNoWrapping() {
        val stepThreshold = 100f
        val maxIndex = 5 // 6 controls: 0..5

        // Step downward
        val (nextIdx, consumed1) = FilterLogic.computeVerticalStep(120f, stepThreshold, 0, maxIndex)
        assertEquals(1, nextIdx)
        assertEquals(100f, consumed1, 0.001f)

        // Step upward
        val (prevIdx, consumed2) = FilterLogic.computeVerticalStep(-150f, stepThreshold, 2, maxIndex)
        assertEquals(1, prevIdx)
        assertEquals(-100f, consumed2, 0.001f)

        // Boundary clamp: cannot wrap below 0
        val (clampMin, _) = FilterLogic.computeVerticalStep(-500f, stepThreshold, 0, maxIndex)
        assertEquals(0, clampMin)

        // Boundary clamp: cannot wrap above maxIndex
        val (clampMax, _) = FilterLogic.computeVerticalStep(500f, stepThreshold, 5, maxIndex)
        assertEquals(5, clampMax)
    }

    // 4. Compare-hold decision logic (hold vs drag with 300ms and slop thresholds)
    @Test
    fun testCompareHoldDecisionLogic() {
        val touchSlop = 16f
        val holdThresholdMs = 300L

        // Initial touch: still within slop, under 300ms -> UNDECIDED
        var mode = FilterLogic.evaluateTouchMode(
            elapsedMs = 100L,
            motionDistancePx = 5f,
            touchSlopPx = touchSlop,
            holdThresholdMs = holdThresholdMs
        )
        assertEquals(FilterLogic.TouchMode.UNDECIDED, mode)

        // Movement past slop before 300ms -> ADJUSTMENT_DRAG
        mode = FilterLogic.evaluateTouchMode(
            elapsedMs = 150L,
            motionDistancePx = 25f,
            touchSlopPx = touchSlop,
            holdThresholdMs = holdThresholdMs
        )
        assertEquals(FilterLogic.TouchMode.ADJUSTMENT_DRAG, mode)

        // Held still within slop for >= 300ms -> COMPARE_HOLD
        mode = FilterLogic.evaluateTouchMode(
            elapsedMs = 320L,
            motionDistancePx = 6f,
            touchSlopPx = touchSlop,
            holdThresholdMs = holdThresholdMs
        )
        assertEquals(FilterLogic.TouchMode.COMPARE_HOLD, mode)

        // Once in COMPARE_HOLD, subsequent large movement remains in COMPARE_HOLD
        val stickyCompare = FilterLogic.evaluateTouchMode(
            elapsedMs = 500L,
            motionDistancePx = 100f,
            touchSlopPx = touchSlop,
            holdThresholdMs = holdThresholdMs,
            currentMode = FilterLogic.TouchMode.COMPARE_HOLD
        )
        assertEquals(FilterLogic.TouchMode.COMPARE_HOLD, stickyCompare)
    }

    // 5. Per-visit value memory & tile switching
    @Test
    fun testVisitMemorySemantics() {
        val initialFilter = ActiveFilterState(
            filterId = "sketch",
            values = mapOf("intensity" to 80f, "thickness" to 45f)
        )
        val memory = VisitFilterMemory(initialFilter)

        assertEquals("sketch", memory.currentFilterId)
        assertEquals(80f, memory.getCurrentValues()["intensity"])
        assertEquals(45f, memory.getCurrentValues()["thickness"])

        // Modify in visit
        memory.updateControl("thickness", 60f)
        assertEquals(60f, memory.getCurrentValues()["thickness"])

        // Switch to Original
        memory.selectFilter(FilterRegistry.ID_ORIGINAL)
        assertNull(memory.currentFilterId)
        assertTrue(memory.getCurrentValues().isEmpty())

        // Switch back to Sketch: restores visit values (thickness = 60, not 45 or default 30)
        memory.selectFilter("sketch")
        assertEquals("sketch", memory.currentFilterId)
        assertEquals(60f, memory.getCurrentValues()["thickness"])

        // Reset active filter
        memory.resetCurrentFilterToDefaults()
        assertEquals(30f, memory.getCurrentValues()["thickness"])
        assertEquals(100f, memory.getCurrentValues()["intensity"])
        assertEquals(55f, memory.getCurrentValues()["detail"])
        assertEquals(60f, memory.getCurrentValues()["darkness"])
        assertEquals(35f, memory.getCurrentValues()["shading"])
        assertEquals(30f, memory.getCurrentValues()["smoothness"])
    }

    // 6. Apply versus Back semantics
    @Test
    fun testApplyVersusBackSemantics() {
        val initialFilter = ActiveFilterState("sketch", mapOf("thickness" to 25f))
        val memory = VisitFilterMemory(initialFilter)

        // User changes thickness to 75
        memory.updateControl("thickness", 75f)

        // On Apply: committed state has thickness = 75
        val committed = memory.getCommittedFilterState()
        assertNotNull(committed)
        assertEquals("sketch", committed?.filterId)
        assertEquals(75f, committed?.getControlValue("thickness", 0f))

        // On Back: discarded state returns initial filter with thickness = 25
        val discarded = memory.getDiscardedFilterState()
        assertNotNull(discarded)
        assertEquals(25f, discarded?.getControlValue("thickness", 0f))
    }

    // 7. Intensity blend math
    @Test
    fun testIntensityBlendMath() {
        val originalRgb = floatArrayOf(1.0f, 0.0f, 0.0f) // Red
        val filteredRgb = floatArrayOf(0.0f, 1.0f, 0.0f) // Green

        // 0% intensity: exactly original
        val at0 = FilterLogic.blendWithIntensity(originalRgb, filteredRgb, 0.0f)
        assertEquals(1.0f, at0[0], 0.0001f)
        assertEquals(0.0f, at0[1], 0.0001f)
        assertEquals(0.0f, at0[2], 0.0001f)

        // 100% intensity: exactly filtered
        val at100 = FilterLogic.blendWithIntensity(originalRgb, filteredRgb, 1.0f)
        assertEquals(0.0f, at100[0], 0.0001f)
        assertEquals(1.0f, at100[1], 0.0001f)
        assertEquals(0.0f, at100[2], 0.0001f)

        // 50% intensity: exactly 50/50 mix
        val at50 = FilterLogic.blendWithIntensity(originalRgb, filteredRgb, 0.5f)
        assertEquals(0.5f, at50[0], 0.0001f)
        assertEquals(0.5f, at50[1], 0.0001f)
        assertEquals(0.0f, at50[2], 0.0001f)
    }

    // 8. Breakdown versus Filter display rule
    @Test
    fun testBreakdownVersusFilterDisplayRule() {
        val activeFilter = ActiveFilterState("sketch", mapOf("thickness" to 30f))

        // Breakdown ON: overlay must NOT show filter
        assertFalse(FilterLogic.shouldDisplayFilter(isBreakdownActive = true, activeFilter = activeFilter))

        // Breakdown OFF with filter: overlay shows filter
        assertTrue(FilterLogic.shouldDisplayFilter(isBreakdownActive = false, activeFilter = activeFilter))

        // Breakdown OFF without filter: overlay shows original
        assertFalse(FilterLogic.shouldDisplayFilter(isBreakdownActive = false, activeFilter = null))
    }

    // 9. Persistence round trip & backward-compatible loading of old drawings
    @Test
    fun testPersistenceRoundTripAndOldDrawingLoading() {
        val originalFilter = ActiveFilterState(
            filterId = "sketch",
            values = mapOf(
                "intensity" to 90f,
                "thickness" to 40f,
                "detail" to 60f,
                "darkness" to 70f,
                "smoothness" to 20f
            )
        )

        // Serialization to JSON string
        val json = originalFilter.toJsonString()
        assertTrue(json.contains("\"filterId\":\"sketch\""))
        assertTrue(json.contains("\"thickness\":40"))

        // Deserialization round-trip
        val restoredFilter = ActiveFilterState.fromJsonString(json)
        assertNotNull(restoredFilter)
        assertEquals("sketch", restoredFilter?.filterId)
        assertEquals(90f, restoredFilter?.getControlValue("intensity", 0f))
        assertEquals(40f, restoredFilter?.getControlValue("thickness", 0f))
        assertEquals(60f, restoredFilter?.getControlValue("detail", 0f))
        assertEquals(70f, restoredFilter?.getControlValue("darkness", 0f))
        assertEquals(20f, restoredFilter?.getControlValue("smoothness", 0f))

        // Backward compatibility: legacy drawings with null / empty / missing filter JSON
        val legacyNull = ActiveFilterState.fromJsonString(null)
        assertNull(legacyNull)

        val legacyEmpty = ActiveFilterState.fromJsonString("")
        assertNull(legacyEmpty)

        val legacyBlankObj = ActiveFilterState.fromJsonString("{}")
        assertNull(legacyBlankObj)

        // Legacy 5-key Sketch JSON missing "shading" defaults cleanly to 35f
        val legacyFiveKeyJson =
            """{"filterId":"sketch","values":{"intensity":85.0,"thickness":42.0,"detail":60.0,"darkness":70.0,"smoothness":25.0}}"""
        val restoredLegacyFive = ActiveFilterState.fromJsonString(legacyFiveKeyJson)
        assertNotNull(restoredLegacyFive)
        assertEquals("sketch", restoredLegacyFive?.filterId)
        assertEquals(85f, restoredLegacyFive?.getControlValue("intensity", 100f))
        assertEquals(42f, restoredLegacyFive?.getControlValue("thickness", 30f))
        assertEquals(60f, restoredLegacyFive?.getControlValue("detail", 55f))
        assertEquals(70f, restoredLegacyFive?.getControlValue("darkness", 60f))
        assertEquals(25f, restoredLegacyFive?.getControlValue("smoothness", 30f))
        assertEquals(35f, restoredLegacyFive?.getControlValue("shading", 35f))
    }

    // 10. Trace v2 descriptor, registry flags, and zero-allocation TraceColorMath HSL conversions
    @Test
    fun testTraceDescriptorAndHslContract() {
        assertEquals(
            listOf("sketch", "trace", "grayscale", "value", "notan", "squint", "invert", "high_contrast", "stencil", "posterise"),
            FilterRegistry.ALL_FILTERS.map { it.id }
        )
        assertTrue(FilterRegistry.requiresGuideMap(FilterRegistry.ID_SKETCH))
        assertTrue(FilterRegistry.requiresGuideMap(FilterRegistry.ID_TRACE))
        assertFalse(FilterRegistry.requiresGuideMap(FilterRegistry.ID_ORIGINAL))
        assertFalse(FilterRegistry.requiresGuideMap(null))

        assertFalse(FilterRegistry.SKETCH_DESCRIPTOR.outputsTransparency)
        val trace = FilterRegistry.TRACE_DESCRIPTOR
        assertEquals("trace", trace.id)
        assertEquals("Trace", trace.name)
        assertTrue(trace.requiresGuideMap)
        assertTrue(trace.outputsTransparency)
        assertEquals(
            listOf("intensity", "hue", "saturation", "lightness", "thickness", "detail", "smoothness"),
            trace.controls.map { it.id }
        )

        val expectedDefaults = mapOf(
            "intensity" to 100f,
            "hue" to 0f,
            "saturation" to 100f,
            "lightness" to 54f,
            "thickness" to 30f,
            "detail" to 55f,
            "smoothness" to 30f
        )
        for (def in trace.controls) {
            assertEquals(expectedDefaults[def.id]!!, def.default, 0.001f)
            assertFalse(def.displayFormat(def.min).isBlank())
            assertFalse(def.displayFormat(def.max).isBlank())
        }

        // Check Hue / Saturation / Lightness ranges & formatting
        val hueDef = trace.controls[1]
        assertEquals(0f, hueDef.min, 0.001f)
        assertEquals(360f, hueDef.max, 0.001f)
        assertEquals("0°", hueDef.displayFormat(0f))
        assertEquals("186°", hueDef.displayFormat(185.6f))
        assertEquals("360°", hueDef.displayFormat(360f))

        val satDef = trace.controls[2]
        assertEquals(0f, satDef.min, 0.001f)
        assertEquals(100f, satDef.max, 0.001f)
        assertEquals("100%", satDef.displayFormat(100f))

        val lightDef = trace.controls[3]
        assertEquals(0f, lightDef.min, 0.001f)
        assertEquals(100f, lightDef.max, 0.001f)
        assertEquals("54%", lightDef.displayFormat(54f))

        // Swatch helper applies strictly to HSL controls
        assertTrue(TraceColorMath.isHslControl("hue"))
        assertTrue(TraceColorMath.isHslControl("saturation"))
        assertTrue(TraceColorMath.isHslControl("lightness"))
        assertFalse(TraceColorMath.isHslControl("intensity"))
        assertFalse(TraceColorMath.isHslControl("thickness"))
        assertFalse(TraceColorMath.isHslControl("detail"))
        assertFalse(TraceColorMath.isHslControl("smoothness"))
        assertFalse(TraceColorMath.isHslControl("shading"))

        // Exact HSL -> ARGB conversions
        assertEquals(0xFFFF0000.toInt(), TraceColorMath.hslToArgb(0f, 100f, 50f))
        assertEquals(0xFF00FFFF.toInt(), TraceColorMath.hslToArgb(180f, 100f, 50f))
        assertEquals(0xFF00FF00.toInt(), TraceColorMath.hslToArgb(120f, 100f, 50f))
        assertEquals(0xFF0000FF.toInt(), TraceColorMath.hslToArgb(240f, 100f, 50f))
        assertEquals(0xFF000000.toInt(), TraceColorMath.hslToArgb(0f, 100f, 0f))
        assertEquals(0xFF000000.toInt(), TraceColorMath.hslToArgb(215f, 40f, 0f))
        assertEquals(0xFFFFFFFF.toInt(), TraceColorMath.hslToArgb(0f, 0f, 100f))
        assertEquals(0xFFFFFFFF.toInt(), TraceColorMath.hslToArgb(145f, 80f, 100f))
        assertEquals(0xFF808080.toInt(), TraceColorMath.hslToArgb(45f, 0f, 50f))
        assertEquals(
            TraceColorMath.hslToArgb(0f, 100f, 50f),
            TraceColorMath.hslToArgb(360f, 100f, 50f)
        )
        assertEquals(
            TraceColorMath.hslToArgb(240f, 100f, 50f),
            TraceColorMath.hslToArgb(-120f, 100f, 50f)
        )
    }

    // 11. Legacy "color" (0..5) JSON migration into HSL channels
    @Test
    fun testLegacyTraceColorMigration() {
        // Legacy Cyan preset ("color" = 1f) migrates when hue/saturation/lightness are absent
        val legacyJson = """{"filterId":"trace","values":{"intensity":90.0,"color":1.0,"thickness":40.0}}"""
        val parsed = ActiveFilterState.fromJsonString(legacyJson)!!
        val migrated = TraceColorMath.migrateLegacyTraceValues(parsed.values)
        assertFalse(migrated.containsKey("color"))
        assertEquals(90f, migrated["intensity"] ?: -1f, 0.001f)
        assertEquals(40f, migrated["thickness"] ?: -1f, 0.001f)
        assertEquals(186f, migrated["hue"] ?: -1f, 0.001f)
        assertEquals(100f, migrated["saturation"] ?: -1f, 0.001f)
        assertEquals(50f, migrated["lightness"] ?: -1f, 0.001f)

        // Legacy White ("color" = 4) and Black ("color" = 5)
        val whiteMigrated = TraceColorMath.migrateLegacyTraceValues(mapOf("color" to 4f))
        assertEquals(100f, whiteMigrated["lightness"] ?: -1f, 0.001f)
        assertEquals(0f, whiteMigrated["saturation"] ?: -1f, 0.001f)
        val blackMigrated = TraceColorMath.migrateLegacyTraceValues(mapOf("color" to 5f))
        assertEquals(0f, blackMigrated["lightness"] ?: -1f, 0.001f)

        // Does NOT overwrite modern values when HSL keys are already present
        val modern = mapOf("hue" to 275f, "saturation" to 85f, "lightness" to 62f, "color" to 1f)
        assertEquals(modern, TraceColorMath.migrateLegacyTraceValues(modern))
    }

    // 12. VisitFilterMemory isolation & restoration across Sketch <-> Trace
    @Test
    fun testVisitMemoryAcrossSketchAndTrace() {
        val memory = VisitFilterMemory(null)
        memory.selectFilter(FilterRegistry.ID_SKETCH)
        memory.updateControl("thickness", 72f)

        // Switching to Trace starts fresh at Trace v2 defaults
        memory.selectFilter(FilterRegistry.ID_TRACE)
        assertEquals(FilterRegistry.ID_TRACE, memory.currentFilterId)
        assertEquals(100f, memory.getCurrentValues()["intensity"] ?: -1f, 0.001f)
        assertEquals(0f, memory.getCurrentValues()["hue"] ?: -1f, 0.001f)
        assertEquals(100f, memory.getCurrentValues()["saturation"] ?: -1f, 0.001f)
        assertEquals(54f, memory.getCurrentValues()["lightness"] ?: -1f, 0.001f)
        assertEquals(30f, memory.getCurrentValues()["thickness"] ?: -1f, 0.001f)

        memory.updateControl("hue", 190f)
        memory.updateControl("lightness", 22f)
        memory.updateControl("thickness", 45f)

        // Switching back to Sketch preserves Sketch values
        memory.selectFilter(FilterRegistry.ID_SKETCH)
        assertEquals(72f, memory.getCurrentValues()["thickness"] ?: -1f, 0.001f)

        // Returning to Trace restores Trace visit edits
        memory.selectFilter(FilterRegistry.ID_TRACE)
        assertEquals(190f, memory.getCurrentValues()["hue"] ?: -1f, 0.001f)
        assertEquals(22f, memory.getCurrentValues()["lightness"] ?: -1f, 0.001f)
        assertEquals(45f, memory.getCurrentValues()["thickness"] ?: -1f, 0.001f)

        // Resetting Trace restores Trace defaults without touching Sketch
        memory.resetCurrentFilterToDefaults()
        assertEquals(0f, memory.getCurrentValues()["hue"] ?: -1f, 0.001f)
        assertEquals(100f, memory.getCurrentValues()["saturation"] ?: -1f, 0.001f)
        assertEquals(54f, memory.getCurrentValues()["lightness"] ?: -1f, 0.001f)
        assertEquals(30f, memory.getCurrentValues()["thickness"] ?: -1f, 0.001f)

        memory.selectFilter(FilterRegistry.ID_SKETCH)
        assertEquals(72f, memory.getCurrentValues()["thickness"] ?: -1f, 0.001f)
    }

    // 13. Trace HSL JSON persistence round-trip and Breakdown override rule
    @Test
    fun testTracePersistenceRoundTripAndBreakdownRule() {
        val traceState = ActiveFilterState(
            filterId = FilterRegistry.ID_TRACE,
            values = mapOf(
                "intensity" to 80f,
                "hue" to 195f,
                "saturation" to 88f,
                "lightness" to 62f,
                "thickness" to 40f,
                "detail" to 65f,
                "smoothness" to 20f
            )
        )

        val json = traceState.toJsonString()
        val restored = ActiveFilterState.fromJsonString(json)
        assertNotNull(restored)
        assertEquals(FilterRegistry.ID_TRACE, restored?.filterId)
        assertEquals(80f, restored?.getControlValue("intensity", 100f) ?: -1f, 0.001f)
        assertEquals(195f, restored?.getControlValue("hue", 0f) ?: -1f, 0.001f)
        assertEquals(88f, restored?.getControlValue("saturation", 100f) ?: -1f, 0.001f)
        assertEquals(62f, restored?.getControlValue("lightness", 54f) ?: -1f, 0.001f)
        assertEquals(40f, restored?.getControlValue("thickness", 30f) ?: -1f, 0.001f)
        assertEquals(65f, restored?.getControlValue("detail", 55f) ?: -1f, 0.001f)
        assertEquals(20f, restored?.getControlValue("smoothness", 30f) ?: -1f, 0.001f)

        // Breakdown always takes precedence over Trace on Editor overlay
        assertFalse(FilterLogic.shouldDisplayFilter(isBreakdownActive = true, activeFilter = traceState))
        assertTrue(FilterLogic.shouldDisplayFilter(isBreakdownActive = false, activeFilter = traceState))
    }

    // 14. Grayscale descriptor defaults, clamping, and VisitFilterMemory reset
    @Test
    fun testGrayscaleDescriptorDefaultsClampingAndReset() {
        val gray = FilterRegistry.GRAYSCALE_DESCRIPTOR
        assertEquals(FilterRegistry.ID_GRAYSCALE, gray.id)
        assertEquals("Grayscale", gray.name)
        assertFalse(gray.requiresGuideMap)
        assertFalse(gray.outputsTransparency)
        assertTrue(FilterRegistry.ALL_FILTERS.any { it.id == FilterRegistry.ID_GRAYSCALE })

        assertEquals(
            listOf("intensity", "contrast", "brightness", "highlights", "shadows", "channel_balance"),
            gray.controls.map { it.id }
        )

        val expectedDefaults = mapOf(
            "intensity" to 100f,
            "contrast" to 0f,
            "brightness" to 0f,
            "highlights" to 0f,
            "shadows" to 0f,
            "channel_balance" to 0f
        )
        for (def in gray.controls) {
            assertEquals(expectedDefaults[def.id]!!, def.default, 0.001f)
            if (def.id != "intensity") {
                assertEquals(-100f, def.min, 0.001f)
                assertEquals(100f, def.max, 0.001f)
                assertEquals("+25", def.displayFormat(25f))
                assertEquals("-40", def.displayFormat(-40f))
                assertEquals("0", def.displayFormat(0f))
            }
        }

        // Clamping & snapping for signed -100..+100 controls
        assertEquals(-100f, FilterLogic.clampAndSnap(-180f, -100f, 100f, 1f), 0.001f)
        assertEquals(100f, FilterLogic.clampAndSnap(180f, -100f, 100f, 1f), 0.001f)
        assertEquals(-25f, FilterLogic.clampAndSnap(-24.7f, -100f, 100f, 1f), 0.001f)

        // State modification & reset via VisitFilterMemory
        val memory = VisitFilterMemory(initialActiveFilter = null)
        memory.selectFilter(FilterRegistry.ID_GRAYSCALE)
        memory.updateControl("contrast", 45f)
        memory.updateControl("brightness", -20f)
        memory.updateControl("highlights", -35f)
        memory.updateControl("shadows", 30f)
        memory.updateControl("channel_balance", 60f)
        assertEquals(45f, memory.getCurrentValues()["contrast"] ?: -999f, 0.001f)

        memory.resetCurrentFilterToDefaults()

        assertEquals(0f, memory.getCurrentValues()["contrast"] ?: -999f, 0.001f)
        assertEquals(0f, memory.getCurrentValues()["brightness"] ?: -999f, 0.001f)
        assertEquals(0f, memory.getCurrentValues()["highlights"] ?: -999f, 0.001f)
        assertEquals(0f, memory.getCurrentValues()["shadows"] ?: -999f, 0.001f)
        assertEquals(0f, memory.getCurrentValues()["channel_balance"] ?: -999f, 0.001f)
        assertEquals(100f, memory.getCurrentValues()["intensity"] ?: -999f, 0.001f)
    }

    // 15. Value, Notan, Squint, and Invert descriptors: defaults, clamping, and reset
    @Test
    fun testStudyFiltersDefaultsClampingAndReset() {
        val expectedControlsByFilter = mapOf(
            FilterRegistry.ID_VALUE to mapOf(
                "intensity" to 100f,
                "levels" to 4f,
                "smoothness" to 15f,
                "contrast" to 0f,
                "brightness" to 0f
            ),
            FilterRegistry.ID_NOTAN to mapOf(
                "intensity" to 100f,
                "threshold" to 50f,
                "midtone" to 0f,
                "pre_blur" to 20f,
                "softness" to 5f
            ),
            FilterRegistry.ID_SQUINT to mapOf(
                "intensity" to 100f,
                "blur" to 45f,
                "contrast" to 25f,
                "desaturate" to 30f,
                "brightness" to 0f
            ),
            FilterRegistry.ID_INVERT to mapOf(
                "intensity" to 100f,
                "strength" to 100f,
                "desaturate" to 0f,
                "contrast" to 0f,
                "brightness" to 0f
            )
        )

        val memory = VisitFilterMemory(initialActiveFilter = null)

        for ((filterId, expectedDefaults) in expectedControlsByFilter) {
            val desc = FilterRegistry.getDescriptor(filterId)
            assertNotNull("Missing descriptor for $filterId", desc)
            assertFalse(desc!!.requiresGuideMap)
            assertFalse(desc.outputsTransparency)
            assertEquals(expectedDefaults.keys.toList(), desc.controls.map { it.id })

            for (def in desc.controls) {
                assertEquals(expectedDefaults[def.id]!!, def.default, 0.001f)
                assertEquals(def.min, FilterLogic.clampAndSnap(def.min - 100f, def.min, def.max, def.step), 0.001f)
                assertEquals(def.max, FilterLogic.clampAndSnap(def.max + 100f, def.min, def.max, def.step), 0.001f)
            }

            memory.selectFilter(filterId)
            val firstExtra = desc.controls[1]
            val mutated = if (firstExtra.default == firstExtra.max) firstExtra.min else firstExtra.max
            memory.updateControl(firstExtra.id, mutated)
            assertEquals(mutated, memory.getCurrentValues()[firstExtra.id] ?: -999f, 0.001f)

            memory.resetCurrentFilterToDefaults()
            for ((k, expectedDefault) in expectedDefaults) {
                assertEquals(expectedDefault, memory.getCurrentValues()[k] ?: -999f, 0.001f)
            }
        }
    }

    // 16. High Contrast, Stencil, and Posterise descriptors: defaults, clamping, JSON round-trip, reset & apply
    @Test
    fun testHighContrastStencilAndPosteriseDescriptors() {
        val expectedControlsByFilter = mapOf(
            FilterRegistry.ID_HIGH_CONTRAST to mapOf(
                "intensity" to 100f,
                "contrast" to 60f,
                "brightness" to 0f,
                "saturation" to 100f
            ),
            FilterRegistry.ID_STENCIL to mapOf(
                "intensity" to 100f,
                "threshold" to 50f,
                "softness" to 10f
            ),
            FilterRegistry.ID_POSTERISE to mapOf(
                "intensity" to 100f,
                "levels" to 5f,
                "saturation" to 100f,
                "contrast" to 15f
            )
        )

        val memory = VisitFilterMemory(initialActiveFilter = null)

        for ((filterId, expectedDefaults) in expectedControlsByFilter) {
            val desc = FilterRegistry.getDescriptor(filterId)
            assertNotNull("Missing descriptor for $filterId", desc)
            assertFalse(desc!!.requiresGuideMap)
            assertFalse(desc.outputsTransparency)
            assertEquals(expectedDefaults.keys.toList(), desc.controls.map { it.id })

            for (def in desc.controls) {
                assertEquals(expectedDefaults[def.id]!!, def.default, 0.001f)
                assertEquals(def.min, FilterLogic.clampAndSnap(def.min - 100f, def.min, def.max, def.step), 0.001f)
                assertEquals(def.max, FilterLogic.clampAndSnap(def.max + 100f, def.min, def.max, def.step), 0.001f)
            }

            memory.selectFilter(filterId)
            val firstExtra = desc.controls[1]
            val mutated = if (firstExtra.default == firstExtra.max) firstExtra.min else firstExtra.max
            memory.updateControl(firstExtra.id, mutated)
            assertEquals(mutated, memory.getCurrentValues()[firstExtra.id] ?: -999f, 0.001f)

            val applied = memory.getCommittedFilterState()
            assertNotNull(applied)
            assertEquals(filterId, applied!!.filterId)
            assertEquals(mutated, applied.getControlValue(firstExtra.id, -999f), 0.001f)

            val restored = ActiveFilterState.fromJsonString(applied.toJsonString())
            assertNotNull(restored)
            assertEquals(filterId, restored!!.filterId)
            assertEquals(mutated, restored.getControlValue(firstExtra.id, -999f), 0.001f)

            memory.resetCurrentFilterToDefaults()
            for ((k, expectedDefault) in expectedDefaults) {
                assertEquals(expectedDefault, memory.getCurrentValues()[k] ?: -999f, 0.001f)
            }
        }
    }
}
