package com.tulip.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.NeuralStylePresets
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.roundToInt

/**
 * Per-image, per-style offline contour cache and Studio RGB-to-contour converter for Neural Line Art.
 *
 * Cache layout in `filesDir/neural_lineart_cache/`:
 * - `nla_studio_<sha256>_<styleId>.png` (lossless ARGB_8888 contour map; R=G=B=inkStrength, A=255)
 * - `nla_studio_<sha256>_<styleId>.meta` (`"<sourceLength>:<sourceLastModified>"`)
 */
object NeuralLineArtProcessor {

    private const val STUDIO_CACHE_KEY_PREFIX = "nla_studio_"
    private const val STUDIO_HAZE_FLOOR = 0.03f
    private const val DISK_CACHE_DIR = "neural_lineart_cache"
    private const val MEMORY_CACHE_LIMIT = 6
    private const val TAG = "NeuralLineArt"

    private val memoryCache = object : LruCache<String, Bitmap>(MEMORY_CACHE_LIMIT) {}
    private val cacheLock = Any()
    @Volatile
    private var legacyPurged = false

    /**
     * Converts a white-paper RGB/ARGB Studio output array into Tulip's contour map format:
     * RGB = `(inkStrength * 255)`, A = `255`.
     * Applies [STUDIO_HAZE_FLOOR] (`0.03f`) so subtle off-white VAE haze becomes pure `0` (transparent in Knockout).
     */
    fun convertStudioRgbToContourPixels(argbPixels: IntArray, width: Int, height: Int): IntArray {
        val count = width * height
        require(argbPixels.size >= count) {
            "Expected at least $count pixels, got ${argbPixels.size}"
        }
        val out = IntArray(count)
        for (i in 0 until count) {
            val px = argbPixels[i]
            val a = ((px ushr 24) and 0xFF) / 255.0f
            val r = (((px ushr 16) and 0xFF) / 255.0f) * a + (1.0f - a)
            val g = (((px ushr 8) and 0xFF) / 255.0f) * a + (1.0f - a)
            val b = ((px and 0xFF) / 255.0f) * a + (1.0f - a)
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val rawInk = (1.0f - lum).coerceIn(0f, 1f)
            val ink = if (rawInk <= STUDIO_HAZE_FLOOR) {
                0.0f
            } else {
                ((rawInk - STUDIO_HAZE_FLOOR) / (1.0f - STUDIO_HAZE_FLOOR)).coerceIn(0f, 1f)
            }
            val byteVal = (ink * 255.0f).roundToInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (byteVal shl 16) or (byteVal shl 8) or byteVal
        }
        return out
    }

    /**
     * Removes legacy on-phone ONNX models (`noBackupFilesDir/models/`) and non-studio
     * cache files (`nla_v3_*`, `nla_v2_*`, `nla_*`) once per process.
     */
    fun purgeLegacyCaches(context: Context) {
        if (legacyPurged) return
        synchronized(cacheLock) {
            if (legacyPurged) return
            legacyPurged = true
            runCatching {
                val legacyModelsDir = File(context.noBackupFilesDir, "models")
                if (legacyModelsDir.exists()) {
                    legacyModelsDir.deleteRecursively()
                }
            }
            runCatching {
                val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
                if (cacheDir.exists()) {
                    cacheDir.listFiles()?.forEach { file ->
                        if (!file.name.startsWith(STUDIO_CACHE_KEY_PREFIX)) {
                            file.delete()
                        }
                    }
                }
            }
        }
    }

    data class CacheStats(
        val totalBytes: Long,
        val pngCount: Int
    )

    fun getCacheStats(context: Context): CacheStats {
        val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
        if (!cacheDir.exists()) return CacheStats(0L, 0)
        synchronized(cacheLock) {
            var totalBytes = 0L
            var pngCount = 0
            val files = cacheDir.listFiles() ?: return CacheStats(0L, 0)
            for (file in files) {
                if (file.isFile) {
                    totalBytes += file.length()
                    if (file.name.endsWith(".png")) {
                        pngCount++
                    }
                }
            }
            return CacheStats(totalBytes = totalBytes, pngCount = pngCount)
        }
    }

