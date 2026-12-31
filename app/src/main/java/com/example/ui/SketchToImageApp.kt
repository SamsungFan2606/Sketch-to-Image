package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.GeneratedSlotState
import com.example.model.StudioMode
import com.example.ui.components.AmbientBackground
import com.example.ui.components.BottomControlsBar
import com.example.ui.components.CloudflareConnectScreen
import com.example.ui.components.DrawingCanvas
import com.example.ui.components.FloatingPenToolPanel
import com.example.ui.components.ResultsCarousel
import com.example.ui.components.TopActionBar
import com.example.ui.theme.GalaxyAiMint
import com.example.ui.theme.GlassBorderLight
import com.example.ui.theme.GlassMenuDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftWhite

@Composable
fun SketchToImageApp(
    viewModel: SketchViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.setCustomBackgroundUri(uri)
        }
    }

    BackHandler(
        enabled = uiState.isCloudflareConnected &&
            (uiState.mode == StudioMode.RESULTS || uiState.isToolPanelOpen)
    ) {
        if (uiState.isToolPanelOpen) {
            viewModel.toggleToolPanel(false)
        } else {
            viewModel.backToDrawing()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { event ->
            when (event) {
                is UiFeedback.Message -> {
                    val text = if (event.formatArgs.isEmpty()) {
                        context.getString(event.resId)
                    } else {
                        context.getString(event.resId, *event.formatArgs.toTypedArray())
                    }
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = text,
                        duration = SnackbarDuration.Short
                    )
                }
            }
        }
    }

    val currentSlotReady = uiState.generatedSlots
        .getOrNull(uiState.activeResultPage)
        ?.state is GeneratedSlotState.Ready

    Box(modifier = Modifier.fillMaxSize()) {
        // Shared full-bleed blurred green ambient wallpaper matching One UI Screenshots
        AmbientBackground(customBackgroundUri = uiState.customBackgroundUri)

        AnimatedContent(
            targetState = uiState.isCloudflareConnected,
            transitionSpec = {
                fadeIn(animationSpec = tween(280)) togetherWith fadeOut(animationSpec = tween(220))
            },
            label = "auth_gate_transition",
            modifier = Modifier.fillMaxSize()
        ) { connected ->
            if (!connected) {
                CloudflareConnectScreen(
                    isAuthenticating = uiState.isAuthenticating,
                    errorMessage = uiState.authErrorMessage,
                    onConnectClick = { viewModel.startCloudflareOAuth(context) },
                    onCancelClick = viewModel::cancelCloudflareOAuth
                )
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = uiState.mode,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(260)) togetherWith fadeOut(animationSpec = tween(220))
                        },
                        label = "studio_mode_transition",
                        modifier = Modifier.fillMaxSize()
                    ) { mode ->
                        when (mode) {
                            StudioMode.DRAWING -> {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    DrawingCanvas(
                                        strokes = uiState.strokes,
                                        strokeWidthDp = uiState.strokeWidthDp,
                                        onCanvasSizeChanged = viewModel::updateCanvasSize,
                                        onStartStroke = viewModel::startStroke,
                                        onAppendStrokePoint = viewModel::appendStrokePoint,
                                        onEndStroke = viewModel::endStroke
                                    )

                                    FloatingPenToolPanel(
                                        visible = uiState.isToolPanelOpen,
                                        activeColor = uiState.activeColor,
                                        isEraserActive = uiState.isEraserActive,
                                        strokeWidthDp = uiState.strokeWidthDp,
                                        canClear = uiState.hasStrokes,
                                        onSelectColor = viewModel::selectPenColor,
                                        onSelectEraser = viewModel::selectEraser,
                                        onChangeStrokeWidth = viewModel::updateStrokeWidthDp,
                                        onClear = viewModel::clearSketch,
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .statusBarsPadding()
                                            .padding(top = 56.dp)
                                    )

                                    BottomControlsBar(
                                        selectedStyle = uiState.selectedStyle,
                                        detectionMode = uiState.detectionMode,
                                        isStyleMenuOpen = uiState.isStyleMenuOpen,
                                        hasStrokes = uiState.hasStrokes,
                                        onSelectDetectionMode = viewModel::selectDetectionMode,
                                        onToggleStyleMenu = viewModel::toggleStyleMenu,
                                        onSelectStyle = viewModel::selectStyle,
                                        onGenerateClick = viewModel::generateImages,
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .navigationBarsPadding()
                                    )
                                }
                            }

                            StudioMode.RESULTS -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .statusBarsPadding()
                                        .navigationBarsPadding()
                                        .padding(top = 56.dp)
                                ) {
                                    ResultsCarousel(
                                        slots = uiState.generatedSlots,
                                        activePage = uiState.activeResultPage,
                                        showWatermark = uiState.showWatermark,
                                        onPageChanged = viewModel::setActiveResultPage,
                                        onRetrySlot = viewModel::retrySlot,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }

                    TopActionBar(
                        mode = uiState.mode,
                        canUndo = uiState.canUndo,
                        canRedo = uiState.canRedo,
                        hasReadyImages = uiState.readyCount > 0,
                        isCurrentImageReady = currentSlotReady,
                        isCurrentJustSaved = uiState.lastDownloadedPage == uiState.activeResultPage,
                        showWatermark = uiState.showWatermark,
                        hasCustomBackground = uiState.customBackgroundUri != null,
                        isToolPanelOpen = uiState.isToolPanelOpen,
                        activeAccountId = uiState.accountId,
                        activeAccountName = uiState.accountName,
                        availableAccounts = uiState.availableAccounts,
                        onToggleToolPanel = { viewModel.toggleToolPanel() },
                        onCircularArrowClick = {
                            if (uiState.mode == StudioMode.RESULTS) {
                                viewModel.regenerateAll()
                            } else {
                                viewModel.undo()
                            }
                        },
                        onDownloadClick = { viewModel.downloadCurrentImage(context) },
                        onCloseClick = viewModel::requestClose,
                        onUndo = viewModel::undo,
                        onRedo = viewModel::redo,
                        onClearSketch = viewModel::clearSketch,
                        onSaveAll = { viewModel.downloadAllImages(context) },
                        onShareCurrent = { viewModel.shareCurrentImage(context) },
                        onBackToSketch = viewModel::backToDrawing,
                        onToggleWatermark = viewModel::toggleWatermark,
                        onChooseBackground = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onResetBackground = { viewModel.setCustomBackgroundUri(null) },
                        onSwitchAccount = viewModel::switchAccount,
                        onDisconnectCloudflare = viewModel::disconnectCloudflare,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                    )
                }
            }
        }

        // One UI frosted pill Snackbar feedback
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (uiState.isCloudflareConnected && uiState.mode == StudioMode.DRAWING) 178.dp else 72.dp)
                .padding(horizontal = 24.dp)
        ) { data ->
            Surface(
                shape = RoundedCornerShape(50),
                color = GlassMenuDark,
                border = BorderStroke(0.75.dp, GlassBorderLight),
                shadowElevation = 8.dp
            ) {
                Snackbar(
                    snackbarData = data,
                    containerColor = GlassMenuDark,
                    contentColor = PureWhite,
                    shape = RoundedCornerShape(50)
                )
            }
        }

        if (uiState.showDiscardDialog) {
            AlertDialog(
                onDismissRequest = viewModel::dismissDiscardDialog,
                containerColor = GlassMenuDark,
                shape = RoundedCornerShape(28.dp),
                title = {
                    Text(
                        text = stringResource(R.string.discard_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = PureWhite
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.discard_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SoftWhite
                    )
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissDiscardDialog) {
                        Text(text = stringResource(R.string.keep), color = SoftWhite)
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::confirmDiscardAll) {
                        Text(text = stringResource(R.string.discard_confirm), color = GalaxyAiMint)
                    }
                }
            )
        }
    }
}
