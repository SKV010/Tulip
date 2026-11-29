package com.tulip.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraLayoutUtilsTest {

    @Test
    fun testFitCenterOnTallPhoneStage() {
        // Typical tall phone stage: 1080px wide by 1920px tall
        val stageW = 1080f
        val stageH = 1920f
        val rect = CameraLayoutUtils.calculateFitCenter(stageW, stageH, targetAspect = 3f / 4f)

        // Target height = 1080 / 0.75 = 1440
        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(1440f, rect.height, 0.01f)
        assertEquals(0f, rect.offsetX, 0.01f)
        // Vertical letterbox space: (1920 - 1440) / 2 = 240px top and bottom
        assertEquals(240f, rect.offsetY, 0.01f)
        assertEquals(240f, rect.top, 0.01f)
        assertEquals(1680f, rect.bottom, 0.01f)
    }

    @Test
    fun testFitCenterOnVeryTallPhoneStage() {
        // Full HD+ tall stage: 1080px wide by 2000px tall
        val stageW = 1080f
        val stageH = 2000f
        val rect = CameraLayoutUtils.calculateFitCenter(stageW, stageH, targetAspect = 3f / 4f)

        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(1440f, rect.height, 0.01f)
        assertEquals(0f, rect.offsetX, 0.01f)
        assertEquals(280f, rect.offsetY, 0.01f)
    }

    @Test
    fun testFitCenterOnExact3To4Stage() {
        // Exactly 3:4 stage: 1080px by 1440px
        val stageW = 1080f
        val stageH = 1440f
        val rect = CameraLayoutUtils.calculateFitCenter(stageW, stageH, targetAspect = 3f / 4f)

        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(1440f, rect.height, 0.01f)
        assertEquals(0f, rect.offsetX, 0.01f)
        assertEquals(0f, rect.offsetY, 0.01f)
    }

    @Test
    fun testFitCenterOnWiderStage() {
        // Wider / tablet / landscape stage: 1600px wide by 1200px tall
        val stageW = 1600f
        val stageH = 1200f
        val rect = CameraLayoutUtils.calculateFitCenter(stageW, stageH, targetAspect = 3f / 4f)

        // Fits to height (1200), width = 1200 * 0.75 = 900
        assertEquals(900f, rect.width, 0.01f)
        assertEquals(1200f, rect.height, 0.01f)
        // Horizontal pillarbox space: (1600 - 900) / 2 = 350px
        assertEquals(350f, rect.offsetX, 0.01f)
        assertEquals(0f, rect.offsetY, 0.01f)
    }

    @Test
    fun testFitCenterOnSquareStage() {
        val stageW = 1000f
        val stageH = 1000f
        val rect = CameraLayoutUtils.calculateFitCenter(stageW, stageH, targetAspect = 3f / 4f)

        // Stage aspect 1.0 > 0.75, so fits to height
        assertEquals(750f, rect.width, 0.01f)
        assertEquals(1000f, rect.height, 0.01f)
        assertEquals(125f, rect.offsetX, 0.01f)
        assertEquals(0f, rect.offsetY, 0.01f)
    }

    @Test
    fun testFitCenterDegenerateInputs() {
        val zeroW = CameraLayoutUtils.calculateFitCenter(0f, 1000f)
        assertEquals(0f, zeroW.width, 0.01f)
        assertEquals(0f, zeroW.height, 0.01f)

        val zeroH = CameraLayoutUtils.calculateFitCenter(1000f, 0f)
        assertEquals(0f, zeroH.width, 0.01f)
        assertEquals(0f, zeroH.height, 0.01f)

        val negInput = CameraLayoutUtils.calculateFitCenter(-100f, 100f)
        assertEquals(0f, negInput.width, 0.01f)

        val zeroAspect = CameraLayoutUtils.calculateFitCenter(1000f, 1000f, targetAspect = 0f)
        assertEquals(0f, zeroAspect.width, 0.01f)
    }
}
