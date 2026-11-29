package com.tulip.app

import com.tulip.app.util.shouldKeepScreenOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepScreenOnUtilsTest {

    @Test
    fun shouldKeepScreenOn_returnsTrueForDrawingAndAdjustmentScreens() {
        // User actively tracing or preparing tracing overlay -> screen must stay on
        assertTrue("Editor screen must keep screen on", shouldKeepScreenOn(Screen.EDITOR))
        assertTrue("Filter screen must keep screen on", shouldKeepScreenOn(Screen.FILTER))
        assertTrue("Breakdown screen must keep screen on", shouldKeepScreenOn(Screen.BREAKDOWN))
        assertTrue("Neural Line Art screen must keep screen on", shouldKeepScreenOn(Screen.NEURAL_LINE_ART))
    }

    @Test
    fun shouldKeepScreenOn_returnsFalseForHomeAndPermissionScreens() {
        // Home gallery or permission prompt -> screen must time out normally
        assertFalse("Home screen must allow screen timeout", shouldKeepScreenOn(Screen.HOME))
        assertFalse("Saved Drawings screen must allow screen timeout", shouldKeepScreenOn(Screen.SAVED_DRAWINGS))
        assertFalse("Permission denied screen must allow screen timeout", shouldKeepScreenOn(Screen.PERMISSION_DENIED))
        assertFalse("Settings screen must allow screen timeout", shouldKeepScreenOn(Screen.SETTINGS))
    }

    @Test
    fun shouldKeepScreenOn_coversAllScreenEnumValues() {
        // Verify every enum value is explicitly tested
        val allScreens = Screen.values()
        assertEquals(8, allScreens.size)
        for (screen in allScreens) {
            val result = shouldKeepScreenOn(screen)
            when (screen) {
                Screen.EDITOR, Screen.FILTER, Screen.BREAKDOWN, Screen.NEURAL_LINE_ART -> assertTrue(result)
                Screen.HOME, Screen.SAVED_DRAWINGS, Screen.PERMISSION_DENIED, Screen.SETTINGS -> assertFalse(result)
            }
        }
    }
}
