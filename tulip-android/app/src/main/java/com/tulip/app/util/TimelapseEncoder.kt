package com.tulip.app.util

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Hardware-accelerated H.264 timelapse video encoder using MediaCodec surface input and MediaMuxer.
 * Operates at 30 fps output. Each frame is drawn directly to the encoder's EGL surface and compressed
 * immediately; frames are not buffered in memory or saved as temporary files on disk.
 */
class TimelapseEncoder(
    val outputWidth: Int,
    val outputHeight: Int,
    private val pfd: ParcelFileDescriptor,
    private val fps: Int = RecordingUtils.TIMELAPSE_OUTPUT_FPS,
    private val bitrate: Int = 8_000_000
) : AutoCloseable {

    companion object {
        private const val TAG = "TulipTimelapse"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        /**
         * Selects supported dimensions: scales long side to <= 1920, ensures even sides,
         * queries MediaCodec capabilities, and applies a 3:4 fallback if needed.
         */
        fun determineDimensions(rawWidth: Int, rawHeight: Int): Pair<Int, Int> {
            val (scaledW, scaledH) = RecordingUtils.calculateTargetDimensions(rawWidth, rawHeight, maxLongSide = 1920)
            return try {
                val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                var supported = false
                var chosenW = scaledW
                var chosenH = scaledH

                for (info in codecList.codecInfos) {
                    if (!info.isEncoder) continue
                    for (type in info.supportedTypes) {
                        if (type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)) {
                            val caps = info.getCapabilitiesForType(type).videoCapabilities
                            
                            // 1. Direct scaled dimensions
                            if (caps.isSizeSupported(scaledW, scaledH)) {
                                chosenW = scaledW
                                chosenH = scaledH
                                supported = true
                                break
                            }

                            // 2. Align to codec's required alignment (e.g. 16x16)
                            val alignW = caps.widthAlignment.coerceAtLeast(2)
                            val alignH = caps.heightAlignment.coerceAtLeast(2)
                            val alignedW = (scaledW / alignW) * alignW
                            val alignedH = (scaledH / alignH) * alignH
                            if (alignedW >= 16 && alignedH >= 16 && caps.isSizeSupported(alignedW, alignedH)) {
                                chosenW = alignedW
                                chosenH = alignedH
                                supported = true
                                break
                            }

                            // 3. Test standard 3:4 / 4:3 native aspect candidates (multiples of 16, long side <= 1920)
                            val candidates = if (scaledW <= scaledH) {
                                listOf(
                                    Pair(1440, 1920),
                                    Pair(1056, 1408),
                                    Pair(960, 1280),
                                    Pair(720, 960)
                                )
                            } else {
                                listOf(
                                    Pair(1920, 1440),
                                    Pair(1408, 1056),
                                    Pair(1280, 960),
                                    Pair(960, 720)
                                )
                            }

                            for ((cw, ch) in candidates) {
                                if (caps.isSizeSupported(cw, ch)) {
                                    chosenW = cw
                                    chosenH = ch
                                    supported = true
                                    break
                                }
                            }
                            if (supported) break
                        }
                    }
                    if (supported) break
                }
                if (supported) {
                    Log.i(TAG, "Selected supported timelapse dimensions: $chosenW x $chosenH")
                    Pair(chosenW, chosenH)
                } else {
                    Log.w(TAG, "Dimensions $scaledW x $scaledH not directly supported; using 3:4 fallback.")
                    fallbackDimensions(scaledW, scaledH)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Error querying codec capabilities: ${t.message}; using standard 3:4 dimensions.")
                fallbackDimensions(scaledW, scaledH)
            }
        }

        private fun fallbackDimensions(w: Int, h: Int): Pair<Int, Int> {
            return if (w <= h) {
                // Portrait 3:4 fallback (long side 1920, both sides even)
                Pair(1440, 1920)
            } else {
                // Landscape 4:3 fallback (long side 1920, both sides even)
                Pair(1920, 1440)
            }
        }
    }

    private var mediaCodec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var mediaMuxer: MediaMuxer? = null
    private var trackIndex = -1
    private var isMuxerStarted = false
    private var frameCount = 0L

    // EGL and OpenGL state
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var glProgram = 0
    private var textureId = 0
    private var aPositionHandle = 0
    private var aTexCoordHandle = 0
    private var uTextureHandle = 0

    private var vertexBuffer: FloatBuffer? = null
    private var texCoordBuffer: FloatBuffer? = null

    init {
        Log.i(TAG, "Initializing TimelapseEncoder ($outputWidth x $outputHeight, $fps fps, bitrate=$bitrate)")
        setupEncoder()
        setupEgl()
        setupGl()
    }

    private fun setupEncoder() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outputWidth, outputHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = codec.createInputSurface()
        codec.start()
        mediaCodec = codec

        mediaMuxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    private fun setupEgl() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) {
            throw RuntimeException("unable to get EGL14 display")
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw RuntimeException("unable to initialize EGL14")
        }
        eglDisplay = display

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        val eglConfig = configs[0] ?: throw RuntimeException("Unable to find suitable EGLConfig")

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        val context = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (context == EGL14.EGL_NO_CONTEXT) {
            throw RuntimeException("Failed to create EGL context")
        }
        eglContext = context

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val surface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, inputSurface, surfaceAttribs, 0)
        if (surface == EGL14.EGL_NO_SURFACE) {
            throw RuntimeException("Failed to create EGL window surface")
        }
        eglSurface = surface

        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw RuntimeException("eglMakeCurrent failed")
        }
    }

    private fun setupGl() {
        val vertexShaderCode = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """.trimIndent()

        val fragmentShaderCode = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """.trimIndent()

        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexShaderCode)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShaderCode)

        glProgram = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vShader)
            GLES20.glAttachShader(prog, fShader)
            GLES20.glLinkProgram(prog)
            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] != GLES20.GL_TRUE) {
                val info = GLES20.glGetProgramInfoLog(prog)
                GLES20.glDeleteProgram(prog)
                throw RuntimeException("Could not link GL program: $info")
            }
        }

        aPositionHandle = GLES20.glGetAttribLocation(glProgram, "aPosition")
        aTexCoordHandle = GLES20.glGetAttribLocation(glProgram, "aTexCoord")
        uTextureHandle = GLES20.glGetUniformLocation(glProgram, "uTexture")

        // Quad covering clip space: (-1, -1) to (1, 1)
        val quadCoords = floatArrayOf(
            -1.0f, -1.0f,
             1.0f, -1.0f,
            -1.0f,  1.0f,
             1.0f,  1.0f
        )
        vertexBuffer = ByteBuffer.allocateDirect(quadCoords.size * 4).run {
            order(ByteOrder.nativeOrder())
            asFloatBuffer().apply {
                put(quadCoords)
                position(0)
            }
        }

        // Texture coordinates: (0, 1) bottom-left in clip space maps to (0, 1) in bitmap
        // In Android Bitmap, (0,0) is top-left, while OpenGL texture (0,0) is bottom-left.
        // Inverting Y in texture mapping aligns the bitmap upright.
        val texCoords = floatArrayOf(
            0.0f, 1.0f,
            1.0f, 1.0f,
            0.0f, 0.0f,
            1.0f, 0.0f
        )
        texCoordBuffer = ByteBuffer.allocateDirect(texCoords.size * 4).run {
            order(ByteOrder.nativeOrder())
            asFloatBuffer().apply {
                put(texCoords)
                position(0)
            }
        }

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glViewport(0, 0, outputWidth, outputHeight)
    }

    private fun compileShader(type: Int, shaderCode: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, shaderCode)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Could not compile shader $type: $log")
        }
        return shader
    }

    /**
     * Encodes a single frame bitmap directly to the encoder surface with the exact
     * sequential timestamp: frameIndex * 1_000_000 / 30 microseconds.
     */
    @Synchronized
    fun encodeFrame(bitmap: Bitmap) {
        val codec = mediaCodec ?: return
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return

        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(glProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glUniform1i(uTextureHandle, 0)

        vertexBuffer?.let { vb ->
            GLES20.glEnableVertexAttribArray(aPositionHandle)
            GLES20.glVertexAttribPointer(aPositionHandle, 2, GLES20.GL_FLOAT, false, 8, vb)
        }

        texCoordBuffer?.let { tb ->
            GLES20.glEnableVertexAttribArray(aTexCoordHandle)
            GLES20.glVertexAttribPointer(aTexCoordHandle, 2, GLES20.GL_FLOAT, false, 8, tb)
        }

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionHandle)
        GLES20.glDisableVertexAttribArray(aTexCoordHandle)

        // Calculate presentation time in microseconds and nanoseconds
        val timestampUs = RecordingUtils.calculateFrameTimestampUs(frameCount, fps)
        val timestampNs = timestampUs * 1000L
        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, timestampNs)

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)

        frameCount++
        Log.i(TAG, "Encoded frame #$frameCount (presentation time: $timestampUs us)")

        drainEncoder(endOfStream = false)
    }

    val totalFrames: Long get() = frameCount

    private fun drainEncoder(endOfStream: Boolean) {
        val codec = mediaCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        val timeoutUs = if (endOfStream) 20_000L else 5000L

        while (true) {
            val status = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }
                status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (isMuxerStarted) {
                        Log.w(TAG, "Output format changed twice, ignoring")
                    } else {
                        val newFormat = codec.outputFormat
                        Log.i(TAG, "Encoder output format changed: $newFormat")
                        trackIndex = mediaMuxer?.addTrack(newFormat) ?: -1
                        mediaMuxer?.start()
                        isMuxerStarted = true
                    }
                }
                status >= 0 -> {
                    val encodedData = codec.getOutputBuffer(status)
                    if (encodedData != null && bufferInfo.size > 0 && isMuxerStarted) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        mediaMuxer?.writeSampleData(trackIndex, encodedData, bufferInfo)
                    }
                    codec.releaseOutputBuffer(status, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
    }

    /**
     * Signals end of stream, drains any remaining frames, and releases all native resources.
     */
    @Synchronized
    override fun close() {
        Log.i(TAG, "Releasing TimelapseEncoder (total frames captured: $frameCount)...")
        try {
            if (mediaCodec != null) {
                try {
                    mediaCodec?.signalEndOfInputStream()
                    drainEncoder(endOfStream = true)
                } catch (t: Throwable) {
                    Log.w(TAG, "Error draining encoder on close: ${t.message}")
                }
                try {
                    mediaCodec?.stop()
                } catch (t: Throwable) {
                    Log.w(TAG, "Error stopping MediaCodec: ${t.message}")
                }
                try {
                    mediaCodec?.release()
                } catch (t: Throwable) {
                    Log.w(TAG, "Error releasing MediaCodec: ${t.message}")
                }
                mediaCodec = null
            }

            if (mediaMuxer != null) {
                try {
                    if (isMuxerStarted) {
                        mediaMuxer?.stop()
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Error stopping MediaMuxer: ${t.message}")
                }
                try {
                    mediaMuxer?.release()
                } catch (t: Throwable) {
                    Log.w(TAG, "Error releasing MediaMuxer: ${t.message}")
                }
                mediaMuxer = null
            }

            releaseEgl()

            try {
                pfd.close()
            } catch (t: Throwable) {
                Log.w(TAG, "Error closing ParcelFileDescriptor: ${t.message}")
            }
        } finally {
            Log.i(TAG, "TimelapseEncoder release complete.")
        }
    }

    private fun releaseEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            if (glProgram != 0) {
                GLES20.glDeleteProgram(glProgram)
                glProgram = 0
            }
            if (textureId != 0) {
                val textures = intArrayOf(textureId)
                GLES20.glDeleteTextures(1, textures, 0)
                textureId = 0
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        inputSurface?.release()
        inputSurface = null
    }
}
