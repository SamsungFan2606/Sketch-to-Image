package com.example.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.content.Intent
import com.example.MainActivity
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.CloudflareAccount
import com.example.data.CloudflareAuthManager
import com.example.data.GenerationResult
import com.example.data.MediaStoreSaver
import com.example.data.OAuthCallbackResult
import com.example.data.SketchImageGenerator
import com.example.data.VisionResult
import com.example.model.AiErrorKind
import com.example.model.ArtStyle
import com.example.model.DetectionMode
import com.example.model.DrawStroke
import com.example.model.GENERATED_IMAGE_COUNT
import com.example.model.GeneratedSlot
import com.example.model.GeneratedSlotState
import com.example.model.SketchUiState
import com.example.model.StrokePoint
import com.example.model.StudioMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

sealed interface UiFeedback {
    data class Message(@StringRes val resId: Int, val formatArgs: List<Any> = emptyList()) : UiFeedback
}

class SketchViewModel(application: Application) : AndroidViewModel(application) {

    private val authManager = CloudflareAuthManager(application)
    private val generator = SketchImageGenerator()

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<SketchUiState> = _uiState.asStateFlow()

    private val _feedback = MutableSharedFlow<UiFeedback>(extraBufferCapacity = 8)
    val feedback: SharedFlow<UiFeedback> = _feedback.asSharedFlow()

    private var activeStroke: DrawStroke? = null
    private var lastSketchBitmap: Bitmap? = null
    private var lastSketchDescription: String? = null
    private var canvasWidth: Float = 0f
    private var canvasHeight: Float = 0f
    private var generationJob: Job? = null
    private var downloadIndicatorJob: Job? = null
    private var oauthWaitJob: Job? = null

    private fun loadInitialState(): SketchUiState {
        val session = authManager.getCurrentSession()
        return if (session != null) {
            SketchUiState(
                isCloudflareConnected = true,
                accountId = session.accountId,
                accountName = session.accountName,
                availableAccounts = session.availableAccounts
            )
        } else {
            SketchUiState(isCloudflareConnected = false)
        }
    }

