package com.tulip.app

import com.tulip.app.data.model.BreakdownConfig
import com.tulip.app.data.model.SavedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedImageTest {

    @Test
    fun testSavedImageCreation() {
        val image = SavedImage(
            id = "test-uuid-1",
            filePath = "/data/user/0/com.tulip.app/files/saved_images/img_123.jpg",
            timestamp = 1700000000000L,
            displayName = "Drawing 123"
        )
        assertNotNull(image)
        assertEquals("test-uuid-1", image.id)
        assertEquals("Drawing 123", image.displayName)
    }

    @Test
    fun testBreakdownConfigSerializationAndDeserialization() {
        val config = BreakdownConfig(
            cutOut = false,
            steps = 6,
            exposure = 0.45f,
            colorIndex = 3
        )
        val jsonStr = config.toJsonString()
        val deserialized = BreakdownConfig.fromJsonString(jsonStr)

        assertFalse(deserialized.cutOut)
        assertEquals(6, deserialized.steps)
        assertEquals(0.45f, deserialized.exposure, 0.001f)
        assertEquals(3, deserialized.colorIndex)
    }

    @Test
    fun testBackwardsCompatibilityForLegacyDrawingsWithoutBreakdownData() {
        val legacyBreakdownJson: String? = null
        val config = BreakdownConfig.fromJsonString(legacyBreakdownJson)
        assertEquals(BreakdownConfig.DEFAULT, config)
        assertTrue(config.cutOut)
        assertEquals(4, config.steps)
        assertEquals(0.0f, config.exposure, 0.001f)
        assertEquals(0, config.colorIndex)

        val emptyJsonConfig = BreakdownConfig.fromJsonString("")
        assertEquals(BreakdownConfig.DEFAULT, emptyJsonConfig)
    }

    @Test
    fun testSavedImageWithBreakdownFields() {
        val image = SavedImage(
            id = "test-uuid-bd",
            filePath = "/data/user/0/com.tulip.app/files/saved_images/img_bd.jpg",
            timestamp = 1700000000000L,
            displayName = "Drawing BD",
            breakdownConfig = BreakdownConfig(steps = 5, cutOut = true, colorIndex = 1),
            isBreakdownActive = true,
            activeBreakdownStep = 3
        )
        assertEquals(5, image.breakdownConfig.steps)
        assertTrue(image.breakdownConfig.cutOut)
        assertEquals(1, image.breakdownConfig.colorIndex)
        assertTrue(image.isBreakdownActive)
        assertEquals(3, image.activeBreakdownStep)
    }

    @Test
    fun testScreenEnumValues() {
        val screens = Screen.values()
        assertEquals(8, screens.size)
        assertEquals(Screen.HOME, Screen.valueOf("HOME"))
        assertEquals(Screen.SAVED_DRAWINGS, Screen.valueOf("SAVED_DRAWINGS"))
        assertEquals(Screen.EDITOR, Screen.valueOf("EDITOR"))
        assertEquals(Screen.PERMISSION_DENIED, Screen.valueOf("PERMISSION_DENIED"))
        assertEquals(Screen.FILTER, Screen.valueOf("FILTER"))
        assertEquals(Screen.BREAKDOWN, Screen.valueOf("BREAKDOWN"))
        assertEquals(Screen.NEURAL_LINE_ART, Screen.valueOf("NEURAL_LINE_ART"))
        assertEquals(Screen.SETTINGS, Screen.valueOf("SETTINGS"))
    }

    @Test
    fun testSavedImageTransformAndDisplayFields() {
        val image = SavedImage(
            id = "test-uuid-transforms",
            filePath = "/path/to/img.png",
            timestamp = 1000L,
            displayName = "Drawing Transforms",
            imageOpacity = 0.50f,
            isGridVisible = true,
            gridOpacity = 0.80f
        )
        assertEquals(0.50f, image.imageOpacity, 0.001f)
        assertTrue(image.isGridVisible)
        assertEquals(0.80f, image.gridOpacity, 0.001f)
        assertEquals(1.0f, image.imageTransform.scale, 0.001f)
        assertEquals(1.0f, image.teamTransform.scale, 0.001f)
    }
}
