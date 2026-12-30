package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp

/**
 * Samsung Galaxy AI double 4-point sparkle icon.
 */
@Composable
fun GalaxySparklesIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val mainPath = fourPointStarPath(
            cx = w * 0.42f,
            cy = h * 0.48f,
            outerR = w * 0.34f,
            innerRatio = 0.28f
        )
        val secondaryPath = fourPointStarPath(
            cx = w * 0.77f,
            cy = h * 0.24f,
            outerR = w * 0.16f,
            innerRatio = 0.28f
        )
        val tertiaryPath = fourPointStarPath(
            cx = w * 0.74f,
            cy = h * 0.78f,
            outerR = w * 0.13f,
            innerRatio = 0.28f
        )
        drawPath(mainPath, color = tint)
        drawPath(secondaryPath, color = tint)
        drawPath(tertiaryPath, color = tint)
    }
}

private fun fourPointStarPath(
    cx: Float,
    cy: Float,
    outerR: Float,
    innerRatio: Float
): Path {
    val inner = outerR * innerRatio
    return Path().apply {
        moveTo(cx, cy - outerR)
        quadraticTo(cx + inner * 0.45f, cy - inner * 0.45f, cx + outerR, cy)
        quadraticTo(cx + inner * 0.45f, cy + inner * 0.45f, cx, cy + outerR)
        quadraticTo(cx - inner * 0.45f, cy + inner * 0.45f, cx - outerR, cy)
        quadraticTo(cx - inner * 0.45f, cy - inner * 0.45f, cx, cy - outerR)
        close()
    }
}

/**
 * One UI square-with-downward-arrow download icon matching the screenshots exactly.
 */
@Composable
fun OneUiDownloadSquareIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.082f
        val inset = strokeWidth * 0.9f
        val corner = size.minDimension * 0.17f

        drawRoundRect(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = CornerRadius(corner, corner),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val cx = size.width / 2f
        val arrowTop = size.height * 0.29f
        val arrowBottom = size.height * 0.69f
        val wingX = size.width * 0.16f
        val wingY = size.height * 0.53f

        val arrowPath = Path().apply {
            moveTo(cx, arrowTop)
            lineTo(cx, arrowBottom)
            moveTo(cx - wingX, wingY)
            lineTo(cx, arrowBottom)
            lineTo(cx + wingX, wingY)
        }
        drawPath(
            path = arrowPath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * One UI thin circular refresh/reset arrow icon matching the top bar of all 3 screenshots.
 */
@Composable
fun OneUiCircularArrowIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.08f
        val radius = size.minDimension * 0.36f
        val center = Offset(size.width / 2f, size.height / 2f)

        drawArc(
            color = tint,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )

        // Small upward-pointing arrowhead on the top-right end of the arc
        val tipX = center.x + radius * 0.58f
        val tipY = center.y - radius * 0.80f
        val head = size.minDimension * 0.16f
        val headPath = Path().apply {
            moveTo(tipX - head * 0.72f, tipY + head * 0.22f)
            lineTo(tipX, tipY)
            lineTo(tipX - head * 0.08f, tipY + head * 0.85f)
        }
        drawPath(
            path = headPath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * One UI tilted outlined pen/stylus icon matching the top-left of Screenshot 1.
 */
@Composable
fun OneUiPenToolIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.08f
        val cx = size.width / 2f
        val cy = size.height / 2f
        val bodyW = size.width * 0.28f
        val bodyH = size.height * 0.58f

        rotate(degrees = 42f, pivot = Offset(cx, cy)) {
            val left = cx - bodyW / 2f
            val right = cx + bodyW / 2f
            val top = cy - bodyH * 0.56f
            val shoulder = cy + bodyH * 0.22f
            val tipY = cy + bodyH * 0.56f

            val penPath = Path().apply {
                moveTo(left + bodyW * 0.25f, top)
                lineTo(right - bodyW * 0.25f, top)
                quadraticTo(right, top, right, top + bodyW * 0.25f)
                lineTo(right, shoulder)
                lineTo(cx, tipY)
                lineTo(left, shoulder)
                lineTo(left, top + bodyW * 0.25f)
                quadraticTo(left, top, left + bodyW * 0.25f, top)
                close()
            }
            drawPath(
                path = penPath,
                color = tint,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            // Small band near the nib
            drawLine(
                color = tint,
                start = Offset(left + 1.dp.value * 0.1f, shoulder - bodyH * 0.05f),
                end = Offset(right - 1.dp.value * 0.1f, shoulder - bodyH * 0.05f),
                strokeWidth = strokeWidth * 0.9f,
                cap = StrokeCap.Round
            )
        }
    }
}
