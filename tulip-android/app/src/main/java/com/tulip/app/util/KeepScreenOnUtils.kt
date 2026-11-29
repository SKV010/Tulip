package com.tulip.app.util

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tulip.app.Screen

/**
 * Pure logic determining whether the screen must remain awake for a given screen.
 * - Screen.EDITOR: true (user is actively drawing/tracing on paper)
 * - Screen.FILTER: true (user is adjusting filters while viewing tracing reference)
 * - Screen.BREAKDOWN: true (user is adjusting tonal breakdown slices)
 * - Screen.HOME: false (standard gallery screen; display times out normally)
 * - Screen.PERMISSION_DENIED: false (display times out normally)
 */
fun shouldKeepScreenOn(screen: Screen): Boolean {
    return when (screen) {
        Screen.EDITOR,
        Screen.FILTER,
        Screen.BREAKDOWN,
        Screen.NEURAL_LINE_ART -> true
        Screen.HOME,
        Screen.SAVED_DRAWINGS,
        Screen.PERMISSION_DENIED,
        Screen.SETTINGS -> false
    }
}

/**
 * Manages the WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON flag on the hosting Activity window.
 *
 * Rules:
 * - When [keepOn] is true, adds FLAG_KEEP_SCREEN_ON so the display never turns off while tracing.
 * - When [keepOn] is false, clears FLAG_KEEP_SCREEN_ON so the display times out normally.
 * - When the app is backgrounded (ON_PAUSE / ON_STOP), immediately clears FLAG_KEEP_SCREEN_ON.
 * - When the app returns to foreground (ON_RESUME), restores FLAG_KEEP_SCREEN_ON if [keepOn] is true.
 * - When the composable is disposed or activity destroyed, clears FLAG_KEEP_SCREEN_ON.
 * - Uses the window flag approach: zero new permissions and zero wake lock permissions.
 */
private fun android.content.Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is android.content.ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
fun KeepScreenOnEffect(keepOn: Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(keepOn, lifecycleOwner) {
        val window = context.findActivity()?.window

        fun applyFlag(enable: Boolean) {
            window?.let { w ->
                if (enable) {
                    w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    applyFlag(keepOn)
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> {
                    applyFlag(false)
                }
                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        // Apply immediately if already resumed
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            applyFlag(keepOn)
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            applyFlag(false)
        }
    }
}
