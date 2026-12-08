package com.tulip.app

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.ui.breakdown.BreakdownScreen
import com.tulip.app.ui.breakdown.BreakdownViewModel
import com.tulip.app.ui.components.PermissionDeniedScreen
import com.tulip.app.ui.editor.EditorScreen
import com.tulip.app.ui.editor.EditorViewModel
import com.tulip.app.ui.filter.FilterScreen
import com.tulip.app.ui.filter.FilterViewModel
import com.tulip.app.ui.home.HomeScreen
import com.tulip.app.ui.home.HomeViewModel
import com.tulip.app.ui.home.SavedDrawingsScreen
import com.tulip.app.ui.neurallineart.NeuralLineArtScreen
import com.tulip.app.ui.neurallineart.NeuralLineArtViewModel
import com.tulip.app.ui.settings.SettingsScreen
import com.tulip.app.ui.settings.SettingsViewModel
import com.tulip.app.ui.theme.TulipTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Screen {
    HOME,
    SAVED_DRAWINGS,
    EDITOR,
    PERMISSION_DENIED,
    FILTER,
    BREAKDOWN,
    NEURAL_LINE_ART,
    SETTINGS
}

@Composable
fun TulipApp(
    modifier: Modifier = Modifier,
    editorViewModel: EditorViewModel = viewModel(),
    sharedImageEventFlow: StateFlow<SharedImageEvent?> = remember { MutableStateFlow(null) },
    onSharedImageConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    var currentScreen by remember { mutableStateOf(Screen.HOME) }
    var settingsReturnScreen by remember { mutableStateOf(Screen.HOME) }
    var activeImagePath by remember { mutableStateOf<String?>(null) }

    val settings by remember(context) {
        TulipSettingsRepository.getInstance(context).settings
    }.collectAsState()

    val homeViewModel: HomeViewModel = viewModel()
    val filterViewModel: FilterViewModel = viewModel()
    val breakdownViewModel: BreakdownViewModel = viewModel()
    val neuralLineArtViewModel: NeuralLineArtViewModel = viewModel()
    val settingsViewModel: SettingsViewModel = viewModel()

    // Camera permission request launcher
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            currentScreen = Screen.EDITOR
        } else {
            currentScreen = Screen.PERMISSION_DENIED
        }
    }

    // Function to proceed to Editor with an image path
    val onProceedWithImage = { imagePath: String ->
        activeImagePath = imagePath
        val hasCameraPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCameraPermission) {
            currentScreen = Screen.EDITOR
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val incomingSharedEvent by sharedImageEventFlow.collectAsState()
    LaunchedEffect(incomingSharedEvent?.id) {
        val event = incomingSharedEvent ?: return@LaunchedEffect
        onSharedImageConsumed()
        homeViewModel.importImageFromUri(
            uri = event.uri,
            onError = {
                Toast.makeText(context, "Could not open shared image", Toast.LENGTH_SHORT).show()
            },
            onSaved = { savedPath ->
                onProceedWithImage(savedPath)
            }
        )
    }

    // Unified Back handling (auto-apply sub-screens on exit)
    BackHandler(enabled = currentScreen != Screen.HOME) {
        when (currentScreen) {
            Screen.FILTER -> {
                editorViewModel.onApplyFilter(filterViewModel.getCommittedFilter())
                currentScreen = Screen.EDITOR
            }
            Screen.BREAKDOWN -> {
                editorViewModel.applyBreakdown(breakdownViewModel.uiState.value.stagedConfig)
                currentScreen = Screen.EDITOR
            }
            Screen.NEURAL_LINE_ART -> {
                val nlaState = neuralLineArtViewModel.uiState.value
                val contour = nlaState.contourBitmap
                if (nlaState.selectedStyleId != null && contour != null) {
                    editorViewModel.onApplyNeuralLineArt(
                        neuralLineArtViewModel.getCommittedState(),
                        contour
                    )
                }
                currentScreen = Screen.EDITOR
            }
            Screen.SETTINGS -> currentScreen = settingsReturnScreen
            Screen.EDITOR -> {
                editorViewModel.onExitToHome()
                currentScreen = Screen.HOME
            }
            Screen.SAVED_DRAWINGS, Screen.PERMISSION_DENIED -> currentScreen = Screen.HOME
            Screen.HOME -> Unit
        }
    }

    // Phase G1: Keep screen on whenever Editor, Filter, Breakdown, or Neural Line Art screen is active
    // and user has Keep Screen Awake enabled in Settings.
    com.tulip.app.util.KeepScreenOnEffect(
        keepOn = settings.keepScreenAwake && com.tulip.app.util.shouldKeepScreenOn(currentScreen)
    )

    val activeTheme = com.tulip.app.data.model.TulipTheme.fromId(settings.themeId)
    val isReducedMotion = com.tulip.app.ui.filter.rememberIsReducedMotion()

    TulipTheme(theme = activeTheme) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            AnimatedContent(
                targetState = currentScreen,
                contentKey = { it },
                transitionSpec = {
                    if (isReducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        fadeIn(tween(180, easing = FastOutSlowInEasing))
                            .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                    }
                },
                label = "screenTransition"
            ) { targetScreen ->
                when (targetScreen) {
                Screen.HOME -> {
                    HomeScreen(
                        viewModel = homeViewModel,
                        onImageReady = onProceedWithImage,
                        onOpenSavedDrawings = {
                            currentScreen = Screen.SAVED_DRAWINGS
                        },
                        onOpenSettings = {
                            settingsReturnScreen = Screen.HOME
                            currentScreen = Screen.SETTINGS
                        }
                    )
                }

                Screen.SAVED_DRAWINGS -> {
                    val savedImages by homeViewModel.savedImages.collectAsState()
                    SavedDrawingsScreen(
                        images = savedImages,
                        onSelectImage = onProceedWithImage,
                        onDeleteImage = { id ->
                            homeViewModel.deleteImage(id)
                        },
                        onBack = {
                            currentScreen = Screen.HOME
                        }
                    )
                }

                Screen.PERMISSION_DENIED -> {
                    PermissionDeniedScreen(
                        onRequestPermission = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onBackToHome = {
                            currentScreen = Screen.HOME
                        }
                    )
                }

                Screen.EDITOR -> {
                    EditorScreen(
                        imagePath = activeImagePath ?: "",
                        viewModel = editorViewModel,
                        onBack = {
                            editorViewModel.onExitToHome()
                            currentScreen = Screen.HOME
                        },
                        onNavigateToFilter = {
                            val editorState = editorViewModel.uiState.value
                            val sourceBmp = editorState.referenceBitmap
                            filterViewModel.initialize(
                                rawBitmap = sourceBmp,
                                initialActiveFilter = editorState.activeFilter,
                                cachedGuideBitmap = editorState.sketchGuideBitmap,
                                onGuideComputed = { guideBmp ->
                                    editorViewModel.setSketchGuideBitmap(sourceBmp, guideBmp)
                                }
                            )
                            currentScreen = Screen.FILTER
                        },
                        onNavigateToBreakdown = {
                            val editorState = editorViewModel.uiState.value
                            breakdownViewModel.initialize(
                                committedConfig = editorState.breakdownConfig,
                                cachedSmoothedBitmap = editorState.breakdownState.smoothedBitmap,
                                referenceBitmap = editorState.referenceBitmap,
                                onSmoothingComputed = { bmp ->
                                    editorViewModel.setSmoothedBitmap(bmp)
                                }
                            )
                            currentScreen = Screen.BREAKDOWN
                        },
                        onNavigateToNeuralLineArt = {
                            val editorState = editorViewModel.uiState.value
                            val sourceBmp = editorState.referenceBitmap
                            neuralLineArtViewModel.initialize(
                                rawBitmap = sourceBmp,
                                imagePath = editorState.imagePath,
                                committedState = editorState.neuralLineArtState,
                                cachedContourBitmap = editorState.neuralLineArtContourBitmap,
                                onContourComputed = { expectedBmp, contourBmp ->
                                    editorViewModel.setNeuralLineArtContourBitmap(expectedBmp, contourBmp)
                                }
                            )
                            currentScreen = Screen.NEURAL_LINE_ART
                        }
                    )
                }

                Screen.FILTER -> {
                    val editorState by editorViewModel.uiState.collectAsState()
                    FilterScreen(
                        viewModel = filterViewModel,
                        referenceBitmap = editorState.referenceBitmap,
                        onBack = {
                            val committed = filterViewModel.getCommittedFilter()
                            editorViewModel.onApplyFilter(committed)
                            currentScreen = Screen.EDITOR
                        }
                    )
                }

                Screen.BREAKDOWN -> {
                    val editorState by editorViewModel.uiState.collectAsState()
                    BreakdownScreen(
                        viewModel = breakdownViewModel,
                        referenceBitmap = editorState.referenceBitmap,
                        onBack = {
                            editorViewModel.applyBreakdown(breakdownViewModel.uiState.value.stagedConfig)
                            currentScreen = Screen.EDITOR
                        }
                    )
                }

                Screen.NEURAL_LINE_ART -> {
                    val editorState by editorViewModel.uiState.collectAsState()
                    NeuralLineArtScreen(
                        viewModel = neuralLineArtViewModel,
                        referenceBitmap = editorState.referenceBitmap,
                        onBack = {
                            currentScreen = Screen.EDITOR
                        },
                        onApply = {
                            val nlaState = neuralLineArtViewModel.uiState.value
                            val contour = nlaState.contourBitmap
                            if (nlaState.selectedStyleId != null && contour != null) {
                                editorViewModel.onApplyNeuralLineArt(
                                    neuralLineArtViewModel.getCommittedState(),
                                    contour
                                )
                            }
                            currentScreen = Screen.EDITOR
                        }
                    )
                }

                Screen.SETTINGS -> {
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        onBack = {
                            currentScreen = settingsReturnScreen
                        }
                    )
                }
                }
            }
        }
    }
}
