package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DrawStroke
import com.example.model.StrokePoint
import com.example.ui.theme.DimWhite
import com.example.ui.theme.GalaxyAiBlue
import com.example.ui.theme.GalaxyAiMint
import com.example.ui.theme.GlassBorderLight
import com.example.ui.theme.GlassMenuDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftWhite
import com.example.ui.theme.SwatchBlack
import com.example.ui.theme.SwatchBlue
import com.example.ui.theme.SwatchCoral
import com.example.ui.theme.SwatchMint
import com.example.ui.theme.SwatchViolet
import com.example.ui.theme.SwatchWhite
import com.example.ui.theme.SwatchYellow

private val PenSwatches = listOf(
    SwatchWhite,
    SwatchBlack,
    SwatchBlue,
    SwatchMint,
    SwatchYellow,
    SwatchCoral,
    SwatchViolet
)

@Composable
fun DrawingCanvas(
    strokes: List<DrawStroke>,
    strokeWidthDp: Float,
    onCanvasSizeChanged: (Float, Float) -> Unit,
    onStartStroke: (StrokePoint, Float) -> Unit,
    onAppendStrokePoint: (StrokePoint) -> Unit,
    onEndStroke: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val strokeWidthPx = with(density) { strokeWidthDp.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                onCanvasSizeChanged(size.width.toFloat(), size.height.toFloat())
            }
            .testTag("drawing_canvas")
    ) {
        // Offscreen compositing ensures Eraser cleanly clears strokes down to the blurred wallpaper
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .pointerInput(strokeWidthPx) {
                    detectTapGestures { offset ->
                        onStartStroke(StrokePoint(offset.x, offset.y), strokeWidthPx)
                        onEndStroke()
                    }
                }
                .pointerInput(strokeWidthPx) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            onStartStroke(StrokePoint(offset.x, offset.y), strokeWidthPx)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            onAppendStrokePoint(
                                StrokePoint(change.position.x, change.position.y)
                            )
                        },
                        onDragEnd = { onEndStroke() },
                        onDragCancel = { onEndStroke() }
                    )
                }
        ) {
            strokes.forEach { stroke ->
                val pts = stroke.points
                if (pts.isEmpty()) return@forEach

                val blend = if (stroke.isEraser) BlendMode.Clear else BlendMode.SrcOver
                val color = if (stroke.isEraser) Color.Black else stroke.color

                if (pts.size == 1) {
                    val p = pts.first()
                    drawCircle(
                        color = color,
                        radius = stroke.strokeWidthPx / 2f,
                        center = Offset(p.x, p.y),
                        blendMode = blend
                    )
                } else {
                    val path = Path().apply {
                        moveTo(pts.first().x, pts.first().y)
                        for (i in 1 until pts.size) {
                            val prev = pts[i - 1]
                            val curr = pts[i]
                            val midX = (prev.x + curr.x) / 2f
                            val midY = (prev.y + curr.y) / 2f
                            quadraticTo(prev.x, prev.y, midX, midY)
                        }
                        lineTo(pts.last().x, pts.last().y)
                    }
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(
                            width = stroke.strokeWidthPx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        ),
                        blendMode = blend
                    )
                }
            }
        }

        // Gentle first-time hint that disappears as soon as the user draws
        AnimatedVisibility(
            visible = strokes.isEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 40.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OneUiPenToolIcon(
                    tint = DimWhite.copy(alpha = 0.72f),
                    modifier = Modifier.size(34.dp)
                )
                Text(
                    text = stringResource(R.string.draw_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = DimWhite,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun FloatingPenToolPanel(
    visible: Boolean,
    activeColor: Color,
    isEraserActive: Boolean,
    strokeWidthDp: Float,
    canClear: Boolean,
    onSelectColor: (Color) -> Unit,
    onSelectEraser: (Boolean) -> Unit,
    onChangeStrokeWidth: (Float) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.92f),
        exit = fadeOut() + scaleOut(targetScale = 0.92f),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = GlassMenuDark,
            border = BorderStroke(0.75.dp, GlassBorderLight),
            shadowElevation = 10.dp,
            modifier = Modifier
                .widthIn(max = 310.dp)
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Pen / Eraser / Clear row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ToolToggleChip(
                        label = stringResource(R.string.tool_pen),
                        selected = !isEraserActive,
                        icon = Icons.Outlined.Brush,
                        onClick = { onSelectEraser(false) },
                        modifier = Modifier.weight(1f).testTag("tool_pen_chip")
                    )
                    ToolToggleChip(
                        label = stringResource(R.string.tool_eraser),
                        selected = isEraserActive,
                        icon = Icons.Outlined.AutoFixHigh,
                        onClick = { onSelectEraser(true) },
                        modifier = Modifier.weight(1f).testTag("tool_eraser_chip")
                    )
                    Surface(
                        onClick = onClear,
                        enabled = canClear,
                        shape = CircleShape,
                        color = PureWhite.copy(alpha = if (canClear) 0.12f else 0.05f),
                        modifier = Modifier.testTag("tool_clear_button")
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.tool_clear),
                                tint = if (canClear) PureWhite else DimWhite.copy(alpha = 0.4f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Stroke size slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.tool_stroke_size),
                            style = MaterialTheme.typography.bodySmall,
                            color = SoftWhite
                        )
                        Text(
                            text = "${strokeWidthDp.toInt()} px",
                            style = MaterialTheme.typography.bodySmall,
                            color = PureWhite
                        )
                    }
                    Slider(
                        value = strokeWidthDp,
                        onValueChange = onChangeStrokeWidth,
                        valueRange = 2f..22f,
                        colors = SliderDefaults.colors(
                            thumbColor = PureWhite,
                            activeTrackColor = GalaxyAiMint,
                            inactiveTrackColor = PureWhite.copy(alpha = 0.24f)
                        ),
                        modifier = Modifier.testTag("stroke_size_slider")
                    )
                }

                // Color swatches
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PenSwatches.forEach { swatch ->
                        val isSelected = !isEraserActive && activeColor == swatch
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { onSelectColor(swatch) }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isSelected) 28.dp else 22.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) GalaxyAiMint else PureWhite.copy(alpha = 0.35f),
                                        shape = CircleShape
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolToggleChip(
    label: String,
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) GalaxyAiBlue.copy(alpha = 0.90f) else PureWhite.copy(alpha = 0.12f),
        border = if (selected) BorderStroke(1.dp, PureWhite.copy(alpha = 0.45f)) else null,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .height(48.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = PureWhite,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = PureWhite,
                maxLines = 1
            )
        }
    }
}