    fun clearDiskCache(context: Context) {
        synchronized(cacheLock) {
            memoryCache.evictAll()
            val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { file ->
                    runCatching { file.delete() }
                }
            }
        }
    }

    /**
     * Returns all style IDs that have a valid, non-stale offline contour PNG cached for [imagePath].
     */
    fun getCachedStyleIds(context: Context, imagePath: String): Set<String> {
        purgeLegacyCaches(context)
        if (imagePath.isBlank()) return emptySet()
        val expectedMeta = buildFileSignature(imagePath) ?: return emptySet()
        val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
        if (!cacheDir.exists()) return emptySet()

        val hashPrefix = "${STUDIO_CACHE_KEY_PREFIX}${sha256Hex(imagePath)}_"
        val validIds = LinkedHashSet<String>()
        val files = cacheDir.listFiles() ?: return emptySet()
        for (file in files) {
            val name = file.name
            if (!name.startsWith(hashPrefix) || !name.endsWith(".png")) continue
            val styleId = name.removePrefix(hashPrefix).removeSuffix(".png")
            if (NeuralStylePresets.findById(styleId) == null && !styleId.startsWith("custom_")) continue
            val metaFile = File(cacheDir, "${name.removeSuffix(".png")}.meta")
            if (!metaFile.exists()) continue
            val storedMeta = runCatching { metaFile.readText().trim() }.getOrNull()
            if (storedMeta == expectedMeta && file.length() > 0L) {
                validIds.add(styleId)
            }
        }
        return validIds
    }

    /**
     * Loads a cached contour bitmap for ([imagePath], [styleId]) from Memory LRU or Disk cache,
     * or returns `null` if not cached or stale.
     */
    fun loadCachedContour(context: Context, imagePath: String, styleId: String): Bitmap? {
        purgeLegacyCaches(context)
        if (imagePath.isBlank()) return null
        val safeStyle = NeuralStylePresets.sanitizeStyleId(styleId)
        val signature = buildFileSignature(imagePath) ?: return null
        val memKey = "${sha256Hex(imagePath)}|$safeStyle|$signature"

        synchronized(cacheLock) {
            memoryCache.get(memKey)?.takeIf { !it.isRecycled }?.let { return it }
        }

        val disk = readFromDiskCache(context, imagePath, safeStyle, signature) ?: return null
        synchronized(cacheLock) {
            memoryCache.put(memKey, disk)
        }
        return disk
    }

    /**
     * Loads a downsampled cached contour thumbnail off the main thread for smooth gallery scrolling.
     */
    fun loadCachedThumbnail(
        context: Context,
        imagePath: String,
        styleId: String,
        maxDim: Int = 512
    ): Bitmap? {
        if (imagePath.isBlank()) return null
        val safeStyle = NeuralStylePresets.sanitizeStyleId(styleId)
        val signature = buildFileSignature(imagePath) ?: return null
        val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
        val base = "${STUDIO_CACHE_KEY_PREFIX}${sha256Hex(imagePath)}_${safeStyle}"
        val pngFile = File(cacheDir, "$base.png")
        val metaFile = File(cacheDir, "$base.meta")
        if (!pngFile.exists() || !metaFile.exists()) return null
        val storedMeta = runCatching { metaFile.readText().trim() }.getOrNull()
        if (storedMeta != signature) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(pngFile.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        var halfW = bounds.outWidth / 2
        var halfH = bounds.outHeight / 2
        while (halfW / sampleSize >= maxDim && halfH / sampleSize >= maxDim) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(pngFile.absolutePath, opts) }.getOrNull()
    }

    /**
     * Decodes a Studio-rendered PNG byte payload, converts RGB lines to Tulip contour format
     * (applying the 0.03f white-haze floor), persists it to `nla_studio_<hash>_<styleId>.png`,
     * and updates Memory LRU.
     */
    fun saveStudioContour(
        context: Context,
        imagePath: String,
        styleId: String,
        studioPngBytes: ByteArray
    ): Bitmap {
        purgeLegacyCaches(context)
        val safeStyle = NeuralStylePresets.sanitizeStyleId(styleId)
        val decoded = BitmapFactory.decodeByteArray(studioPngBytes, 0, studioPngBytes.size)
            ?: throw IllegalStateException("Failed to decode PC Studio PNG (${studioPngBytes.size} bytes)")
        val argbBitmap = if (decoded.config == Bitmap.Config.ARGB_8888) {
            decoded
        } else {
            decoded.copy(Bitmap.Config.ARGB_8888, false).also { decoded.recycle() }
        }
        val w = argbBitmap.width
        val h = argbBitmap.height
        val rawPixels = IntArray(w * h)
        argbBitmap.getPixels(rawPixels, 0, w, 0, 0, w, h)
        argbBitmap.recycle()

        val contourPixels = convertStudioRgbToContourPixels(rawPixels, w, h)
        val contourBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        contourBitmap.setPixels(contourPixels, 0, w, 0, 0, w, h)

        val signature = buildFileSignature(imagePath)
        if (signature != null) {
            writeToDiskCache(context, imagePath, safeStyle, signature, contourBitmap)
            val memKey = "${sha256Hex(imagePath)}|$safeStyle|$signature"
            synchronized(cacheLock) {
                memoryCache.put(memKey, contourBitmap)
            }
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "STUDIO_CACHE_SAVED style=$safeStyle ${w}x${h} bytes=${studioPngBytes.size}")
        }
        return contourBitmap
    }

    /**
     * Evicts all cached styles (memory & disk) associated with [filePath].
     */
    fun evictCacheForPath(context: Context, filePath: String) {
        if (filePath.isBlank()) return
        val hash = sha256Hex(filePath)
        val studioPrefix = "${STUDIO_CACHE_KEY_PREFIX}${hash}_"
        synchronized(cacheLock) {
            val snapshot = memoryCache.snapshot()
            for (k in snapshot.keys) {
                if (k.startsWith("$hash|")) {
                    memoryCache.remove(k)
                }
            }
        }
        val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
        if (!cacheDir.exists()) return
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith(studioPrefix) || file.name.contains(hash)) {
                file.delete()
            }
        }
    }

    private fun buildFileSignature(imagePath: String): String? {
        if (imagePath.isBlank()) return null
        val f = File(imagePath)
        if (!f.exists()) return null
        return "${f.length()}:${f.lastModified()}"
    }

    private fun readFromDiskCache(
        context: Context,
        imagePath: String,
        styleId: String,
        expectedSignature: String
    ): Bitmap? {
        return try {
            val cacheDir = File(context.filesDir, DISK_CACHE_DIR)
            if (!cacheDir.exists()) return null
            val base = "${STUDIO_CACHE_KEY_PREFIX}${sha256Hex(imagePath)}_$styleId"
            val metaFile = File(cacheDir, "$base.meta")
            val pngFile = File(cacheDir, "$base.png")
            if (!metaFile.exists() || !pngFile.exists()) return null
            val storedMeta = metaFile.readText().trim()
            if (storedMeta != expectedSignature) return null
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            BitmapFactory.decodeFile(pngFile.absolutePath, opts)
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Disk cache read failed for style=$styleId", t)
            }
            null
        }
    }

    private fun writeToDiskCache(
        context: Context,
        imagePath: String,
        styleId: String,
        signature: String,
        contourBitmap: Bitmap
    ) {
        try {
            val cacheDir = File(context.filesDir, DISK_CACHE_DIR).apply {
                if (!exists()) mkdirs()
            }
            val base = "${STUDIO_CACHE_KEY_PREFIX}${sha256Hex(imagePath)}_$styleId"
            val pngFile = File(cacheDir, "$base.png")
            val metaFile = File(cacheDir, "$base.meta")
            val tmpPng = File(cacheDir, "$base.png.tmp")
            FileOutputStream(tmpPng).use { out ->
                contourBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
            }
            if (pngFile.exists()) pngFile.delete()
            if (!tmpPng.renameTo(pngFile)) {
                tmpPng.copyTo(pngFile, overwrite = true)
                tmpPng.delete()
            }
            metaFile.writeText(signature)
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Disk cache write failed for style=$styleId", t)
            }
        }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }
}