    fun startCloudflareOAuth(context: Context) {
        oauthWaitJob?.cancel()
        authManager.cancelLoopbackListener()
        _uiState.update { it.copy(isAuthenticating = true, authErrorMessage = null) }

        oauthWaitJob = viewModelScope.launch {
            val prepared = try {
                withContext(Dispatchers.IO) {
                    authManager.prepareOAuthSession()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isAuthenticating = false,
                        authErrorMessage = e.localizedMessage ?: context.getString(R.string.cf_browser_error)
                    )
                }
                return@launch
            }

            val (browserIntent, serverSocket) = prepared
            try {
                context.startActivity(browserIntent)
            } catch (e: Exception) {
                authManager.cancelLoopbackListener()
                _uiState.update {
                    it.copy(
                        isAuthenticating = false,
                        authErrorMessage = e.localizedMessage ?: context.getString(R.string.cf_browser_error)
                    )
                }
                return@launch
            }

            try {
                when (val result = authManager.awaitCallbackAndExchange(serverSocket)) {
                    is OAuthCallbackResult.Success -> {
                        val session = result.session
                        _uiState.update {
                            it.copy(
                                isCloudflareConnected = true,
                                isAuthenticating = false,
                                authErrorMessage = null,
                                accountId = session.accountId,
                                accountName = session.accountName,
                                availableAccounts = session.availableAccounts
                            )
                        }
                        runCatching {
                            val bringFront = Intent(getApplication(), MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            }
                            getApplication<Application>().startActivity(bringFront)
                        }
                        _feedback.tryEmit(UiFeedback.Message(R.string.cf_connected_toast, listOf(session.accountName)))
                    }
                    is OAuthCallbackResult.Error -> {
                        _uiState.update {
                            it.copy(
                                isCloudflareConnected = false,
                                isAuthenticating = false,
                                authErrorMessage = result.message
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun cancelCloudflareOAuth() {
        oauthWaitJob?.cancel()
        oauthWaitJob = null
        authManager.cancelLoopbackListener()
        _uiState.update { it.copy(isAuthenticating = false) }
    }

    override fun onCleared() {
        super.onCleared()
        authManager.cancelLoopbackListener()
    }

    fun switchAccount(account: CloudflareAccount) {
        val updated = authManager.switchAccount(account) ?: return
        _uiState.update {
            it.copy(
                accountId = updated.accountId,
                accountName = updated.accountName
            )
        }
        _feedback.tryEmit(UiFeedback.Message(R.string.cf_connected_toast, listOf(updated.accountName)))
    }

    fun disconnectCloudflare() {
        generationJob?.cancel()
        viewModelScope.launch {
            authManager.revokeAndSignOut()
            lastSketchBitmap = null
            lastSketchDescription = null
            activeStroke = null
            _uiState.update {
                SketchUiState(
                    isCloudflareConnected = false,
                    selectedStyle = it.selectedStyle,
                    showWatermark = it.showWatermark
                )
            }
        }
    }

    fun updateCanvasSize(width: Float, height: Float) {
        if (width > 0f && height > 0f) {
            canvasWidth = width
            canvasHeight = height
        }
    }

    fun startStroke(point: StrokePoint, strokeWidthPx: Float) {
        val state = _uiState.value
        if (state.isToolPanelOpen || state.isStyleMenuOpen) {
            _uiState.update { it.copy(isToolPanelOpen = false, isStyleMenuOpen = false) }
        }
        val stroke = DrawStroke(
            points = listOf(point),
            color = state.activeColor,
            strokeWidthPx = strokeWidthPx,
            isEraser = state.isEraserActive
        )
        activeStroke = stroke
        _uiState.update {
            it.copy(
                strokes = it.strokes + stroke,
                redoStack = emptyList()
            )
        }
    }

    fun appendStrokePoint(point: StrokePoint) {
        val current = activeStroke ?: return
        val updated = current.copy(points = current.points + point)
        activeStroke = updated
        _uiState.update { state ->
            if (state.strokes.isEmpty()) return@update state
            val list = state.strokes.toMutableList()
            list[list.lastIndex] = updated
            state.copy(strokes = list)
        }
    }

    fun endStroke() {
        activeStroke = null
    }

    fun undo() {
        _uiState.update { state ->
            if (state.strokes.isEmpty()) return@update state
            val popped = state.strokes.last()
            state.copy(
                strokes = state.strokes.dropLast(1),
                redoStack = state.redoStack + popped
            )
        }
    }

    fun redo() {
        _uiState.update { state ->
            if (state.redoStack.isEmpty()) return@update state
            val restored = state.redoStack.last()
            state.copy(
                strokes = state.strokes + restored,
                redoStack = state.redoStack.dropLast(1)
            )
        }
    }

    fun clearSketch() {
        activeStroke = null
        lastSketchDescription = null
        _uiState.update {
            it.copy(
                strokes = emptyList(),
                redoStack = emptyList(),
                isToolPanelOpen = false
            )
        }
    }

    fun selectStyle(style: ArtStyle) {
        _uiState.update { it.copy(selectedStyle = style, isStyleMenuOpen = false) }
    }

    fun selectDetectionMode(mode: DetectionMode) {
        if (_uiState.value.detectionMode != mode) {
            lastSketchDescription = null
            _uiState.update { it.copy(detectionMode = mode) }
        }
    }

    fun toggleStyleMenu(open: Boolean? = null) {
        _uiState.update {
            val target = open ?: !it.isStyleMenuOpen
            it.copy(isStyleMenuOpen = target, isToolPanelOpen = false)
        }
    }

    fun toggleToolPanel(open: Boolean? = null) {
        _uiState.update {
            val target = open ?: !it.isToolPanelOpen
            it.copy(isToolPanelOpen = target, isStyleMenuOpen = false)
        }
    }

    fun selectPenColor(color: Color) {
        _uiState.update { it.copy(activeColor = color, isEraserActive = false) }
    }

    fun selectEraser(eraser: Boolean) {
        _uiState.update { it.copy(isEraserActive = eraser) }
    }

    fun updateStrokeWidthDp(widthDp: Float) {
        _uiState.update { it.copy(strokeWidthDp = widthDp.coerceIn(2f, 24f)) }
    }

    fun toggleWatermark() {
        _uiState.update { it.copy(showWatermark = !it.showWatermark) }
    }

    fun setCustomBackgroundUri(uri: Uri?) {
        _uiState.update { it.copy(customBackgroundUri = uri) }
    }

    fun setActiveResultPage(page: Int) {
        _uiState.update { it.copy(activeResultPage = page.coerceIn(0, GENERATED_IMAGE_COUNT - 1)) }
    }

    fun requestClose() {
        val state = _uiState.value
        if (state.mode == StudioMode.RESULTS) {
            backToDrawing()
        } else if (state.hasStrokes) {
            _uiState.update { it.copy(showDiscardDialog = true) }
        }
    }

    fun dismissDiscardDialog() {
        _uiState.update { it.copy(showDiscardDialog = false) }
    }

    fun confirmDiscardAll() {
        generationJob?.cancel()
        activeStroke = null
        lastSketchBitmap = null
        lastSketchDescription = null
        _uiState.update {
            it.copy(
                mode = StudioMode.DRAWING,
                strokes = emptyList(),
                redoStack = emptyList(),
                generatedSlots = emptyList(),
                activeResultPage = 0,
                showDiscardDialog = false,
                isGeneratingAny = false,
                isToolPanelOpen = false,
                isStyleMenuOpen = false
            )
        }
    }

    fun backToDrawing() {
        _uiState.update {
            it.copy(
                mode = StudioMode.DRAWING,
                isStyleMenuOpen = false,
                isToolPanelOpen = false
            )
        }
    }

    fun generateImages() {
        val state = _uiState.value
        if (!state.hasStrokes) {
            _feedback.tryEmit(UiFeedback.Message(R.string.msg_draw_first))
            return
        }

        val sketchBitmap = generator.renderSketchBitmap(
            strokes = state.strokes,
            canvasWidth = canvasWidth.takeIf { it > 0f } ?: 1080f,
            canvasHeight = canvasHeight.takeIf { it > 0f } ?: 1920f
        )
        lastSketchBitmap = sketchBitmap
        lastSketchDescription = null

        launchFiveVariations(sketchBitmap, state.selectedStyle)
    }

    fun regenerateAll() {
        val sketchBitmap = lastSketchBitmap ?: run {
            generateImages()
            return
        }
        launchFiveVariations(sketchBitmap, _uiState.value.selectedStyle)
    }

    fun retrySlot(index: Int) {
        val sketchBitmap = lastSketchBitmap ?: return
        val style = _uiState.value.selectedStyle
        val detectionMode = _uiState.value.detectionMode

        _uiState.update { state ->
            val updated = state.generatedSlots.toMutableList()
            if (index in updated.indices) {
                updated[index] = GeneratedSlot(index, GeneratedSlotState.Loading)
            }
            state.copy(generatedSlots = updated, isGeneratingAny = true)
        }

        viewModelScope.launch {
            val session = authManager.getValidSession()
            if (session == null) {
                handleAuthExpired()
                return@launch
            }

            var description = lastSketchDescription
            if (description == null) {
                when (val vision = generator.describeSketch(
                    sketchBitmap = sketchBitmap,
                    detectionMode = detectionMode,
                    session = session,
                    onRefreshSession = { authManager.getValidSession(forceRefresh = true) }
                )) {
                    is VisionResult.Success -> {
                        description = vision.description
                        lastSketchDescription = description
                    }
                    is VisionResult.Failure -> {
                        if (vision.errorKind == AiErrorKind.AUTH) {
                            handleAuthExpired(vision.message)
                            return@launch
                        }
                        if (vision.errorKind == AiErrorKind.QUOTA) {
                            applySlotResult(index, GenerationResult.Failure(vision.message, vision.errorKind))
                            _uiState.update { state ->
                                state.copy(isGeneratingAny = state.generatedSlots.any { it.state is GeneratedSlotState.Loading })
                            }
                            return@launch
                        }
                    }
                }
            }

            val activeSession = authManager.getValidSession() ?: session
            val result = generator.generateVariation(
                sketchBitmap = sketchBitmap,
                sketchDescription = description,
                style = style,
                detectionMode = detectionMode,
                variationIndex = index,
                session = activeSession,
                onRefreshSession = { authManager.getValidSession(forceRefresh = true) }
            )
            applySlotResult(index, result)
            if (result is GenerationResult.Failure && result.errorKind == AiErrorKind.AUTH) {
                handleAuthExpired(result.message)
                return@launch
            }
            _uiState.update { state ->
                state.copy(
                    isGeneratingAny = state.generatedSlots.any { it.state is GeneratedSlotState.Loading }
                )
            }
        }
    }

    private fun launchFiveVariations(
        sketchBitmap: Bitmap,
        style: ArtStyle
    ) {
        generationJob?.cancel()
        val initialSlots = (0 until GENERATED_IMAGE_COUNT).map { index ->
            GeneratedSlot(index, GeneratedSlotState.Loading)
        }

        _uiState.update {
            it.copy(
                mode = StudioMode.RESULTS,
                generatedSlots = initialSlots,
                activeResultPage = 0,
                isGeneratingAny = true,
                isToolPanelOpen = false,
                isStyleMenuOpen = false,
                lastDownloadedPage = null
            )
        }

        generationJob = viewModelScope.launch {
            try {
                val session = authManager.getValidSession()
                if (session == null) {
                    handleAuthExpired()
                    return@launch
                }

                val detectionMode = _uiState.value.detectionMode
                // Step 1: Analyze sketch once with Llama 3.2 Vision for strong semantic grounding
                var sketchDescription = lastSketchDescription
                if (sketchDescription == null) {
                    when (val vision = generator.describeSketch(
                        sketchBitmap = sketchBitmap,
                        detectionMode = detectionMode,
                        session = session,
                        onRefreshSession = { authManager.getValidSession(forceRefresh = true) }
                    )) {
                        is VisionResult.Success -> {
                            sketchDescription = vision.description
                            lastSketchDescription = sketchDescription
                        }
                        is VisionResult.Failure -> {
                            if (vision.errorKind == AiErrorKind.AUTH) {
                                handleAuthExpired(vision.message)
                                return@launch
                            }
                            if (vision.errorKind == AiErrorKind.QUOTA) {
                                (0 until GENERATED_IMAGE_COUNT).forEach { idx ->
                                    applySlotResult(idx, GenerationResult.Failure(vision.message, vision.errorKind))
                                }
                                _feedback.tryEmit(UiFeedback.Message(R.string.msg_quota_exceeded))
                                return@launch
                            }
                            // For transient/generic vision failures, continue with input_image_0 alone
                        }
                    }
                }

                // Step 2: Generate 5 unique FLUX.2 dev variations guided by Vision + input_image_0
                val semaphore = Semaphore(2)
                val results = (0 until GENERATED_IMAGE_COUNT).map { index ->
                    async {
                        semaphore.withPermit {
                            val activeSession = authManager.getValidSession() ?: session
                            val result = generator.generateVariation(
                                sketchBitmap = sketchBitmap,
                                sketchDescription = sketchDescription,
                                style = style,
                                detectionMode = detectionMode,
                                variationIndex = index,
                                session = activeSession,
                                onRefreshSession = { authManager.getValidSession(forceRefresh = true) }
                            )
                            applySlotResult(index, result)
                            result
                        }
                    }
                }.awaitAll()

                val failedCount = results.count { it is GenerationResult.Failure }
                if (failedCount == GENERATED_IMAGE_COUNT) {
                    val firstError = results.filterIsInstance<GenerationResult.Failure>().firstOrNull()
                    if (firstError?.errorKind == AiErrorKind.AUTH) {
                        handleAuthExpired(firstError.message)
                    } else {
                        val msgRes = when (firstError?.errorKind) {
                            AiErrorKind.QUOTA -> R.string.msg_quota_exceeded
                            AiErrorKind.TIMEOUT -> R.string.msg_generation_timeout
                            else -> R.string.msg_generation_error
                        }
                        _feedback.tryEmit(UiFeedback.Message(msgRes))
                    }
                } else if (failedCount > 0) {
                    _feedback.tryEmit(
                        UiFeedback.Message(
                            R.string.error_some_failed,
                            listOf(failedCount, GENERATED_IMAGE_COUNT)
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _uiState.update { it.copy(isGeneratingAny = false) }
            }
        }
    }

    private fun handleAuthExpired(detail: String? = null) {
        val base = getApplication<Application>().getString(R.string.cf_session_expired)
        val combined = if (!detail.isNullOrBlank()) "$base\n($detail)" else base
        _feedback.tryEmit(UiFeedback.Message(R.string.cf_session_expired))
        _uiState.update {
            it.copy(
                isCloudflareConnected = false,
                isGeneratingAny = false,
                authErrorMessage = combined
            )
        }
    }

    private fun applySlotResult(index: Int, result: GenerationResult) {
        val nextState = when (result) {
            is GenerationResult.Success -> GeneratedSlotState.Ready(result.bitmap)
            is GenerationResult.Failure -> GeneratedSlotState.Error(result.message, result.errorKind)
        }
        _uiState.update { state ->
            val updated = state.generatedSlots.toMutableList()
            if (index in updated.indices) {
                updated[index] = GeneratedSlot(index, nextState)
            }
            state.copy(generatedSlots = updated)
        }
    }

    fun downloadCurrentImage(context: Context) {
        val state = _uiState.value
        if (state.mode == StudioMode.DRAWING) {
            if (!state.hasStrokes) {
                _feedback.tryEmit(UiFeedback.Message(R.string.msg_draw_first))
                return
            }
            viewModelScope.launch {
                val bitmap = generator.renderSketchBitmap(
                    strokes = state.strokes,
                    canvasWidth = canvasWidth.takeIf { it > 0f } ?: 1080f,
                    canvasHeight = canvasHeight.takeIf { it > 0f } ?: 1920f
                )
                val saved = MediaStoreSaver.saveBitmapToGallery(
                    context = context,
                    bitmap = bitmap,
                    includeWatermark = false,
                    suffix = "sketch"
                )
                _feedback.tryEmit(
                    UiFeedback.Message(if (saved) R.string.msg_saved_image else R.string.msg_save_failed)
                )
            }
            return
        }

        val page = state.activeResultPage
        val slot = state.generatedSlots.getOrNull(page)?.state
        if (slot is GeneratedSlotState.Ready) {
            viewModelScope.launch {
                val saved = MediaStoreSaver.saveBitmapToGallery(
                    context = context,
                    bitmap = slot.bitmap,
                    includeWatermark = state.showWatermark,
                    suffix = "v${page + 1}"
                )
                if (saved) {
                    _feedback.tryEmit(UiFeedback.Message(R.string.msg_saved_image))
                    flashDownloadCheckmark(page)
                } else {
                    _feedback.tryEmit(UiFeedback.Message(R.string.msg_save_failed))
                }
            }
        } else {
            _feedback.tryEmit(UiFeedback.Message(R.string.msg_save_failed))
        }
    }

    fun downloadAllImages(context: Context) {
        val state = _uiState.value
        val readySlots = state.generatedSlots.mapNotNull { slot ->
            val s = slot.state
            if (s is GeneratedSlotState.Ready) slot.index to s.bitmap else null
        }
        if (readySlots.isEmpty()) {
            _feedback.tryEmit(UiFeedback.Message(R.string.msg_save_failed))
            return
        }

        viewModelScope.launch {
            var count = 0
            readySlots.forEach { (idx, bitmap) ->
                val saved = MediaStoreSaver.saveBitmapToGallery(
                    context = context,
                    bitmap = bitmap,
                    includeWatermark = state.showWatermark,
                    suffix = "v${idx + 1}"
                )
                if (saved) count++
            }
            if (count > 0) {
                _feedback.tryEmit(UiFeedback.Message(R.string.msg_saved_all, listOf(count)))
            } else {
                _feedback.tryEmit(UiFeedback.Message(R.string.msg_save_failed))
            }
        }
    }

    fun shareCurrentImage(context: Context) {
        val state = _uiState.value
        val slot = state.generatedSlots.getOrNull(state.activeResultPage)?.state
        if (slot is GeneratedSlotState.Ready) {
            viewModelScope.launch {
                MediaStoreSaver.shareBitmap(
                    context = context,
                    bitmap = slot.bitmap,
                    includeWatermark = state.showWatermark
                )
            }
        }
    }

    private fun flashDownloadCheckmark(page: Int) {
        downloadIndicatorJob?.cancel()
        downloadIndicatorJob = viewModelScope.launch {
            _uiState.update { it.copy(lastDownloadedPage = page) }
            delay(1800L)
            _uiState.update {
                if (it.lastDownloadedPage == page) it.copy(lastDownloadedPage = null) else it
            }
        }
    }
}
