package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.example.R
import com.example.model.GENERATED_IMAGE_COUNT
import com.example.model.GeneratedSlot
import com.example.model.GeneratedSlotState
import com.example.ui.theme.GalaxyAiBlue
import com.example.ui.theme.GalaxyAiCyan
import com.example.ui.theme.GalaxyAiMint
import com.example.ui.theme.GalaxyAiViolet
import com.example.ui.theme.GlassBorderLight
import com.example.ui.theme.GlassCardDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftWhite
import com.example.ui.theme.WatermarkShadow
import com.example.ui.theme.WatermarkText
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

/**
 * 5-card HorizontalPager carousel faithfully matching Screenshots 2 and 3:
 * - Square rounded-corner cards (28.dp) with neighboring cards peeking on both left & right edges
 * - Subtle "✦ AI-generated content" watermark at bottom-left
 * - Centered 5 pagination dots below the carousel
 */
@Composable
fun ResultsCarousel(
    slots: List<GeneratedSlot>,
    activePage: Int,
    showWatermark: Boolean,
    onPageChanged: (Int) -> Unit,
    onRetrySlot: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val count = if (slots.isNotEmpty()) slots.size else GENERATED_IMAGE_COUNT
    val pagerState = rememberPagerState(
        initialPage = activePage.coerceIn(0, count - 1),
        pageCount = { count }
    )
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
    }

    LaunchedEffect(activePage) {
        if (activePage in 0 until count && pagerState.currentPage != activePage) {
            pagerState.animateScrollToPage(activePage)
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.weight(1f))

        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            // Keep peeking neighbors visible on both phones and wide tablets/foldables
            val maxCardWidth = minOf(maxWidth - 56.dp, 460.dp).coerceAtLeast(240.dp)
            val horizontalPadding = ((maxWidth - maxCardWidth) / 2f).coerceAtLeast(24.dp)

            HorizontalPager(
                state = pagerState,
                contentPadding = PaddingValues(horizontal = horizontalPadding),
                pageSpacing = 12.dp,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("results_pager")
            ) { pageIndex ->
                val pageOffset = (
                    (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                ).absoluteValue
                val cardScale = lerp(0.95f, 1.0f, 1f - pageOffset.coerceIn(0f, 1f))
                val cardAlpha = lerp(0.84f, 1.0f, 1f - pageOffset.coerceIn(0f, 1f))

                val slot = slots.getOrNull(pageIndex)
                val slotState = slot?.state ?: GeneratedSlotState.Loading

                GeneratedImageCard(
                    slotIndex = pageIndex,
                    totalCount = count,
                    state = slotState,
                    showWatermark = showWatermark,
                    onRetry = { onRetrySlot(pageIndex) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .graphicsLayer {
                            scaleX = cardScale
                            scaleY = cardScale
                            alpha = cardAlpha
                        }
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Bottom 5 pagination dots matching Screenshots 2 & 3
        OneUiPageDots(
            totalCount = count,
            activeIndex = pagerState.currentPage,
            onDotClick = { index ->
                coroutineScope.launch {
                    pagerState.animateScrollToPage(index)
                }
            },
            modifier = Modifier.padding(bottom = 28.dp)
        )
    }
}

@Composable
private fun GeneratedImageCard(
    slotIndex: Int,
    totalCount: Int,
    state: GeneratedSlotState,
    showWatermark: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .shadow(elevation = 14.dp, shape = shape, ambientColor = Color.Black.copy(alpha = 0.4f))
            .clip(shape)
            .background(GlassCardDark)
            .testTag("result_card_$slotIndex")
    ) {
        when (state) {
            is GeneratedSlotState.Loading -> {
                GalaxyAiShimmerCard(slotIndex = slotIndex)
            }

            is GeneratedSlotState.Ready -> {
                Image(
                    bitmap = state.bitmap.asImageBitmap(),
                    contentDescription = stringResource(
                        R.string.result_image_desc,
                        slotIndex + 1,
                        totalCount
                    ),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                if (showWatermark) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 14.dp, bottom = 12.dp)
                    ) {
                        GalaxySparklesIcon(
                            tint = WatermarkText,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = stringResource(R.string.ai_generated_content),
                            style = MaterialTheme.typography.labelSmall.copy(
                                shadow = Shadow(
                                    color = WatermarkShadow,
                                    offset = Offset(0f, 1.5f),
                                    blurRadius = 4f
                                )
                            ),
                            color = WatermarkText
                        )
                    }
                }
            }

            is GeneratedSlotState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SoftWhite,
                        textAlign = TextAlign.Center,
                        maxLines = 6
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Surface(
                        onClick = onRetry,
                        shape = RoundedCornerShape(50),
                        color = PureWhite.copy(alpha = 0.2f),
                        border = BorderStroke(0.75.dp, GlassBorderLight),
                        modifier = Modifier.testTag("retry_slot_$slotIndex")
                    ) {
                        Row(
                            modifier = Modifier
                                .height(48.dp)
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = PureWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.retry),
                                style = MaterialTheme.typography.labelLarge,
                                color = PureWhite
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalaxyAiShimmerCard(slotIndex: Int) {
    val transition = rememberInfiniteTransition(label = "galaxy_ai_shimmer")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmer_shift"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sparkle_pulse"
    )

    val shimmerBrush = Brush.linearGradient(
        colors = listOf(
            GalaxyAiViolet.copy(alpha = 0.58f),
            GalaxyAiBlue.copy(alpha = 0.65f),
            GalaxyAiCyan.copy(alpha = 0.58f),
            GalaxyAiMint.copy(alpha = 0.58f)
        ),
        start = Offset(x = -200f + shift * 520f, y = 0f),
        end = Offset(x = 560f + shift * 380f, y = 780f)
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(shimmerBrush),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GalaxySparklesIcon(
                tint = PureWhite.copy(alpha = 0.92f),
                modifier = Modifier
                    .size(44.dp)
                    .scale(pulse)
            )
            Text(
                text = stringResource(R.string.slot_loading, slotIndex + 1),
                style = MaterialTheme.typography.bodyMedium,
                color = PureWhite.copy(alpha = 0.92f)
            )
        }
    }
}
