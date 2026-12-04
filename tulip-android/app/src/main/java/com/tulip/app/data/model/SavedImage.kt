package com.tulip.app.data.model

data class SavedImage(
    val id: String,
    val filePath: String,
    val timestamp: Long,
    val displayName: String,
    val breakdownConfig: BreakdownConfig = BreakdownConfig.DEFAULT,
    val isBreakdownActive: Boolean = false,
    val activeBreakdownStep: Int = 1,
    val imageTransform: Transform2D = Transform2D(),
    val teamTransform: Transform2D = Transform2D(),
    val imageOpacity: Float = 0.65f,
    val isGridVisible: Boolean = false,
    val gridOpacity: Float = 0.40f,
    val activeFilter: ActiveFilterState? = null,
    val isFilterActive: Boolean = false,
    val neuralLineArt: NeuralLineArtState = NeuralLineArtState()
)
