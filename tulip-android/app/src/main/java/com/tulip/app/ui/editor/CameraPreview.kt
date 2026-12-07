package com.tulip.app.ui.editor

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Rational
import android.view.Surface
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.TorchState
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tulip.app.data.model.RecordingFormat
import com.tulip.app.data.model.RecordingQuality
import com.tulip.app.data.model.Transform2D
import com.tulip.app.util.RecordingUtils
import com.tulip.app.util.TimelapseEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "TulipCamera"

@Composable
fun CameraPreview(
    cameraTransformProvider: () -> Transform2D = { Transform2D() },
    isPaused: Boolean,
    isFlashlightOn: Boolean,
    refocusTrigger: Int,
    isRecordingRequested: Boolean = false,
    recordingQuality: RecordingQuality = RecordingQuality.DEFAULT,
    recordingFormat: RecordingFormat = RecordingFormat.NormalVideo,
    onRecordingStarted: () -> Unit = {},
    onFrameCaptured: () -> Unit = {},
    onRecordingFinalized: (Uri?) -> Unit = {},
    onRecordingError: (String) -> Unit = {},
    onPreviewSizeChanged: (Int, Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var cameraControlRef by remember { mutableStateOf<CameraControl?>(null) }
    var cameraInfoRef by remember { mutableStateOf<CameraInfo?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val latestFlashlightOn by rememberUpdatedState(isFlashlightOn)
    var previewUseCaseRef by remember { mutableStateOf<Preview?>(null) }
    var videoCaptureRef by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var activeTimelapseEncoder by remember { mutableStateOf<TimelapseEncoder?>(null) }
    var frozenFrame by remember { mutableStateOf<Bitmap?>(null) }
    var lastFocusPoint by remember { mutableStateOf(Offset(0.5f, 0.5f)) }

    fun triggerAutoFocusAndLock(
        control: CameraControl?,
        normalizedPoint: Offset = Offset(0.5f, 0.5f)
    ) {
        val ctrl = control ?: return
        try {
            val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
            val point = factory.createPoint(normalizedPoint.x, normalizedPoint.y)
            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
                .disableAutoCancel()
                .build()
            val future = ctrl.startFocusAndMetering(action)
            future.addListener({
                try {
                    val res = future.get()
                    Log.i(TAG, "Single-shot AF locked at (${normalizedPoint.x}, ${normalizedPoint.y}): isFocusSuccessful=${res.isFocusSuccessful}")
                } catch (e: Exception) {
                    if (e.cause is androidx.camera.core.CameraControl.OperationCanceledException) {
                        Log.d(TAG, "Single-shot AF cancelled: superseding metering request")
                    } else {
                        Log.e(TAG, "Single-shot AF future exception", e)
                    }
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start single-shot AF and lock", e)
        }
    }

    // When pause changes: freeze frame from TextureView bitmap on-screen.
    // VideoCapture continues streaming live sensor feed in background.
    LaunchedEffect(isPaused) {
        if (isPaused) {
            previewViewRef?.let { pv ->
                val bm = pv.bitmap
                if (bm != null) {
                    frozenFrame = bm
                    Log.i(TAG, "Camera paused: captured frozen frame (${bm.width}x${bm.height})")
                }
            }
        } else {
            frozenFrame = null
            Log.i(TAG, "Camera resumed: live streaming active")
            triggerAutoFocusAndLock(cameraControlRef, lastFocusPoint)
        }
    }

    fun applyTorchState(control: CameraControl?, info: CameraInfo?, enabled: Boolean) {
        val ctrl = control ?: return
        if (info != null && !info.hasFlashUnit()) return
        try {
            ctrl.enableTorch(enabled)
            Log.i(TAG, "Physical camera torch set to: $enabled")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to toggle camera torch", e)
        }
    }

    // Flashlight (CameraX Torch) Control
    LaunchedEffect(isFlashlightOn, cameraControlRef, cameraInfoRef) {
        applyTorchState(cameraControlRef, cameraInfoRef, isFlashlightOn)
    }

    // Re-apply torch once CameraX reaches CameraState.Type.OPEN after rebinding
    DisposableEffect(cameraInfoRef, cameraControlRef, lifecycleOwner) {
        val info = cameraInfoRef
        val control = cameraControlRef
        if (info == null || control == null || !info.hasFlashUnit()) {
            onDispose {}
        } else {
            val observer = Observer<CameraState> { state ->
                if (state.type == CameraState.Type.OPEN &&
                    latestFlashlightOn &&
                    info.torchState.value != TorchState.ON
                ) {
                    applyTorchState(control, info, true)
                }
            }
            info.cameraState.observe(lifecycleOwner, observer)
            onDispose {
                info.cameraState.removeObserver(observer)
            }
        }
    }

    // Re-Focus Action at center
    LaunchedEffect(refocusTrigger) {
        if (refocusTrigger > 0) {
            lastFocusPoint = Offset(0.5f, 0.5f)
            triggerAutoFocusAndLock(cameraControlRef, Offset(0.5f, 0.5f))
            Log.i(TAG, "Camera single-shot AF locked at center (0.5, 0.5).")
        }
    }

    // Rebind VideoCapture when recordingQuality changes (and not actively recording)
    LaunchedEffect(recordingQuality, cameraProviderRef, previewUseCaseRef) {
        val cameraProvider = cameraProviderRef ?: return@LaunchedEffect
        val preview = previewUseCaseRef ?: return@LaunchedEffect
        if (activeRecording != null || activeTimelapseEncoder != null) return@LaunchedEffect

        try {
            val targetQuality = when (recordingQuality) {
                RecordingQuality.UHD_1080P -> Quality.FHD
                RecordingQuality.HD_720P -> Quality.HD
            }
            val qualitySelector = QualitySelector.from(
                targetQuality,
                FallbackStrategy.lowerQualityOrHigherThan(targetQuality)
            )
            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()
            val newVideoCapture = VideoCapture.withOutput(recorder)
            videoCaptureRef = newVideoCapture

            val displayRotation = previewViewRef?.display?.rotation ?: Surface.ROTATION_0
            val viewPort = ViewPort.Builder(Rational(3, 4), displayRotation)
                .setScaleType(ViewPort.FIT)
                .build()
            val useCaseGroup = UseCaseGroup.Builder()
                .setViewPort(viewPort)
                .addUseCase(preview)
                .addUseCase(newVideoCapture)
                .build()

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            cameraProvider.unbindAll()
            val camera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                useCaseGroup
            )
            cameraControlRef = camera.cameraControl
            cameraInfoRef = camera.cameraInfo
            applyTorchState(camera.cameraControl, camera.cameraInfo, latestFlashlightOn)
            triggerAutoFocusAndLock(camera.cameraControl, lastFocusPoint)
            Log.w(TAG, "CameraX rebound concurrently with quality: ${recordingQuality.label} in 3:4 ViewPort (rotation=$displayRotation) and re-locked single-shot AF.")
        } catch (exc: Exception) {
            Log.e(TAG, "Error rebinding CameraX for quality change", exc)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activeRecording?.stop() }
            activeRecording = null
        }
    }

    // Normal Video Recording Lifecycle Management
    LaunchedEffect(isRecordingRequested, recordingFormat is RecordingFormat.NormalVideo, videoCaptureRef) {
        val videoCapture = videoCaptureRef
        if (isRecordingRequested && recordingFormat is RecordingFormat.NormalVideo) {
            if (activeRecording == null && videoCapture != null) {
                val fileName = RecordingUtils.generateFileName()
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Tulip")
                }

                val outputOptions = MediaStoreOutputOptions.Builder(
                    context.contentResolver,
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                ).setContentValues(contentValues).build()

                try {
                    // Video only, strictly NO withAudioEnabled()
                    val recording = videoCapture.output
                        .prepareRecording(context, outputOptions)
                        .start(ContextCompat.getMainExecutor(context)) { recordEvent ->
                            when (recordEvent) {
                                is VideoRecordEvent.Start -> {
                                    Log.i(TAG, "Video recording started.")
                                    onRecordingStarted()
                                }
                                is VideoRecordEvent.Finalize -> {
                                    activeRecording = null
                                    if (recordEvent.hasError()) {
                                        val errorMsg = if (recordEvent.error == VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE) {
                                            "Insufficient storage space"
                                        } else {
                                            recordEvent.cause?.message ?: "Recording failed (${recordEvent.error})"
                                        }
                                        Log.e(TAG, "Video recording finalize error: ${recordEvent.error}", recordEvent.cause)
                                        onRecordingError(errorMsg)
                                    } else {
                                        val uri = recordEvent.outputResults.outputUri
                                        Log.i(TAG, "Video recording finalized successfully: $uri")
                                        onRecordingFinalized(uri)
                                    }
                                }
                            }
                        }
                    activeRecording = recording
                } catch (e: Throwable) {
                    activeRecording = null
                    Log.e(TAG, "Failed to start recording", e)
                    onRecordingError(e.message ?: "Failed to start recording")
                }
            }
        } else {
            if (activeRecording != null) {
                try {
                    activeRecording?.stop()
                    Log.i(TAG, "Video recording stopped by request.")
                } catch (e: Throwable) {
                    Log.e(TAG, "Error stopping recording", e)
                } finally {
                    activeRecording = null
                }
            }
        }
    }

    // Timelapse Recording Lifecycle Management (isolated from videoCaptureRef rebinds)
    LaunchedEffect(isRecordingRequested, recordingFormat) {
        if (isRecordingRequested && recordingFormat is RecordingFormat.Timelapse) {
            var pv = previewViewRef
            var waitAttempts = 0
            while ((pv == null || pv.width <= 0 || pv.height <= 0) && waitAttempts < 20 && isActive) {
                delay(50)
                pv = previewViewRef
                waitAttempts++
            }
            if (pv != null && activeTimelapseEncoder == null) {
                val interval = recordingFormat.interval
                val fileName = RecordingUtils.generateTimelapseFileName()
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Tulip")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }

                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)
                if (uri != null) {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                    if (pfd != null) {
                        val encoderExecutor = Executors.newSingleThreadExecutor()
                        val encoderDispatcher = encoderExecutor.asCoroutineDispatcher()
                        var localEncoder: TimelapseEncoder? = null
                        var failedWithError = false
                        try {
                            val rawW = if (pv.width > 0) pv.width else 1080
                            val rawH = if (pv.height > 0) pv.height else 1440
                            val (w, h) = TimelapseEncoder.determineDimensions(rawW, rawH)
                            val encoder = withContext(encoderDispatcher) {
                                TimelapseEncoder(w, h, pfd)
                            }
                            localEncoder = encoder
                            activeTimelapseEncoder = encoder
                            onRecordingStarted()
                            Log.w(TAG, "Timelapse recording started: $uri ($w x $h, interval=${interval.label})")

                            while (isActive && isRecordingRequested) {
                                val frameStartTime = System.currentTimeMillis()
                                val bitmap = withContext(Dispatchers.Main) {
                                    pv.bitmap
                                }
                                if (bitmap != null) {
                                    withContext(encoderDispatcher) {
                                        encoder.encodeFrame(bitmap)
                                    }
                                    bitmap.recycle()
                                    withContext(Dispatchers.Main) {
                                        onFrameCaptured()
                                    }
                                }
                                val elapsed = System.currentTimeMillis() - frameStartTime
                                val sleepTime = (interval.intervalMillis - elapsed).coerceAtLeast(10L)
                                delay(sleepTime)
                            }
                        } catch (e: CancellationException) {
                            Log.i(TAG, "Timelapse recording cancelled / stopped.")
                        } catch (e: Throwable) {
                            failedWithError = true
                            Log.e(TAG, "Timelapse recording error", e)
                            withContext(Dispatchers.Main) {
                                onRecordingError(e.message ?: "Timelapse recording failed")
                            }
                        } finally {
                            withContext(NonCancellable) {
                                val encoder = localEncoder ?: activeTimelapseEncoder
                                activeTimelapseEncoder = null
                                val totalFrames = encoder?.totalFrames ?: 0L
                                if (encoder != null) {
                                    try {
                                        withContext(encoderDispatcher) {
                                            encoder.close()
                                        }
                                    } catch (t: Throwable) {
                                        Log.e(TAG, "Error closing timelapse encoder: ${t.message}")
                                    }
                                } else {
                                    runCatching { pfd.close() }
                                }
                                runCatching { encoderExecutor.shutdown() }

                                if (!failedWithError && totalFrames >= 1) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        val finalizeValues = ContentValues().apply {
                                            put(MediaStore.Video.Media.IS_PENDING, 0)
                                        }
                                        runCatching { context.contentResolver.update(uri, finalizeValues, null, null) }
                                    }
                                    Log.i(TAG, "Timelapse recording finalized successfully: $uri ($totalFrames frames)")
                                    withContext(Dispatchers.Main) {
                                        onRecordingFinalized(uri)
                                    }
                                } else {
                                    runCatching {
                                        context.contentResolver.delete(uri, null, null)
                                        Log.i(TAG, "Timelapse deleted (0 frames or error): $uri")
                                    }
                                    if (!failedWithError) {
                                        withContext(Dispatchers.Main) {
                                            onRecordingFinalized(null)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        runCatching { context.contentResolver.delete(uri, null, null) }
                        onRecordingError("Could not open file descriptor for timelapse")
                    }
                } else {
                    onRecordingError("Could not create MediaStore entry for timelapse")
                }
            } else if (pv == null) {
                onRecordingError("Camera preview not ready for timelapse")
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val t = cameraTransformProvider()
                scaleX = t.scale
                scaleY = t.scale
                translationX = t.offset.x
                translationY = t.offset.y
            }
    ) {
        // Live Camera View (TextureView COMPATIBLE Mode)
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FIT_CENTER

                    previewViewRef = this

                    addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                        val w = right - left
                        val h = bottom - top
                        if (w > 0 && h > 0) {
                            onPreviewSizeChanged(w, h)
                        }
                    }

                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        try {
                            val cameraProvider = cameraProviderFuture.get()
                            cameraProviderRef = cameraProvider

                            // 1. Preview Use Case
                            val preview = Preview.Builder().build().also {
                                it.surfaceProvider = this.surfaceProvider
                            }
                            previewUseCaseRef = preview

                            // 2. VideoCapture Use Case: with selected quality and fallback
                            val targetQuality = when (recordingQuality) {
                                RecordingQuality.UHD_1080P -> Quality.FHD
                                RecordingQuality.HD_720P -> Quality.HD
                            }
                            val qualitySelector = QualitySelector.from(
                                targetQuality,
                                FallbackStrategy.lowerQualityOrHigherThan(targetQuality)
                            )
                            val recorder = Recorder.Builder()
                                .setQualitySelector(qualitySelector)
                                .build()
                            val videoCapture = VideoCapture.withOutput(recorder)
                            videoCaptureRef = videoCapture

                            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

                            val displayRotation = this.display?.rotation ?: Surface.ROTATION_0
                            val viewPort = ViewPort.Builder(Rational(3, 4), displayRotation)
                                .setScaleType(ViewPort.FIT)
                                .build()
                            val useCaseGroup = UseCaseGroup.Builder()
                                .setViewPort(viewPort)
                                .addUseCase(preview)
                                .addUseCase(videoCapture)
                                .build()

                            cameraProvider.unbindAll()
                            val camera = cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                cameraSelector,
                                useCaseGroup
                            )

                            cameraControlRef = camera.cameraControl
                            cameraInfoRef = camera.cameraInfo
                            applyTorchState(camera.cameraControl, camera.cameraInfo, latestFlashlightOn)
                            triggerAutoFocusAndLock(camera.cameraControl, lastFocusPoint)
                            Log.w(TAG, "Successfully bound Preview and VideoCapture (${recordingQuality.label}) in 3:4 ViewPort (rotation=$displayRotation) and locked single-shot AF at center.")
                        } catch (exc: Exception) {
                            Log.e(TAG, "CameraX concurrent use-case binding error", exc)
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Frozen Frame Overlay if paused
        if (isPaused && frozenFrame != null) {
            Image(
                bitmap = frozenFrame!!.asImageBitmap(),
                contentDescription = "Frozen Camera Frame",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                activeRecording?.stop()
                activeRecording = null
                cameraControlRef?.enableTorch(false)
                val cameraProvider = ProcessCameraProvider.getInstance(context).get()
                cameraProvider.unbindAll()
            } catch (_: Exception) {
            }
        }
    }
}
