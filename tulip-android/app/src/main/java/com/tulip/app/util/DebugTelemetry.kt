package com.tulip.app.util

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import com.tulip.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Debug-only telemetry writer for Tulip (`files/tulip_debug_telemetry.txt`).
 * Strictly gated behind [BuildConfig.DEBUG]; no-op in release builds.
 * Buffers samples in preallocated primitive arrays during active gestures so
 * hot pointer/frame paths perform zero object allocations.
 */
object DebugTelemetry {
    const val FILE_NAME = "tulip_debug_telemetry.txt"

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var telemetryFile: File? = null
    private val pendingWrites = ConcurrentLinkedQueue<String>()
    private var crashHandlerInstalled = false
    private var frameMetricsListenerAttached = false

    @Volatile
    var phaseLabel: String = "BEFORE"

    // Frame index counter bumped on every completed UI/HWUI frame
    @Volatile
    var completedFrameCount: Long = 0L
        private set

    @Volatile
    var uiDrawFrameCount: Long = 0L
        private set

    // Recomposition counters during active scrub window
    @Volatile
    private var isScrubWindowActive = false
    private var scrubWindowStartMs = 0L
    private var filterScreenRecompositionsDuringScrub = 0
    private var hudRecompositionsDuringScrub = 0

    // Recomposition & frame-duration counters during active vertical menu window
    @Volatile
    private var isVerticalMenuWindowActive = false
    private var verticalMenuStartMs = 0L
    private var filterScreenRecompositionsDuringVerticalMenu = 0
    private var vertMenuRawEvents = 0
    private var vertMenuStepChanges = 0
    private val vertMenuFrameDurSamplesMs = LongArray(MAX_SAMPLES)
    private var vertMenuFrameCount = 0

    // Recomposition & frame-duration counters during vertical menu release exit fade
    @Volatile
    private var isVertExitWindowActive = false
    private var vertExitStartMs = 0L
    private var filterScreenRecompDuringVertExit = 0
    private val vertExitFrameDurSamplesMs = LongArray(MAX_SAMPLES)
    private var vertExitFrameCount = 0

    // Recomposition & frame-duration counters during preview zoom/pan navigation & settle
    @Volatile
    private var isPreviewNavWindowActive = false
    private var previewNavStartMs = 0L
    private var previewNavEvents = 0
    private var filterScreenRecompDuringPreviewNav = 0
    private val previewNavFrameDurSamplesMs = LongArray(MAX_SAMPLES)
    private var previewNavFrameCount = 0

    // Preallocated input-to-frame latency ring buffers (zero alloc during scrub)
    private const val MAX_SAMPLES = 2048
    private val cpuDrawLatencySamplesMs = LongArray(MAX_SAMPLES)
    private var cpuDrawLatencyCount = 0
    private val dispatchLatencySamplesMs = LongArray(MAX_SAMPLES)
    private var dispatchLatencyCount = 0
    private val totalFrameLatencySamplesMs = LongArray(MAX_SAMPLES)
    private var totalFrameLatencyCount = 0

    @Volatile
    private var pendingEventUptimeMs: Long = -1L
    @Volatile
    private var pendingEventMonoNanos: Long = -1L
    @Volatile
    private var awaitingUiDraw: Boolean = false
    @Volatile
    private var awaitingFrameMetricsMonoNanos: Long = -1L
    @Volatile
    private var awaitingUiDrawDoneMonoNanos: Long = -1L

    // Release handoff timing
    @Volatile
    private var awaitingFullResUiDraw: Boolean = false
    @Volatile
    private var awaitingFullResFrameMetrics: Boolean = false
    @Volatile
    private var fullResUiDoneMonoNanos: Long = -1L
    @Volatile
    private var releaseStartMonoNanos: Long = -1L

    // Haptic timing
    @Volatile
    private var pendingHapticType: String? = null
    @Volatile
    private var pendingHapticEmitUptimeMs: Long = -1L
    @Volatile
    private var pendingHapticEmitNanoTime: Long = -1L
    @Volatile
    private var pendingHapticUiFrame: Long = -1L
    @Volatile
    private var pendingHapticCompletedFrame: Long = -1L

    // HUD value updates tracking
    private var hudUniqueValueChanges = 0
    private var hudLastValueText: String = ""
    private var liveValueEmitCount = 0

