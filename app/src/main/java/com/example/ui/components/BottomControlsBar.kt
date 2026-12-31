package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ArtStyle
import com.example.model.DetectionMode
import com.example.model.GENERATED_IMAGE_COUNT
import com.example.ui.theme.DotInactive
import com.example.ui.theme.GalaxyAiBlue
import com.example.ui.theme.GalaxyAiCyan
import com.example.ui.theme.GalaxyAiMint
import com.example.ui.theme.GlassBorderLight
import com.example.ui.theme.GlassMenuDark
import com.example.ui.theme.GlassPillDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftWhite

/**
 * Shared 5-dot pagination indicator matching Screenshots 1, 2, and 3 exactly.
 */
@Composable
fun OneUiPageDots(
    totalCount: Int = GENERATED_IMAGE_COUNT,
    activeIndex: Int,
    onDotClick: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(totalCount) { index ->
            val isActive = index == activeIndex
            val dotSize by animateDpAsState(
                targetValue = if (isActive) 8.5.dp else 7.5.dp,
                animationSpec = spring(),
                label = "dot_size"
            )
            val dotColor by animateColorAsState(
                targetValue = if (isActive) PureWhite else DotInactive,
                label = "dot_color"
            )
            val cd = stringResource(R.string.cd_page_indicator, index + 1, totalCount)

            Box(
                contentAlignment = Alignment.Center,
                modifier = if (onDotClick != null) {
                    Modifier
                        .minimumInteractiveComponentSize()
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onDotClick(index) }
                        .semantics { contentDescription = cd }
                } else {
                    Modifier
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .semantics { contentDescription = cd }
                }
            ) {
                Box(
                    modifier = Modifier
                        .size(dotSize)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
    }
}

/**
 * Bottom controls bar for DRAWING mode replicating Screenshot 1 exactly:
 * - 5 pagination dots centered above
 * - Two side-by-side floating pill buttons: translucent style picker + Galaxy AI gradient Generate pill
 */
@Composable
fun BottomControlsBar(
    selectedStyle: ArtStyle,
    detectionMode: DetectionMode,
    isStyleMenuOpen: Boolean,
    hasStrokes: Boolean,
    onSelectDetectionMode: (DetectionMode) -> Unit,
    onToggleStyleMenu: (Boolean) -> Unit,
    onSelectStyle: (ArtStyle) -> Unit,
    onGenerateClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        DetectionModeToggle(
            selectedMode = detectionMode,
            onSelectMode = onSelectDetectionMode
        )

        OneUiPageDots(
            totalCount = GENERATED_IMAGE_COUNT,
            activeIndex = 0
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left pill: Style selector (e.g. "Illustration ▼")
            Box(modifier = Modifier.weight(1f)) {
                val styleLabel = stringResource(selectedStyle.labelRes)
                val styleCd = stringResource(R.string.cd_style_button, styleLabel)
                Surface(
                    onClick = { onToggleStyleMenu(!isStyleMenuOpen) },
                    shape = RoundedCornerShape(50),
                    color = GlassPillDark,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .semantics { contentDescription = styleCd }
                        .testTag("style_selector_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = styleLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = PureWhite,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                DropdownMenu(
                    expanded = isStyleMenuOpen,
                    onDismissRequest = { onToggleStyleMenu(false) },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = GlassMenuDark,
                    border = BorderStroke(0.5.dp, GlassBorderLight)
                ) {
                    ArtStyle.entries.forEach { style ->
                        val selected = style == selectedStyle
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(style.labelRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selected) GalaxyAiMint else PureWhite
                                )
                            },
                            trailingIcon = {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = GalaxyAiMint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            },
                            onClick = { onSelectStyle(style) }
                        )
                    }
                }
            }

            // Right pill: Vibrant Samsung Galaxy AI gradient "Generate" button
            val gradientBrush = Brush.horizontalGradient(
                colors = if (hasStrokes) {
                    listOf(GalaxyAiBlue, GalaxyAiCyan, GalaxyAiMint)
                } else {
                    listOf(
                        GalaxyAiBlue.copy(alpha = 0.72f),
                        GalaxyAiCyan.copy(alpha = 0.72f),
                        GalaxyAiMint.copy(alpha = 0.72f)
                    )
                }
            )
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .shadow(
                        elevation = if (hasStrokes) 8.dp else 2.dp,
                        shape = RoundedCornerShape(50),
                        ambientColor = GalaxyAiBlue,
                        spotColor = GalaxyAiMint
                    )
                    .clip(RoundedCornerShape(50))
                    .background(gradientBrush)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(color = PureWhite.copy(alpha = 0.35f)),
                        onClick = onGenerateClick
                    )
                    .testTag("generate_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    GalaxySparklesIcon(
                        tint = PureWhite,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.generate),
                        style = MaterialTheme.typography.labelLarge,
                        color = PureWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DetectionModeToggle(
    selectedMode: DetectionMode,
    onSelectMode: (DetectionMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = GlassPillDark,
        border = BorderStroke(0.5.dp, GlassBorderLight),
        modifier = modifier.testTag("detection_mode_toggle")
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DetectionMode.entries.forEach { mode ->
                val isSelected = mode == selectedMode
                val label = stringResource(mode.labelRes)
                val cd = stringResource(R.string.cd_detection_mode, label)
                val containerColor by animateColorAsState(
                    targetValue = if (isSelected) PureWhite.copy(alpha = 0.24f) else PureWhite.copy(alpha = 0f),
                    animationSpec = spring(),
                    label = "mode_pill_bg"
                )
                val contentColor by animateColorAsState(
                    targetValue = if (isSelected) PureWhite else SoftWhite.copy(alpha = 0.78f),
                    animationSpec = spring(),
                    label = "mode_pill_fg"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (isSelected) GalaxyAiMint else SoftWhite.copy(alpha = 0.78f),
                    animationSpec = spring(),
                    label = "mode_pill_icon"
                )
                val tag = if (mode == DetectionMode.IMAGE) "mode_image_button" else "mode_letters_button"
                val icon = if (mode == DetectionMode.IMAGE) Icons.Rounded.Image else Icons.Rounded.TextFields

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(containerColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = PureWhite.copy(alpha = 0.3f)),
                            onClick = { onSelectMode(mode) }
                        )
                        .padding(horizontal = 18.dp)
                        .semantics { contentDescription = cd }
                        .testTag(tag)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
