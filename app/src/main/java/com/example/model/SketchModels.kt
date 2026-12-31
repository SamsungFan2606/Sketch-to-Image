package com.example.model

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.R
import com.example.data.CloudflareAccount
import com.example.ui.theme.SwatchWhite

const val GENERATED_IMAGE_COUNT = 5

enum class ArtStyle(
    @StringRes val labelRes: Int,
    val promptDirective: String
) {
    WATERCOLOR(
        labelRes = R.string.style_watercolor,
        promptDirective = "Samsung Galaxy AI Drawing Assist style clean watercolor illustration, fresh translucent watercolor washes, soft organic pigment edges, delicate paper grain, balanced luminous colors, uncluttered refined composition, charming stylized art rather than heavy realism"
    ),
    ILLUSTRATION(
        labelRes = R.string.style_illustration,
        promptDirective = "Samsung Galaxy AI Drawing Assist style modern digital illustration, smooth clean shapes, crisp refined contours, soft gradient shading, pleasant harmonious natural colors, uncluttered balanced composition, polished contemporary stylized art rather than photorealism"
    ),
    SKETCH(
        labelRes = R.string.style_sketch,
        promptDirective = "Samsung Galaxy AI Drawing Assist style clean graphite and pencil sketch, neat confident hand-drawn lines, light refined cross-hatching, soft tasteful shading, uncluttered sketchbook composition on clean textured off-white paper"
    ),
    POP_ART(
        labelRes = R.string.style_pop_art,
        promptDirective = "Samsung Galaxy AI Drawing Assist style crisp modern pop art illustration, bold clean dark ink outlines, bright flat color blocks, classic subtle halftone dot shading, energetic stylized graphic finish, clean uncluttered composition"
    ),
    CARTOON_3D(
        labelRes = R.string.style_3d_cartoon,
        promptDirective = "Samsung Galaxy AI Drawing Assist style stylized 3D cartoon render, clean smooth sculpted 3D animation forms, soft matte-satin vinyl and stylized materials, gentle rounded contours, bright even studio lighting, subtle soft shadow, clearly 3D animated art rather than real-life 3D photography"
    )
}

@Immutable
data class StrokePoint(val x: Float, val y: Float)

@Immutable
data class DrawStroke(
    val points: List<StrokePoint>,
    val color: Color,
    val strokeWidthPx: Float,
    val isEraser: Boolean = false
)

enum class StudioMode {
    DRAWING,
    RESULTS
}

enum class DetectionMode(@StringRes val labelRes: Int) {
    IMAGE(R.string.mode_image),
    LETTERS(R.string.mode_letters)
}

sealed interface GeneratedSlotState {
    data object Loading : GeneratedSlotState
    data class Ready(val bitmap: Bitmap) : GeneratedSlotState
    data class Error(val message: String, val errorKind: AiErrorKind = AiErrorKind.GENERIC) : GeneratedSlotState
}

enum class AiErrorKind {
    GENERIC,
    TIMEOUT,
    QUOTA,
    AUTH
}

@Immutable
data class GeneratedSlot(
    val index: Int,
    val state: GeneratedSlotState
)

@Immutable
data class SketchUiState(
    val isCloudflareConnected: Boolean = false,
    val isAuthenticating: Boolean = false,
    val authErrorMessage: String? = null,
    val accountId: String? = null,
    val accountName: String? = null,
    val availableAccounts: List<CloudflareAccount> = emptyList(),
    val mode: StudioMode = StudioMode.DRAWING,
    val strokes: List<DrawStroke> = emptyList(),
    val redoStack: List<DrawStroke> = emptyList(),
    val selectedStyle: ArtStyle = ArtStyle.ILLUSTRATION,
    val detectionMode: DetectionMode = DetectionMode.IMAGE,
    val activeColor: Color = SwatchWhite,
    val strokeWidthDp: Float = 6f,
    val isEraserActive: Boolean = false,
    val isToolPanelOpen: Boolean = false,
    val isStyleMenuOpen: Boolean = false,
    val showWatermark: Boolean = true,
    val customBackgroundUri: Uri? = null,
    val generatedSlots: List<GeneratedSlot> = emptyList(),
    val activeResultPage: Int = 0,
    val showDiscardDialog: Boolean = false,
    val lastDownloadedPage: Int? = null,
    val isGeneratingAny: Boolean = false
) {
    val hasStrokes: Boolean get() = strokes.isNotEmpty()
    val canUndo: Boolean get() = strokes.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val readyCount: Int get() = generatedSlots.count { it.state is GeneratedSlotState.Ready }
}
