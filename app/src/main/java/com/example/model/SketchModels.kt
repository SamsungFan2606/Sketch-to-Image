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
        promptDirective = "classic watercolor painting on textured cold-press watercolor paper, layered color washes, smooth pigment gradients, bright natural highlights"
    ),
    ILLUSTRATION(
        labelRes = R.string.style_illustration,
        promptDirective = "modern flat vector illustration, bold layered shapes, crisp harmonious color palette, clean atmospheric depth, sharp graphic composition"
    ),
    SKETCH(
        labelRes = R.string.style_sketch,
        promptDirective = "fine-art pencil and charcoal drawing on warm textured sketchbook paper, confident cross-hatching, balanced tonal shading, crisp artist linework"
    ),
    POP_ART(
        labelRes = R.string.style_pop_art,
        promptDirective = "vibrant pop art graphic illustration, bold comic ink outlines, Ben-Day halftone dots, high-contrast saturated complementary colors, retro screenprint style"
    ),
    CARTOON_3D(
        labelRes = R.string.style_3d_cartoon,
        promptDirective = "stylized 3D animated cartoon render, sculpted matte clay materials, bright studio global illumination, vibrant colorful design, crisp depth of field"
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