    fun init(activity: Activity) {
        if (!BuildConfig.DEBUG) return
        val dir = activity.applicationContext.filesDir
        telemetryFile = File(dir, FILE_NAME)

        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    val stack = android.util.Log.getStackTraceString(throwable)
                    appendSync("CRASH thread=${thread.name}: $stack")
                } catch (_: Throwable) {
                } finally {
                    prevHandler?.uncaughtException(thread, throwable)
                }
            }
        }

        if (!frameMetricsListenerAttached) {
            frameMetricsListenerAttached = true
            val thread = HandlerThread("TulipFrameMetrics").apply { start() }
            val handler = Handler(thread.looper)
            activity.window.addOnFrameMetricsAvailableListener(
                Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
                    completedFrameCount++
                    val intendedVsync = frameMetrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
                    val totalDur = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
                    if (isVerticalMenuWindowActive && vertMenuFrameCount < MAX_SAMPLES) {
                        vertMenuFrameDurSamplesMs[vertMenuFrameCount++] = (totalDur / 1_000_000L).coerceAtLeast(0L)
                    }
                    if (isVertExitWindowActive && vertExitFrameCount < MAX_SAMPLES) {
                        vertExitFrameDurSamplesMs[vertExitFrameCount++] = (totalDur / 1_000_000L).coerceAtLeast(0L)
                    }
                    if (isPreviewNavWindowActive && previewNavFrameCount < MAX_SAMPLES) {
                        previewNavFrameDurSamplesMs[previewNavFrameCount++] = (totalDur / 1_000_000L).coerceAtLeast(0L)
                    }
                    val uiPhaseDur = frameMetrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) +
                        frameMetrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) +
                        frameMetrics.getMetric(FrameMetrics.ANIMATION_DURATION) +
                        frameMetrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                        frameMetrics.getMetric(FrameMetrics.DRAW_DURATION)
                    val metricsUiFinishMono = intendedVsync + uiPhaseDur
                    val frameEndMono = intendedVsync + totalDur

                    val evMono = awaitingFrameMetricsMonoNanos
                    val uiDoneMono = awaitingUiDrawDoneMonoNanos
                    if (evMono > 0L && metricsUiFinishMono >= uiDoneMono - 1_000_000L) {
                        awaitingFrameMetricsMonoNanos = -1L
                        val e2eMs = ((frameEndMono - evMono) / 1_000_000L).coerceAtLeast(0L)
                        if (totalFrameLatencyCount < MAX_SAMPLES) {
                            totalFrameLatencySamplesMs[totalFrameLatencyCount++] = e2eMs
                        }
                    }

                    if (awaitingFullResFrameMetrics && releaseStartMonoNanos > 0L && metricsUiFinishMono >= fullResUiDoneMonoNanos - 1_000_000L) {
                        awaitingFullResFrameMetrics = false
                        val readyMs = ((frameEndMono - releaseStartMonoNanos) / 1_000_000L).coerceAtLeast(0L)
                        val totalDurMs = totalDur / 1_000_000L
                        val gpuDurMs = frameMetrics.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000L
                        releaseStartMonoNanos = -1L
                        logLine("[$phaseLabel] RELEASE_FULLRES_READY totalMs=$readyMs frameDurMs=$totalDurMs gpuDurMs=$gpuDurMs")
                    }
                },
                handler
            )
        }
    }

    fun setTelemetryPhase(label: String) {
        if (!BuildConfig.DEBUG) return
        phaseLabel = label
        logLine("[$phaseLabel] === SESSION_MARKER ===")
    }

    fun logInfo(tag: String, message: String) {
        if (!BuildConfig.DEBUG) return
        logLine("[$phaseLabel] $tag: $message")
    }

    fun onScrubStart() {
        if (!BuildConfig.DEBUG) return
        isScrubWindowActive = true
        scrubWindowStartMs = SystemClock.uptimeMillis()
        filterScreenRecompositionsDuringScrub = 0
        hudRecompositionsDuringScrub = 0
        cpuDrawLatencyCount = 0
        dispatchLatencyCount = 0
        totalFrameLatencyCount = 0
        pendingEventUptimeMs = -1L
        pendingEventMonoNanos = -1L
        awaitingUiDraw = false
        awaitingFrameMetricsMonoNanos = -1L
        awaitingUiDrawDoneMonoNanos = -1L
        hudUniqueValueChanges = 0
        hudLastValueText = ""
        liveValueEmitCount = 0
    }

    fun onPointerInputEvent(hardwareUptimeMs: Long) {
        if (!BuildConfig.DEBUG || !isScrubWindowActive) return
        if (!awaitingUiDraw) {
            val nowNano = System.nanoTime()
            val nowUptime = SystemClock.uptimeMillis()
            val ageMs = (nowUptime - hardwareUptimeMs).coerceAtLeast(0L)
            if (dispatchLatencyCount < MAX_SAMPLES) {
                dispatchLatencySamplesMs[dispatchLatencyCount++] = ageMs
            }
            pendingEventUptimeMs = hardwareUptimeMs
            pendingEventMonoNanos = nowNano - ageMs * 1_000_000L
            awaitingUiDraw = true
        }
    }

    fun onValueUpdateDispatched() {
        if (!BuildConfig.DEBUG || !isScrubWindowActive) return
        liveValueEmitCount++
    }

    fun onFilterScreenComposition() {
        if (!BuildConfig.DEBUG) return
        if (isScrubWindowActive) {
            filterScreenRecompositionsDuringScrub++
        }
        if (isVerticalMenuWindowActive) {
            filterScreenRecompositionsDuringVerticalMenu++
        }
        if (isVertExitWindowActive) {
            filterScreenRecompDuringVertExit++
        }
        if (isPreviewNavWindowActive) {
            filterScreenRecompDuringPreviewNav++
        }
    }

    fun onVerticalMenuStart() {
        if (!BuildConfig.DEBUG) return
        isVerticalMenuWindowActive = true
        verticalMenuStartMs = SystemClock.uptimeMillis()
        filterScreenRecompositionsDuringVerticalMenu = 0
        vertMenuRawEvents = 0
        vertMenuStepChanges = 0
        vertMenuFrameCount = 0
    }

    fun onVerticalMenuRawScroll() {
        if (!BuildConfig.DEBUG || !isVerticalMenuWindowActive) return
        vertMenuRawEvents++
    }

    fun onVerticalMenuStepChange() {
        if (!BuildConfig.DEBUG || !isVerticalMenuWindowActive) return
        vertMenuStepChanges++
    }

    fun onVerticalMenuEnd() {
        if (!BuildConfig.DEBUG || !isVerticalMenuWindowActive) return
        isVerticalMenuWindowActive = false
        val durSec = ((SystemClock.uptimeMillis() - verticalMenuStartMs).coerceAtLeast(1L)) / 1000.0
        val count = vertMenuFrameCount
        var p50 = 0L; var p90 = 0L; var p99 = 0L; var maxV = 0L
        if (count > 0) {
            val copy = vertMenuFrameDurSamplesMs.copyOf(count)
            copy.sort()
            p50 = copy[(count * 0.50).toInt().coerceIn(0, count - 1)]
            p90 = copy[(count * 0.90).toInt().coerceIn(0, count - 1)]
            p99 = copy[(count * 0.99).toInt().coerceIn(0, count - 1)]
            maxV = copy[count - 1]
        }
        val summary = String.format(
            Locale.US,
            "[%s] VERT_MENU_SUMMARY dur=%.2fs filterRecomp=%d rawMoves=%d steps=%d frames=%d frameDur(p50=%dms p90=%dms p99=%dms max=%dms)",
            phaseLabel,
            durSec,
            filterScreenRecompositionsDuringVerticalMenu,
            vertMenuRawEvents,
            vertMenuStepChanges,
            count,
            p50,
            p90,
            p99,
            maxV
        )
        logLine(summary)
        onVerticalMenuExitStart()
    }

    fun onVerticalMenuExitStart() {
        if (!BuildConfig.DEBUG) return
        isVertExitWindowActive = true
        vertExitStartMs = SystemClock.uptimeMillis()
        filterScreenRecompDuringVertExit = 0
        vertExitFrameCount = 0
    }

    fun onVerticalMenuExitEnd() {
        if (!BuildConfig.DEBUG || !isVertExitWindowActive) return
        isVertExitWindowActive = false
        val durMs = (SystemClock.uptimeMillis() - vertExitStartMs).coerceAtLeast(1L)
        val count = vertExitFrameCount
        var p50 = 0L; var p90 = 0L; var maxV = 0L
        if (count > 0) {
            val copy = vertExitFrameDurSamplesMs.copyOf(count)
            copy.sort()
            p50 = copy[(count * 0.50).toInt().coerceIn(0, count - 1)]
            p90 = copy[(count * 0.90).toInt().coerceIn(0, count - 1)]
            maxV = copy[count - 1]
        }
        val summary = String.format(
            Locale.US,
            "[%s] VERT_MENU_EXIT durMs=%d filterRecomp=%d frames=%d frameDur(p50=%dms p90=%dms max=%dms)",
            phaseLabel,
            durMs,
            filterScreenRecompDuringVertExit,
            count,
            p50,
            p90,
            maxV
        )
        logLine(summary)
    }

    fun onPreviewNavStart() {
        if (!BuildConfig.DEBUG) return
        if (isPreviewNavWindowActive) return
        isPreviewNavWindowActive = true
        previewNavStartMs = SystemClock.uptimeMillis()
        previewNavEvents = 0
        filterScreenRecompDuringPreviewNav = 0
        previewNavFrameCount = 0
    }

    fun onPreviewNavEvent() {
        if (!BuildConfig.DEBUG || !isPreviewNavWindowActive) return
        previewNavEvents++
    }

    fun onPreviewNavEnd(reason: String, finalScale: Float, finalOffsetX: Float, finalOffsetY: Float) {
        if (!BuildConfig.DEBUG || !isPreviewNavWindowActive) return
        isPreviewNavWindowActive = false
        val durMs = (SystemClock.uptimeMillis() - previewNavStartMs).coerceAtLeast(1L)
        val count = previewNavFrameCount
        var p50 = 0L; var p90 = 0L; var p99 = 0L; var maxV = 0L
        if (count > 0) {
            val copy = previewNavFrameDurSamplesMs.copyOf(count)
            copy.sort()
            p50 = copy[(count * 0.50).toInt().coerceIn(0, count - 1)]
            p90 = copy[(count * 0.90).toInt().coerceIn(0, count - 1)]
            p99 = copy[(count * 0.99).toInt().coerceIn(0, count - 1)]
            maxV = copy[count - 1]
        }
        val summary = String.format(
            Locale.US,
            "[%s] PREVIEW_NAV_SUMMARY reason=%s durMs=%d filterRecomp=%d events=%d frames=%d frameDur(p50=%dms p90=%dms p99=%dms max=%dms) final(scale=%.3f x=%.1f y=%.1f)",
            phaseLabel,
            reason,
            durMs,
            filterScreenRecompDuringPreviewNav,
            previewNavEvents,
            count,
            p50,
            p90,
            p99,
            maxV,
            finalScale,
            finalOffsetX,
            finalOffsetY
        )
        logLine(summary)
    }

    fun onHudComposition(displayedText: String) {
        if (!BuildConfig.DEBUG) return
        if (isScrubWindowActive) {
            hudRecompositionsDuringScrub++
            if (displayedText != hudLastValueText) {
                hudLastValueText = displayedText
                hudUniqueValueChanges++
            }
        }
    }

    fun onPreviewStageDrawn(isFullRes: Boolean) {
        if (!BuildConfig.DEBUG) return
        uiDrawFrameCount++
        val nowNano = System.nanoTime()
        if (awaitingUiDraw) {
            awaitingUiDraw = false
            val drawMs = (SystemClock.uptimeMillis() - pendingEventUptimeMs).coerceAtLeast(0L)
            if (cpuDrawLatencyCount < MAX_SAMPLES) {
                cpuDrawLatencySamplesMs[cpuDrawLatencyCount++] = drawMs
            }
            if (awaitingFrameMetricsMonoNanos < 0L) {
                awaitingUiDrawDoneMonoNanos = nowNano
                awaitingFrameMetricsMonoNanos = pendingEventMonoNanos
            }
        }
        if (isFullRes && awaitingFullResUiDraw) {
            awaitingFullResUiDraw = false
            fullResUiDoneMonoNanos = nowNano
            awaitingFullResFrameMetrics = true
        }
    }

    fun onScrubEnd() {
        if (!BuildConfig.DEBUG || !isScrubWindowActive) return
        isScrubWindowActive = false
        val endMs = SystemClock.uptimeMillis()
        val elapsedSec = ((endMs - scrubWindowStartMs).coerceAtLeast(1L)) / 1000.0
        val screenRate = filterScreenRecompositionsDuringScrub / elapsedSec
        val hudRate = hudRecompositionsDuringScrub / elapsedSec

        val cpuStats = computePercentiles(cpuDrawLatencySamplesMs, cpuDrawLatencyCount)
        val dispStats = computePercentiles(dispatchLatencySamplesMs, dispatchLatencyCount)
        val e2eStats = computePercentiles(totalFrameLatencySamplesMs, totalFrameLatencyCount)

        // Start measuring release-to-full-quality readiness
        releaseStartMonoNanos = System.nanoTime()
        awaitingFullResUiDraw = true
        awaitingFullResFrameMetrics = false

        val summary = String.format(
            Locale.US,
            "[%s] SCRUB_SUMMARY dur=%.2fs filterRecomp=%d (%.1f/s) hudRecomp=%d (%.1f/s) liveEmits=%d hudUniqueNums=%d dispLat(p50=%dms p99=%dms) cpuDrawLat(n=%d p50=%dms p99=%dms) e2eFrameLat(n=%d p50=%dms p99=%dms max=%dms)",
            phaseLabel,
            elapsedSec,
            filterScreenRecompositionsDuringScrub,
            screenRate,
            hudRecompositionsDuringScrub,
            hudRate,
            liveValueEmitCount,
            hudUniqueValueChanges,
            dispStats.first,
            dispStats.second,
            cpuDrawLatencyCount,
            cpuStats.first,
            cpuStats.second,
            totalFrameLatencyCount,
            e2eStats.first,
            e2eStats.second,
            e2eStats.third
        )
        logLine(summary)
    }

    fun onHapticEmitted(typeName: String) {
        if (!BuildConfig.DEBUG) return
        pendingHapticType = typeName
        pendingHapticEmitUptimeMs = SystemClock.uptimeMillis()
        pendingHapticEmitNanoTime = System.nanoTime()
        pendingHapticUiFrame = uiDrawFrameCount
        pendingHapticCompletedFrame = completedFrameCount
    }

    fun onHapticPerformed(typeName: String) {
        if (!BuildConfig.DEBUG) return
        val nowMs = SystemClock.uptimeMillis()
        val nowNano = System.nanoTime()
        val frameNow = uiDrawFrameCount
        val completedNow = completedFrameCount
        val matched = (pendingHapticType == typeName)
        val emitMs = if (matched) pendingHapticEmitUptimeMs else nowMs
        val emitNano = if (matched && pendingHapticEmitNanoTime > 0L) pendingHapticEmitNanoTime else nowNano
        val emitFrame = if (matched) pendingHapticUiFrame else frameNow
        val emitCompleted = if (matched) pendingHapticCompletedFrame else completedNow
        val deltaMs = (nowMs - emitMs).coerceAtLeast(0L)
        val deltaUs = ((nowNano - emitNano) / 1000L).coerceAtLeast(0L)
        val sameFrame = (frameNow == emitFrame) && (completedNow == emitCompleted)
        logLine("[$phaseLabel] HAPTIC type=$typeName emitMs=$emitMs performMs=$nowMs deltaMs=$deltaMs deltaUs=$deltaUs emitFrame=$emitFrame performFrame=$frameNow emitCompleted=$emitCompleted performCompleted=$completedNow sameFrame=$sameFrame")
        pendingHapticType = null
    }

    private fun computePercentiles(arr: LongArray, count: Int): Triple<Long, Long, Long> {
        if (count <= 0) return Triple(0L, 0L, 0L)
        val copy = arr.copyOf(count)
        copy.sort()
        val p50 = copy[(count * 0.50).toInt().coerceIn(0, count - 1)]
        val p99 = copy[(count * 0.99).toInt().coerceIn(0, count - 1)]
        val maxV = copy[count - 1]
        return Triple(p50, p99, maxV)
    }

    private fun logLine(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        pendingWrites.add("$ts $line\n")
        flushAsync()
    }

    private fun flushAsync() {
        val file = telemetryFile ?: return
        ioScope.launch {
            val sb = StringBuilder()
            while (true) {
                val item = pendingWrites.poll() ?: break
                sb.append(item)
            }
            if (sb.isNotEmpty()) {
                try {
                    file.appendText(sb.toString())
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun appendSync(line: String) {
        val file = telemetryFile ?: return
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        file.appendText("$ts $line\n")
    }
}
