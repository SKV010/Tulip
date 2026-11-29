package com.tulip.app

import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.util.SketchGuideProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class SketchGuideProcessorTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    @Test
    fun guidePixels_alphaChannelAlwaysOpaque() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < 10 -> argb(0, 0, 0, 0)
                x < 16 -> argb(90, 40, 40, 40)
                y < 16 -> argb(200, 120, 130, 140)
                else -> argb(255, 220, 210, 200)
            }
        }

        val guide = SketchGuideProcessor.computeGuidePixels(pixels, w, h)
        assertEquals(w * h, guide.size)
        for (p in guide) {
            assertEquals(255, (p ushr 24) and 0xFF)
        }
    }

    @Test
    fun guidePixels_etfDoubleAngleEncodingAndFlatCoherence() {
        val w = 48
        val h = 48

        // 1. Flat uniform region -> near-zero coherence
        val flat = IntArray(w * h) { argb(255, 180, 180, 180) }
        val flatGuide = SketchGuideProcessor.computeGuidePixels(flat, w, h)
        val flatCenter = flatGuide[24 * w + 24]
        val fDx = (((flatCenter ushr 8) and 0xFF) / 255f) * 2f - 1f
        val fDy = ((flatCenter and 0xFF) / 255f) * 2f - 1f
        val flatCoherence = sqrt(fDx * fDx + fDy * fDy)
        assertTrue("Flat coherence=$flatCoherence should be < 0.05", flatCoherence < 0.05f)

        // 2. Vertical step edge (x < 24 dark, x >= 24 bright) -> vertical tangent theta = pi/2 -> cos2Theta = -1, sin2Theta = 0
        val vertEdge = IntArray(w * h) { i ->
            val x = i % w
            if (x < 24) argb(255, 30, 30, 30) else argb(255, 230, 230, 230)
        }
        val vertGuide = SketchGuideProcessor.computeGuidePixels(vertEdge, w, h)
        val vp = vertGuide[24 * w + 24]
        val vDx = (((vp ushr 8) and 0xFF) / 255f) * 2f - 1f
        val vDy = ((vp and 0xFF) / 255f) * 2f - 1f
        val vCoherence = sqrt(vDx * vDx + vDy * vDy)
        assertTrue("Vertical edge coherence=$vCoherence should be > 0.5", vCoherence > 0.5f)
        assertTrue("Vertical tangent cos(2*theta) should be negative (< -0.5), got $vDx", vDx < -0.5f)
        assertTrue("Vertical tangent sin(2*theta) should be near 0, got $vDy", abs(vDy) < 0.25f)

        // 3. Horizontal step edge (y < 24 dark, y >= 24 bright) -> horizontal tangent theta = 0 -> cos2Theta = +1, sin2Theta = 0
        val horizEdge = IntArray(w * h) { i ->
            val y = i / w
            if (y < 24) argb(255, 30, 30, 30) else argb(255, 230, 230, 230)
        }
        val horizGuide = SketchGuideProcessor.computeGuidePixels(horizEdge, w, h)
        val hp = horizGuide[24 * w + 24]
        val hDx = (((hp ushr 8) and 0xFF) / 255f) * 2f - 1f
        val hDy = ((hp and 0xFF) / 255f) * 2f - 1f
        val hCoherence = sqrt(hDx * hDx + hDy * hDy)
        assertTrue("Horizontal edge coherence=$hCoherence should be > 0.5", hCoherence > 0.5f)
        assertTrue("Horizontal tangent cos(2*theta) should be positive (> 0.5), got $hDx", hDx > 0.5f)
        assertTrue("Horizontal tangent sin(2*theta) should be near 0, got $hDy", abs(hDy) < 0.25f)

        // 4. Diagonal step edge (x + y < 48 dark, else bright) -> tangent along (-1, 1) (theta = -45 deg -> sin2Theta = -1) or (1, -1)
        val diagEdge = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x + y < 48) argb(255, 30, 30, 30) else argb(255, 230, 230, 230)
        }
        val diagGuide = SketchGuideProcessor.computeGuidePixels(diagEdge, w, h)
        val dp = diagGuide[24 * w + 24]
        val dDx = (((dp ushr 8) and 0xFF) / 255f) * 2f - 1f
        val dDy = ((dp and 0xFF) / 255f) * 2f - 1f
        val dCoherence = sqrt(dDx * dDx + dDy * dDy)
        assertTrue("Diagonal edge coherence=$dCoherence should be > 0.5", dCoherence > 0.5f)
        assertTrue("Diagonal tangent cos(2*theta) should be near 0, got $dDx", abs(dDx) < 0.25f)
        assertTrue("Diagonal tangent |sin(2*theta)| should be > 0.5, got $dDy", abs(dDy) > 0.5f)
    }

    @Test
    fun guidePixels_transparentBackgroundIsolatedFromInterior() {
        val w = 40
        val h = 40
        // Opaque mid-gray interior surrounded by A=0 transparent black (0,0,0,0) exterior
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 10..29 && y in 10..29) {
                argb(255, 128, 128, 128)
            } else {
                argb(0, 0, 0, 0)
            }
        }

        val guide = SketchGuideProcessor.computeGuidePixels(pixels, w, h)
        // Interior pixel near edge (x=11, y=20) should NOT darken toward 0 or whiten toward 255 from transparent border
        val nearBorder = (guide[20 * w + 11] ushr 16) and 0xFF
        val deepCenter = (guide[20 * w + 20] ushr 16) and 0xFF
        assertTrue("Interior near transparent border ($nearBorder) should match 128 within tolerance", abs(nearBorder - 128) <= 2)
        assertEquals(128, deepCenter)
    }

    @Test
    fun thumbnailPixels_alphaPreservationAndShadingDetailBehavior() {
        val w = 48
        val h = 48
        // Top-left transparent patch, dark flat shadow block on left, bright skin with subtle dark crease line on right
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < 10 && y < 10 -> argb(0, 0, 0, 0)
                x < 24 -> argb(255, 25, 25, 25) // Dark flat shadow mass
                x == 36 && y in 16..32 -> argb(255, 165, 165, 165) // Subtle crease on light skin (210)
                else -> argb(255, 210, 210, 210)
            }
        }

        // 1. Transparent preservation + Shading = 0 leaves flat shadow interior pure white (255)
        val noShade = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            shading = 0f,
            smoothness = 0f
        )
        assertEquals(0, (noShade[2 * w + 2] ushr 24) and 0xFF)
        assertEquals(255, (noShade[24 * w + 12] ushr 16) and 0xFF)
        assertEquals(255, (noShade[10 * w + 30] ushr 16) and 0xFF) // Open skin clean white

        // 2. Shading = 100 caps interior dark shadow above floor (~0.35 -> >= 89)
        val fullShade = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            darkness = 60f,
            shading = 100f
        )
        val shadowInteriorR = (fullShade[24 * w + 12] ushr 16) and 0xFF
        assertTrue("Shadow interior ($shadowInteriorR) should be shaded (< 220)", shadowInteriorR < 220)
        assertTrue("Shadow interior ($shadowInteriorR) must honor floor (>= 88)", shadowInteriorR >= 88)

        // 3. Detail responsiveness even at Smoothness = 0
        val lowDetail = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            detail = 1f,
            darkness = 60f,
            shading = 0f,
            smoothness = 0f
        )
        val highDetail = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            detail = 100f,
            darkness = 60f,
            shading = 0f,
            smoothness = 0f
        )
        val lineLowR = (lowDetail[24 * w + 36] ushr 16) and 0xFF
        val lineHighR = (highDetail[24 * w + 36] ushr 16) and 0xFF
        assertTrue(
            "High detail ($lineHighR) should produce darker/stronger line than low detail ($lineLowR) at Smoothness=0",
            lineHighR < lineLowR
        )
    }

    @Test
    fun guidePixels_parallelPathOpaqueAndConsistentAcrossSeam() {
        // 200x200 = 40,000 px exercises the multi-band parallel path (>= 32,768 px)
        val w = 200
        val h = 200
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            if (x < 100) argb(255, 40, 40, 40) else argb(255, 220, 220, 220)
        }
        val guide = SketchGuideProcessor.computeGuidePixels(pixels, w, h)
        assertEquals(w * h, guide.size)
        for (p in guide) {
            assertEquals(255, (p ushr 24) and 0xFF)
        }
        // Check across band boundaries (rows 49, 50, 99, 100, 149, 150) along the vertical step edge x=100
        for (y in listOf(49, 50, 99, 100, 149, 150)) {
            val p = guide[y * w + 100]
            val dx = (((p ushr 8) and 0xFF) / 255f) * 2f - 1f
            val dy = ((p and 0xFF) / 255f) * 2f - 1f
            val coh = sqrt(dx * dx + dy * dy)
            assertTrue("Row $y seam coherence=$coh should be > 0.5", coh > 0.5f)
            assertTrue("Row $y seam cos(2*theta)=$dx should be < -0.5", dx < -0.5f)
        }
    }

    @Test
    fun thumbnailPixels_isolatedSpeckSuppressedAndSubtleContourCoherent() {
        val w = 96
        val h = 96
        // Uniform bright skin (225) with a single isolated 1x1 dark pore speck (212, ~0.051 lum drop) at (48, 48)
        val speckPixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x == 48 && y == 48) argb(255, 212, 212, 212) else argb(255, 225, 225, 225)
        }
        val speckGuide = SketchGuideProcessor.computeGuidePixels(speckPixels, w, h)
        val sp = speckGuide[48 * w + 48]
        val sDx = (((sp ushr 8) and 0xFF) / 255f) * 2f - 1f
        val sDy = ((sp and 0xFF) / 255f) * 2f - 1f
        val sCoh = sqrt(sDx * sDx + sDy * sDy)
        assertTrue("Isolated speck coherence ($sCoh) should be near zero (< 0.10)", sCoh < 0.10f)

        val rendered = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = speckPixels,
            width = w,
            height = h,
            thickness = 30f,
            detail = 55f,
            darkness = 60f,
            shading = 35f,
            smoothness = 30f
        )
        assertEquals(255, (rendered[48 * w + 48] ushr 16) and 0xFF)
        assertEquals(255, (rendered[20 * w + 20] ushr 16) and 0xFF)

        // Subtle continuous step edge (~0.055 lum step: 210 vs 224) keeps high coherence with 0.011f gate
        val subtlePixels = IntArray(w * h) { i ->
            val x = i % w
            if (x < 48) argb(255, 200, 200, 200) else argb(255, 224, 224, 224)
        }
        val subtleGuide = SketchGuideProcessor.computeGuidePixels(subtlePixels, w, h)
        val ep = subtleGuide[48 * w + 48]
        val eDx = (((ep ushr 8) and 0xFF) / 255f) * 2f - 1f
        val eDy = ((ep and 0xFF) / 255f) * 2f - 1f
        val eCoh = sqrt(eDx * eDx + eDy * eDy)
        assertTrue("Subtle continuous contour coherence ($eCoh) should exceed 0.30", eCoh > 0.30f)
    }

    @Test
    fun thumbnailPixels_sculptedShadingNeckCleanAndShadowFloorRespected() {
        val w = 72
        val h = 72
        // Top band: soft neck midtone (82 -> baseLum ~ 0.32 >= 0.30)
        // Middle band: medium shadow (41 -> baseLum ~ 0.16)
        // Bottom band: deep shadow (13 -> baseLum ~ 0.05)
        val pixels = IntArray(w * h) { i ->
            val y = i / w
            when {
                y < 24 -> argb(255, 82, 82, 82)
                y < 48 -> argb(255, 41, 41, 41)
                else -> argb(255, 13, 13, 13)
            }
        }

        val shaded = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            darkness = 100f,
            shading = 100f
        )
        val neckR = (shaded[10 * w + 36] ushr 16) and 0xFF
        val medR = (shaded[36 * w + 36] ushr 16) and 0xFF
        val deepR = (shaded[62 * w + 36] ushr 16) and 0xFF

        assertEquals("Soft neck shadow (baseLum ~ 0.32) must stay clean white", 255, neckR)
        assertTrue("Medium shadow ($medR) should have intermediate graphite shading (< 255)", medR < 255)
        assertTrue("Deep shadow ($deepR) must be strictly darker than medium shadow ($medR)", deepR < medR)
        // Shadow floor at darkNorm=1.0 is 0.36 -> min output luminance >= 0.36 * 255 (~92) even with ink blend
        assertTrue("Deep shadow ($deepR) must honor >= 0.36 shadow floor (>= 92)", deepR >= 92)
    }

    @Test
    fun thumbnailPixels_softStepBoundaryDelicateContourAndFlatWhite() {
        val w = 512
        val h = 24
        // Gentle ramp (like pale eyebrow or white-on-off-white fabric seam across 4 px at guideUnit=0.5):
        // x <= 253: 235 -> 254: 227 -> 255: 219 -> 256: 211 -> x >= 257: 204
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val v = when {
                x <= 253 -> 235
                x == 254 -> 227
                x == 255 -> 219
                x == 256 -> 211
                else -> 204
            }
            argb(255, v, v, v)
        }

        val out = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            thickness = 30f,
            detail = 55f,
            darkness = 60f,
            shading = 0f,
            smoothness = 30f
        )

        val flatBright = (out[12 * w + 64] ushr 16) and 0xFF
        val flatInner = (out[12 * w + 440] ushr 16) and 0xFF
        assertEquals("Bright flat side must stay pure white", 255, flatBright)
        assertEquals("Inner flat region must stay pure white", 255, flatInner)

        // Check darker boundary region (x in 256..261) for a delicate graphite contour (< 245 and >= 70)
        var minDarkSide = 255
        for (x in 256..261) {
            val r = (out[12 * w + x] ushr 16) and 0xFF
            if (r < minDarkSide) minDarkSide = r
        }
        assertTrue(
            "Soft step boundary should recover a visible delicate graphite contour (< 245), got $minDarkSide",
            minDarkSide < 245
        )
        assertTrue(
            "Soft step boundary should remain delicate graphite (>= 70), got $minDarkSide",
            minDarkSide >= 70
        )
    }

    @Test
    fun thumbnailPixels_darkShadowHatchingVariationAndFloor() {
        val w = 80
        val h = 80
        // Top half: neck midtone (82 -> baseLum ~ 0.32 >= 0.30)
        // Bottom half: deep shadow block (14 -> baseLum ~ 0.055)
        val pixels = IntArray(w * h) { i ->
            val y = i / w
            if (y < 32) argb(255, 82, 82, 82) else argb(255, 14, 14, 14)
        }

        // Shading = 0 -> everything clean white (255)
        val noShade = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            darkness = 100f,
            shading = 0f
        )
        for (y in 42..70) {
            for (x in 12..68) {
                assertEquals(255, (noShade[y * w + x] ushr 16) and 0xFF)
            }
        }

        // Shading = 100 -> deep shadow varies organically across hatching waves while respecting >= 0.36 floor
        val hatched = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            darkness = 100f,
            shading = 100f
        )
        // Neck midtones remain clean white
        assertEquals(255, (hatched[16 * w + 40] ushr 16) and 0xFF)

        var minShadowR = 255
        var maxShadowR = 0
        for (y in 44..70) {
            for (x in 12..68) {
                val r = (hatched[y * w + x] ushr 16) and 0xFF
                if (r < minShadowR) minShadowR = r
                if (r > maxShadowR) maxShadowR = r
            }
        }
        assertTrue(
            "Dark shadow interior should exhibit tonal stroke variation (min=$minShadowR max=$maxShadowR)",
            maxShadowR - minShadowR >= 15
        )
        assertTrue(
            "Dark shadow minimum ($minShadowR) must honor >= 0.36 shadow floor (>= 92)",
            minShadowR >= 92
        )
    }

    @Test
    fun thumbnailPixels_relativeStrandReliefSculptsDarkHairHighlightsAndGrooves() {
        val w = 96
        val h = 48
        // Dark hair texture: left third flat dark shadow (18), middle groove (10 flanked closely by 30 strands),
        // right third bright dark-hair highlight strand (38 inside 16 surround).
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            when {
                x < 32 -> argb(255, 18, 18, 18)
                x in 46..48 -> argb(255, 10, 10, 10) // narrow dark groove
                x in 38..60 -> argb(255, 30, 30, 30) // adjacent lighter strands raising G_s
                x in 74..76 -> argb(255, 38, 38, 38) // bright highlight strand inside dark surround
                else -> argb(255, 16, 16, 16)
            }
        }

        val out = SketchGuideProcessor.renderThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            darkness = 100f,
            shading = 100f
        )

        var grooveSum = 0
        var highlightSum = 0
        var rows = 0
        for (y in 8 until h - 8) {
            rows++
            grooveSum += (out[y * w + 47] ushr 16) and 0xFF
            highlightSum += (out[y * w + 75] ushr 16) and 0xFF
        }
        val grooveMean = grooveSum.toFloat() / rows
        val highlightMean = highlightSum.toFloat() / rows
        assertTrue(
            "Sculpted dark groove ($grooveMean) should stay meaningfully darker than bright hair strand ($highlightMean)",
            highlightMean - grooveMean >= 25f
        )

        // Flat dark area must remain above the 0.36 shadow floor and show non-uniform tooth
        var flatMin = 255
        var flatMax = 0
        for (y in 8 until h - 8) {
            for (x in 4..26) {
                val r = (out[y * w + x] ushr 16) and 0xFF
                if (r < flatMin) flatMin = r
                if (r > flatMax) flatMax = r
            }
        }
        assertTrue("Flat dark hair tooth must vary (min=$flatMin max=$flatMax)", flatMax - flatMin >= 15)
        assertTrue("Flat dark hair ($flatMin) must stay >= 0.36 shadow floor (>= 92)", flatMin >= 92)
    }

    @Test
    fun traceThumbnailPixels_transparentBackgroundAndStraightArgbColorPacking() {
        val w = 64
        val h = 64
        // Top-left transparent patch, dark flat shadow mass on left (25), strong vertical edge at x=32,
        // clean light skin (215) with an isolated 1px low-coherence speck at (48, 12).
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < 12 && y < 12 -> argb(0, 0, 0, 0)
                x < 32 -> argb(255, 25, 25, 25)
                x == 48 && y == 12 -> argb(255, 202, 202, 202)
                x in 50..51 && y in 18..46 -> argb(255, 165, 165, 165)
                else -> argb(255, 215, 215, 215)
            }
        }

        val out = SketchGuideProcessor.renderTraceThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h
        )
        assertEquals(w * h, out.size)

        // Transparent border pixel remains exact 0 (A=0)
        assertEquals(0, out[2 * w + 2])

        // Flat dark shadow mass interior, open light skin, and isolated weak 1px speck all knock out cleanly (A=0)
        assertEquals(0, (out[32 * w + 18] ushr 24) and 0xFF)
        assertEquals(0, (out[24 * w + 42] ushr 24) and 0xFF)
        assertEquals(0, (out[12 * w + 48] ushr 24) and 0xFF)

        // Every non-zero ink pixel across the image packs exact straight default HSL Red RGB (DEFAULT_HUE=0, 100%, 54%),
        // with punchy opaque main contours and non-premultiplied anti-aliased edge transitions.
        val defaultArgb = TraceColorMath.hslToArgb(
            TraceColorMath.DEFAULT_HUE,
            TraceColorMath.DEFAULT_SATURATION,
            TraceColorMath.DEFAULT_LIGHTNESS
        )
        val expR = (defaultArgb ushr 16) and 0xFF
        val expG = (defaultArgb ushr 8) and 0xFF
        val expB = defaultArgb and 0xFF
        var maxMainAlpha = 0
        var semiTransparentInkPixels = 0
        for (y in 16..48) {
            for (x in 16 until w) {
                val p = out[y * w + x]
                val a = (p ushr 24) and 0xFF
                if (a > 0) {
                    assertEquals(expR, (p ushr 16) and 0xFF)
                    assertEquals(expG, (p ushr 8) and 0xFF)
                    assertEquals(expB, p and 0xFF)
                    if (a in 1..254) {
                        semiTransparentInkPixels++
                    }
                    if (x in 29..34 && a > maxMainAlpha) {
                        maxMainAlpha = a
                    }
                }
            }
        }
        assertTrue("Main step contour peak alpha ($maxMainAlpha) must hit full ink (>= 240)", maxMainAlpha >= 240)
        assertTrue("Expected semi-transparent anti-aliased straight-ARGB pixels", semiTransparentInkPixels > 0)
    }

    @Test
    fun traceThumbnailPixels_intensityAndHslColorSelection() {
        val w = 48
        val h = 48
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < 8 && y < 8 -> argb(0, 0, 0, 0)
                x < 24 -> argb(255, 30, 30, 30)
                else -> argb(255, 220, 220, 220)
            }
        }

        // Verify Red (0,100,50), Cyan (180,100,50), White (0,0,100), Black (0,0,0) straight RGB packing
        val hslCases = listOf(
            Triple(0f, 100f, 50f),
            Triple(180f, 100f, 50f),
            Triple(0f, 0f, 100f),
            Triple(0f, 0f, 0f)
        )
        for ((hue, sat, light) in hslCases) {
            val expected = TraceColorMath.hslToArgb(hue, sat, light)
            val expR = (expected ushr 16) and 0xFF
            val expG = (expected ushr 8) and 0xFF
            val expB = expected and 0xFF
            val colored = SketchGuideProcessor.renderTraceThumbnailPixels(
                argbPixels = pixels,
                width = w,
                height = h,
                hue = hue,
                saturation = sat,
                lightness = light
            )
            var foundInk = false
            for (x in 21..26) {
                val p = colored[24 * w + x]
                val a = (p ushr 24) and 0xFF
                if (a > 0) {
                    foundInk = true
                    assertEquals(expR, (p ushr 16) and 0xFF)
                    assertEquals(expG, (p ushr 8) and 0xFF)
                    assertEquals(expB, p and 0xFF)
                }
            }
            assertTrue("Expected colored ink pixels for HSL ($hue,$sat,$light)", foundInk)
        }

        // Intensity = 0% restores original background + transparent cutout cleanly
        val intensityZero = SketchGuideProcessor.renderTraceThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            intensity = 0f
        )
        assertEquals(0, intensityZero[2 * w + 2])
        assertEquals(argb(255, 220, 220, 220), intensityZero[24 * w + 38])
        assertEquals(argb(255, 30, 30, 30), intensityZero[24 * w + 14])

        // Intensity = 50% produces semi-transparent (~128 alpha) blended open region preserving RGB
        val intensityHalf = SketchGuideProcessor.renderTraceThumbnailPixels(
            argbPixels = pixels,
            width = w,
            height = h,
            intensity = 50f
        )
        val openHalf = intensityHalf[24 * w + 38]
        val openHalfAlpha = (openHalf ushr 24) and 0xFF
        assertTrue("Half intensity open pixel alpha ($openHalfAlpha) should be near 128", abs(openHalfAlpha - 128) <= 2)
        assertTrue("Half intensity open pixel R should preserve light original", ((openHalf ushr 16) and 0xFF) >= 218)
    }
}
