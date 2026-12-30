package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.GalaxyAiBlue
import com.example.ui.theme.GalaxyAiCyan
import com.example.ui.theme.GalaxyAiMint
import com.example.ui.theme.GlassBorderLight
import com.example.ui.theme.GlassMenuDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftWhite

/**
 * One UI frosted glass onboarding card prompting the user to sign in with
 * their Cloudflare account (OAuth 2.0 PKCE) to enable free FLUX.1 Schnell generation.
 */
@Composable
fun CloudflareConnectScreen(
    isAuthenticating: Boolean,
    errorMessage: String?,
    onConnectClick: () -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = GlassMenuDark,
            border = BorderStroke(0.75.dp, GlassBorderLight),
            shadowElevation = 18.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 34.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // App Icon without black background
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .shadow(12.dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_bg_full),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_easel_fg),
                        contentDescription = stringResource(R.string.app_name),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = stringResource(R.string.cf_connect_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = PureWhite,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = stringResource(R.string.cf_connect_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SoftWhite,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Clean scope summary chips
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ScopeRow(
                        icon = Icons.Outlined.AutoAwesome,
                        text = stringResource(R.string.cf_scope_ai)
                    )
                    ScopeRow(
                        icon = Icons.Outlined.AccountCircle,
                        text = stringResource(R.string.cf_scope_account)
                    )
                    ScopeRow(
                        icon = Icons.Outlined.Lock,
                        text = stringResource(R.string.cf_scope_secure)
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ErrorCoral.copy(alpha = 0.16f),
                        border = BorderStroke(0.5.dp, ErrorCoral.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = ErrorCoral,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = PureWhite
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))

                // Vibrant Galaxy AI gradient pill button
                val gradientBrush = Brush.horizontalGradient(
                    colors = listOf(GalaxyAiBlue, GalaxyAiCyan, GalaxyAiMint)
                )
                val interactionSource = remember { MutableInteractionSource() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .shadow(
                            elevation = 8.dp,
                            shape = RoundedCornerShape(50),
                            ambientColor = GalaxyAiBlue,
                            spotColor = GalaxyAiMint
                        )
                        .clip(RoundedCornerShape(50))
                        .background(gradientBrush)
                        .clickable(
                            enabled = !isAuthenticating,
                            interactionSource = interactionSource,
                            indication = ripple(color = PureWhite.copy(alpha = 0.35f)),
                            onClick = onConnectClick
                        )
                        .testTag("connect_cloudflare_button")
                ) {
                    if (isAuthenticating) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = PureWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.cf_connecting),
                                style = MaterialTheme.typography.labelLarge,
                                color = PureWhite
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            GalaxySparklesIcon(
                                tint = PureWhite,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.cf_connect_button),
                                style = MaterialTheme.typography.labelLarge,
                                color = PureWhite
                            )
                        }
                    }
                }

                if (isAuthenticating) {
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(
                        onClick = onCancelClick,
                        modifier = Modifier.testTag("cancel_cloudflare_button")
                    ) {
                        Text(
                            text = stringResource(R.string.cancel),
                            style = MaterialTheme.typography.bodyMedium,
                            color = SoftWhite
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeRow(
    icon: ImageVector,
    text: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PureWhite.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = GalaxyAiMint,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = SoftWhite
            )
        }
    }
}
