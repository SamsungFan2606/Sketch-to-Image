package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.MediaStoreSaver
import com.example.ui.theme.AmbientDeepBottom
import com.example.ui.theme.AmbientForestTop
import com.example.ui.theme.AmbientMossLow
import com.example.ui.theme.AmbientOliveMid
import com.example.ui.theme.BokehCharcoal
import com.example.ui.theme.BokehGold
import com.example.ui.theme.BokehIndigo
import com.example.ui.theme.BokehSage
import com.example.ui.theme.BokehSky
import com.example.ui.theme.BokehTerracotta

/**
 * Lush defocused One UI ambient backdrop mimicking the blurred green home-screen
 * overlay from the user's screenshots. Supports optional custom blurred photo backgrounds.
 */
@Composable
fun AmbientBackground(
    customBackgroundUri: Uri?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var customBitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(customBackgroundUri) {
        customBitmap = if (customBackgroundUri != null) {
            MediaStoreSaver.loadBitmapFromUri(context, customBackgroundUri)
        } else {
            null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        val loaded = customBitmap
        if (loaded != null) {
            val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .fillMaxSize()
                    .blur(46.dp)
            } else {
                Modifier.fillMaxSize()
            }
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = blurModifier
            )
            // Soft dark scrim keeps white pen strokes & top icons crisp
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Base olive-green lush wallpaper gradient
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to AmbientForestTop,
                        0.38f to AmbientOliveMid,
                        0.72f to AmbientMossLow,
                        1.0f to AmbientDeepBottom
                    )
                )

                // Soft blurred ambient bokeh orbs recreating defocused One UI desktop icons
                drawBokehOrb(Offset(w * 0.16f, h * 0.10f), w * 0.26f, BokehCharcoal.copy(alpha = 0.50f))
                drawBokehOrb(Offset(w * 0.36f, h * 0.10f), w * 0.24f, BokehCharcoal.copy(alpha = 0.44f))
                drawBokehOrb(Offset(w * 0.78f, h * 0.16f), w * 0.36f, BokehSage.copy(alpha = 0.35f))
                drawBokehOrb(Offset(w * 0.18f, h * 0.24f), w * 0.22f, BokehCharcoal.copy(alpha = 0.26f))
                drawBokehOrb(Offset(w * 0.50f, h * 0.45f), w * 0.48f, BokehGold.copy(alpha = 0.20f))

                // Lower row defocused color hints (matching the faint icon glow in Screenshots 1, 2, 3)
                drawBokehOrb(Offset(w * 0.14f, h * 0.73f), w * 0.28f, BokehSage.copy(alpha = 0.38f))
                drawBokehOrb(Offset(w * 0.36f, h * 0.75f), w * 0.22f, BokehCharcoal.copy(alpha = 0.45f))
                drawBokehOrb(Offset(w * 0.61f, h * 0.75f), w * 0.23f, BokehIndigo.copy(alpha = 0.42f))
                drawBokehOrb(Offset(w * 0.85f, h * 0.75f), w * 0.25f, BokehTerracotta.copy(alpha = 0.36f))

                drawBokehOrb(Offset(w * 0.14f, h * 0.89f), w * 0.25f, BokehCharcoal.copy(alpha = 0.38f))
                drawBokehOrb(Offset(w * 0.38f, h * 0.88f), w * 0.24f, BokehSky.copy(alpha = 0.34f))
                drawBokehOrb(Offset(w * 0.62f, h * 0.87f), w * 0.26f, BokehSage.copy(alpha = 0.36f))
                drawBokehOrb(Offset(w * 0.86f, h * 0.88f), w * 0.26f, BokehTerracotta.copy(alpha = 0.30f))
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBokehOrb(
    center: Offset,
    radius: Float,
    color: Color
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color, color.copy(alpha = color.alpha * 0.45f), Color.Transparent),
            center = center,
            radius = radius
        ),
        radius = radius,
        center = center
    )
}
