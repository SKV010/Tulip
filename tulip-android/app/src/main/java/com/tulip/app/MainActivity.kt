package com.tulip.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.geometry.Offset
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.tulip.app.data.model.GestureTarget
import com.tulip.app.ui.editor.EditorViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SharedImageEvent(
    val id: Long,
    val uri: Uri
)

class MainActivity : ComponentActivity() {

    private val editorViewModel: EditorViewModel by viewModels()
    private val _sharedImageEvent = MutableStateFlow<SharedImageEvent?>(null)
    private var debugReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (BuildConfig.DEBUG) {
            com.tulip.app.util.DebugTelemetry.init(this)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == "com.tulip.app.DEBUG_TRANSFORM") {
                        val targetStr = intent.getStringExtra("target") ?: "TEAM"
                        val scale = intent.getFloatExtra("scale", 1.0f)
                        val ox = intent.getFloatExtra("offsetX", 0.0f)
                        val oy = intent.getFloatExtra("offsetY", 0.0f)
                        val rot = intent.getFloatExtra("rotation", 0.0f)
                        val target = try {
                            GestureTarget.valueOf(targetStr.uppercase())
                        } catch (_: Exception) {
                            GestureTarget.TEAM
                        }
                        editorViewModel.debugSetTransform(target, scale, Offset(ox, oy), rot)
                    } else if (intent?.action == "com.tulip.app.DEBUG_ACTION") {
                        val action = intent.getStringExtra("action")
                        if (action == "SHOW_STROBE_DIALOG") {
                            editorViewModel.debugShowStrobeWarningDialog()
                        } else if (action == "SET_TELEMETRY_PHASE") {
                            val phase = intent.getStringExtra("phase") ?: "RUN"
                            com.tulip.app.util.DebugTelemetry.setTelemetryPhase(phase)
                        }
                    }
                }
            }
            debugReceiver = receiver
            val filter = IntentFilter().apply {
                addAction("com.tulip.app.DEBUG_TRANSFORM")
                addAction("com.tulip.app.DEBUG_ACTION")
            }
            ContextCompat.registerReceiver(
                this,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        handleIncomingIntent(intent)

        setContent {
            TulipApp(
                editorViewModel = editorViewModel,
                sharedImageEventFlow = _sharedImageEvent.asStateFlow(),
                onSharedImageConsumed = { _sharedImageEvent.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val uri = extractSharedImageUri(intent) ?: return
        _sharedImageEvent.value = SharedImageEvent(id = System.nanoTime(), uri = uri)
        intent?.action = null
        intent?.data = null
        intent?.removeExtra(Intent.EXTRA_STREAM)
        intent?.clipData = null
    }

    private fun extractSharedImageUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_VIEW -> {
                intent.data
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        debugReceiver?.let {
            unregisterReceiver(it)
            debugReceiver = null
        }
    }
}
