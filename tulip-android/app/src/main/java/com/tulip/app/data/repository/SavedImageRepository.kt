package com.tulip.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.exifinterface.media.ExifInterface
import com.tulip.app.data.model.ActiveFilterState
import com.tulip.app.data.model.BreakdownConfig
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.SavedImage
import com.tulip.app.data.model.Transform2D
import com.tulip.app.data.model.VisualModeRouter
import com.tulip.app.data.tulipDataStore
import com.tulip.app.util.NeuralLineArtProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class SavedImageRepository(private val context: Context) {

    private val savedImagesKey = stringPreferencesKey("saved_images_list")

    private val imagesDir: File by lazy {
        File(context.filesDir, "saved_images").apply {
            if (!exists()) mkdirs()
        }
    }

    val savedImagesFlow: Flow<List<SavedImage>> = context.tulipDataStore.data.map { preferences ->
        val jsonStr = preferences[savedImagesKey] ?: "[]"
        parseSavedImages(jsonStr)
    }

    suspend fun saveImageFromUri(sourceUri: Uri): SavedImage = withContext(Dispatchers.IO) {
        // 1. Read EXIF orientation before decoding
        val rotationDegrees = try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                val exif = ExifInterface(input)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Exception) {
            0f
        }

        // 2. Decode image bounds only to compute downsample factor (target ~4096px max dimension)
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOptions)
        }
        val origW = boundsOptions.outWidth
        val origH = boundsOptions.outHeight
        val maxDim = maxOf(origW, origH)

        var inSampleSize = 1
        while (maxDim / (inSampleSize * 2) >= 4096) {
            inSampleSize *= 2
        }

        // 3. Decode full bitmap with computed inSampleSize in ARGB_8888
        val decodeOptions = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBitmap: Bitmap = context.contentResolver.openInputStream(sourceUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOptions)
        } ?: throw IllegalStateException("Failed to decode image from: $sourceUri")

        // 4. Apply EXIF rotation if necessary
        val finalBitmap = if (rotationDegrees != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            val rotated = Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            if (rotated != rawBitmap) {
                rawBitmap.recycle()
            }
            rotated
        } else {
            rawBitmap
        }

        // 5. Compress and save to filesDir/saved_images (PNG if transparency present, else JPEG)
        val imageId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()
        val hasAlpha = finalBitmap.hasAlpha()
        val ext = if (hasAlpha) "png" else "jpg"
        val targetFile = File(imagesDir, "img_${timestamp}.$ext")

        FileOutputStream(targetFile).use { out ->
            if (hasAlpha) {
                finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } else {
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
        }
        finalBitmap.recycle()

        val savedImage = SavedImage(
            id = imageId,
            filePath = targetFile.absolutePath,
            timestamp = timestamp,
            displayName = "Drawing ${timestamp % 10000}",
            imageTransform = Transform2D(),
            teamTransform = Transform2D(),
            imageOpacity = 0.65f,
            isGridVisible = false,
            gridOpacity = 0.40f
        )

        // 6. Persist to DataStore
        addImageToDataStore(savedImage)

        savedImage
    }

    private suspend fun addImageToDataStore(newImage: SavedImage) {
        context.tulipDataStore.edit { preferences ->
            val currentList = parseSavedImages(preferences[savedImagesKey] ?: "[]").toMutableList()
            currentList.add(0, newImage)
            preferences[savedImagesKey] = serializeSavedImages(currentList)
        }
    }

    suspend fun updateBreakdownStateByPath(
        filePath: String,
        config: BreakdownConfig,
        isActive: Boolean,
        activeStep: Int
    ) {
        context.tulipDataStore.edit { preferences ->
            val currentList = parseSavedImages(preferences[savedImagesKey] ?: "[]").toMutableList()
            val index = currentList.indexOfFirst { it.filePath == filePath }
            if (index != -1) {
                val current = currentList[index]
                currentList[index] = current.copy(
                    breakdownConfig = config,
                    isBreakdownActive = isActive,
                    activeBreakdownStep = activeStep
                )
                preferences[savedImagesKey] = serializeSavedImages(currentList)
            }
        }
    }

    suspend fun updateFilterStateByPath(
        filePath: String,
        filterState: ActiveFilterState?
    ) {
        context.tulipDataStore.edit { preferences ->
            val currentList = parseSavedImages(preferences[savedImagesKey] ?: "[]").toMutableList()
            val index = currentList.indexOfFirst { it.filePath == filePath }
            if (index != -1) {
                val current = currentList[index]
                val nextFlags = VisualModeRouter.applyFilter(filterState, current.neuralLineArt)
                currentList[index] = current.copy(
                    isBreakdownActive = nextFlags.isBreakdownActive,
                    activeFilter = nextFlags.activeFilter,
                    isFilterActive = nextFlags.isFilterActive,
                    neuralLineArt = nextFlags.neuralLineArt
                )
                preferences[savedImagesKey] = serializeSavedImages(currentList)
            }
        }
    }

    suspend fun updateVisualModeStateByPath(
        filePath: String,
        breakdownConfig: BreakdownConfig,
        isBreakdownActive: Boolean,
        activeBreakdownStep: Int,
        activeFilter: ActiveFilterState?,
        isFilterActive: Boolean,
        neuralLineArt: NeuralLineArtState
    ) {
        context.tulipDataStore.edit { preferences ->
            val currentList = parseSavedImages(preferences[savedImagesKey] ?: "[]").toMutableList()
            val index = currentList.indexOfFirst { it.filePath == filePath }
            if (index != -1) {
                val current = currentList[index]
                val normalized = VisualModeRouter.normalizeLoadedFlags(
                    isBreakdownActive = isBreakdownActive,
                    isFilterActive = isFilterActive,
                    activeFilter = activeFilter,
                    neuralLineArt = neuralLineArt
                )
                currentList[index] = current.copy(
                    breakdownConfig = breakdownConfig,
                    isBreakdownActive = normalized.isBreakdownActive,
                    activeBreakdownStep = activeBreakdownStep,
                    activeFilter = normalized.activeFilter,
                    isFilterActive = normalized.isFilterActive,
                    neuralLineArt = normalized.neuralLineArt
                )
                preferences[savedImagesKey] = serializeSavedImages(currentList)
            }
        }
    }

    suspend fun updateDrawingStateByPath(
        filePath: String,
        imageTransform: Transform2D? = null,
        teamTransform: Transform2D? = null,
        imageOpacity: Float? = null,
        isGridVisible: Boolean? = null,
        gridOpacity: Float? = null
    ) {
        context.tulipDataStore.edit { preferences ->
            val currentList = parseSavedImages(preferences[savedImagesKey] ?: "[]").toMutableList()
            val index = currentList.indexOfFirst { it.filePath == filePath }
            if (index != -1) {
                val current = currentList[index]
                currentList[index] = current.copy(
                    imageTransform = imageTransform ?: current.imageTransform,
                    teamTransform = teamTransform ?: current.teamTransform,
                    imageOpacity = imageOpacity ?: current.imageOpacity,
                    isGridVisible = isGridVisible ?: current.isGridVisible,
                    gridOpacity = gridOpacity ?: current.gridOpacity
                )
                preferences[savedImagesKey] = serializeSavedImages(currentList)
            }
        }
    }

    suspend fun getSavedImageByPath(filePath: String): SavedImage? {
        val list = savedImagesFlow.first()
        return list.find { it.filePath == filePath }
    }

    suspend fun deleteSavedImage(id: String) {
        context.tulipDataStore.edit { preferences ->
            val currentList = parseSavedImages(preferences[savedImagesKey] ?: "[]").toMutableList()
            val itemToRemove = currentList.find { it.id == id }
            if (itemToRemove != null) {
                NeuralLineArtProcessor.evictCacheForPath(context, itemToRemove.filePath)
                val file = File(itemToRemove.filePath)
                if (file.exists()) file.delete()
                currentList.remove(itemToRemove)
                preferences[savedImagesKey] = serializeSavedImages(currentList)
            }
        }
    }

    fun parseSavedImages(jsonStr: String): List<SavedImage> {
        val list = mutableListOf<SavedImage>()
        try {
            val jsonArray = JSONArray(jsonStr)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val filePath = obj.getString("filePath")
                // Only include if file actually exists on disk
                if (File(filePath).exists()) {
                    val breakdownConfigJson = if (obj.has("breakdownConfigJson")) obj.getString("breakdownConfigJson") else null
                    val breakdownConfig = BreakdownConfig.fromJsonString(breakdownConfigJson)
                    val isBreakdownActive = obj.optBoolean("isBreakdownActive", false)
                    val activeBreakdownStep = obj.optInt("activeBreakdownStep", 1)

                    val imgScale = obj.optDouble("imgScale", 1.0).toFloat()
                    val imgRot = obj.optDouble("imgRot", 0.0).toFloat()
                    val imgX = obj.optDouble("imgX", 0.0).toFloat()
                    val imgY = obj.optDouble("imgY", 0.0).toFloat()
                    val imageTransform = Transform2D(scale = imgScale, rotationDegrees = imgRot, offset = Offset(imgX, imgY))

                    val teamScale = obj.optDouble("teamScale", 1.0).toFloat()
                    val teamRot = obj.optDouble("teamRot", 0.0).toFloat()
                    val teamX = obj.optDouble("teamX", 0.0).toFloat()
                    val teamY = obj.optDouble("teamY", 0.0).toFloat()
                    val teamTransform = Transform2D(scale = teamScale, rotationDegrees = teamRot, offset = Offset(teamX, teamY))

                    val imageOpacity = obj.optDouble("imageOpacity", 0.65).toFloat()
                    val isGridVisible = obj.optBoolean("isGridVisible", false)
                    val gridOpacity = obj.optDouble("gridOpacity", 0.40).toFloat()

                    val activeFilter = if (obj.has("activeFilterJson")) {
                        ActiveFilterState.fromJsonString(obj.getString("activeFilterJson"))
                    } else if (obj.has("activeFilterId")) {
                        val id = obj.getString("activeFilterId")
                        val valuesMap = mutableMapOf<String, Float>()
                        if (obj.has("activeFilterValues")) {
                            val valsObj = obj.getJSONObject("activeFilterValues")
                            val keys = valsObj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                valuesMap[k] = valsObj.optDouble(k, 0.0).toFloat()
                            }
                        }
                        ActiveFilterState(id, valuesMap)
                    } else null

                    val isFilterActive = if (obj.has("isFilterActive")) {
                        obj.optBoolean("isFilterActive", false)
                    } else {
                        activeFilter != null
                    }
                    val neuralLineArt = if (obj.has("neuralLineArtJson")) {
                        NeuralLineArtState.fromJsonString(obj.getString("neuralLineArtJson"))
                    } else {
                        NeuralLineArtState.DEFAULT
                    }
                    val normalizedModes = VisualModeRouter.normalizeLoadedFlags(
                        isBreakdownActive = isBreakdownActive,
                        isFilterActive = isFilterActive,
                        activeFilter = activeFilter,
                        neuralLineArt = neuralLineArt
                    )

                    list.add(
                        SavedImage(
                            id = obj.getString("id"),
                            filePath = filePath,
                            timestamp = obj.getLong("timestamp"),
                            displayName = obj.optString("displayName", "Saved Drawing"),
                            breakdownConfig = breakdownConfig,
                            isBreakdownActive = normalizedModes.isBreakdownActive,
                            activeBreakdownStep = activeBreakdownStep,
                            imageTransform = imageTransform,
                            teamTransform = teamTransform,
                            imageOpacity = imageOpacity,
                            isGridVisible = isGridVisible,
                            gridOpacity = gridOpacity,
                            activeFilter = normalizedModes.activeFilter,
                            isFilterActive = normalizedModes.isFilterActive,
                            neuralLineArt = normalizedModes.neuralLineArt
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // fallback gracefully if corrupted
        }
        return list
    }

    fun serializeSavedImages(list: List<SavedImage>): String {
        val array = JSONArray()
        for (item in list) {
            val obj = JSONObject().apply {
                put("id", item.id)
                put("filePath", item.filePath)
                put("timestamp", item.timestamp)
                put("displayName", item.displayName)
                put("breakdownConfigJson", item.breakdownConfig.toJsonString())
                put("isBreakdownActive", item.isBreakdownActive)
                put("activeBreakdownStep", item.activeBreakdownStep)
                put("imgScale", item.imageTransform.scale.toDouble())
                put("imgRot", item.imageTransform.rotationDegrees.toDouble())
                put("imgX", item.imageTransform.offset.x.toDouble())
                put("imgY", item.imageTransform.offset.y.toDouble())
                put("teamScale", item.teamTransform.scale.toDouble())
                put("teamRot", item.teamTransform.rotationDegrees.toDouble())
                put("teamX", item.teamTransform.offset.x.toDouble())
                put("teamY", item.teamTransform.offset.y.toDouble())
                put("imageOpacity", item.imageOpacity.toDouble())
                put("isGridVisible", item.isGridVisible)
                put("gridOpacity", item.gridOpacity.toDouble())
                put("isFilterActive", item.isFilterActive)
                put("neuralLineArtJson", item.neuralLineArt.toJsonString())
                if (item.activeFilter != null) {
                    put("activeFilterJson", item.activeFilter.toJsonString())
                    put("activeFilterId", item.activeFilter.filterId)
                    val valsObj = JSONObject()
                    item.activeFilter.values.forEach { (k, v) ->
                        valsObj.put(k, v.toDouble())
                    }
                    put("activeFilterValues", valsObj)
                }
            }
            array.put(obj)
        }
        return array.toString()
    }
}
