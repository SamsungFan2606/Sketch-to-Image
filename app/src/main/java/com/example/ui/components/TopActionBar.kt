package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CloudflareAccount
import com.example.model.StudioMode
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.GalaxyAiMint
import com.example.ui.theme.GlassBorderLight
import com.example.ui.theme.GlassMenuDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftWhite

@Composable
fun TopActionBar(
    mode: StudioMode,
    canUndo: Boolean,
    canRedo: Boolean,
    hasReadyImages: Boolean,
    isCurrentImageReady: Boolean,
    isCurrentJustSaved: Boolean,
    showWatermark: Boolean,
    hasCustomBackground: Boolean,
    isToolPanelOpen: Boolean,
    activeAccountId: String?,
    activeAccountName: String?,
    availableAccounts: List<CloudflareAccount>,
    onToggleToolPanel: () -> Unit,
    onCircularArrowClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onCloseClick: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClearSketch: () -> Unit,
    onSaveAll: () -> Unit,
    onShareCurrent: () -> Unit,
    onBackToSketch: () -> Unit,
    onToggleWatermark: () -> Unit,
    onChooseBackground: () -> Unit,
    onResetBackground: () -> Unit,
    onSwitchAccount: (CloudflareAccount) -> Unit,
    onDisconnectCloudflare: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Pen tool icon (visible in DRAWING mode, matching Screenshot 1)
        AnimatedVisibility(
            visible = mode == StudioMode.DRAWING,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            IconButton(
                onClick = onToggleToolPanel,
                modifier = Modifier.testTag("pen_tools_button")
            ) {
                OneUiPenToolIcon(
                    tint = if (isToolPanelOpen) GalaxyAiMint else PureWhite,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Right cluster: [↺] [↓ square] [⋮] [✕]
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onCircularArrowClick,
                enabled = mode == StudioMode.RESULTS || canUndo,
                modifier = Modifier.testTag(
                    if (mode == StudioMode.RESULTS) "regenerate_button" else "undo_button"
                )
            ) {
                OneUiCircularArrowIcon(
                    tint = if (mode == StudioMode.RESULTS || canUndo) PureWhite else PureWhite.copy(alpha = 0.42f),
                    modifier = Modifier.size(23.dp)
                )
            }

            val downloadEnabled = if (mode == StudioMode.RESULTS) isCurrentImageReady else canUndo
            IconButton(
                onClick = onDownloadClick,
                enabled = downloadEnabled,
                modifier = Modifier.testTag("download_button")
            ) {
                AnimatedContent(
                    targetState = isCurrentJustSaved && mode == StudioMode.RESULTS,
                    transitionSpec = { (fadeIn() + scaleIn()).togetherWith(fadeOut() + scaleOut()) },
                    label = "download_icon_state"
                ) { saved ->
                    if (saved) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = stringResource(R.string.msg_saved_image),
                            tint = GalaxyAiMint,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        OneUiDownloadSquareIcon(
                            tint = if (downloadEnabled) PureWhite else PureWhite.copy(alpha = 0.42f),
                            modifier = Modifier.size(23.dp)
                        )
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("more_options_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = PureWhite,
                        modifier = Modifier.size(24.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = GlassMenuDark,
                    border = BorderStroke(0.5.dp, GlassBorderLight)
                ) {
                    if (mode == StudioMode.DRAWING) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_undo), color = PureWhite) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Undo, null, tint = SoftWhite) },
                            enabled = canUndo,
                            onClick = {
                                menuExpanded = false
                                onUndo()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_redo), color = PureWhite) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Redo, null, tint = SoftWhite) },
                            enabled = canRedo,
                            onClick = {
                                menuExpanded = false
                                onRedo()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_clear), color = PureWhite) },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = SoftWhite) },
                            enabled = canUndo,
                            onClick = {
                                menuExpanded = false
                                onClearSketch()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_save_all), color = PureWhite) },
                            leadingIcon = { Icon(Icons.Outlined.Download, null, tint = SoftWhite) },
                            enabled = hasReadyImages,
                            onClick = {
                                menuExpanded = false
                                onSaveAll()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_share_image), color = PureWhite) },
                            leadingIcon = { Icon(Icons.Outlined.Share, null, tint = SoftWhite) },
                            enabled = isCurrentImageReady,
                            onClick = {
                                menuExpanded = false
                                onShareCurrent()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_back_to_sketch), color = PureWhite) },
                            leadingIcon = { Icon(Icons.Outlined.Brush, null, tint = SoftWhite) },
                            onClick = {
                                menuExpanded = false
                                onBackToSketch()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_show_watermark), color = PureWhite) },
                            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, tint = SoftWhite) },
                            trailingIcon = {
                                if (showWatermark) {
                                    Icon(Icons.Rounded.Check, null, tint = GalaxyAiMint, modifier = Modifier.size(18.dp))
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleWatermark()
                            }
                        )
                    }

                    HorizontalDivider(color = GlassBorderLight, thickness = 0.5.dp)

                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_choose_background), color = PureWhite) },
                        leadingIcon = { Icon(Icons.Outlined.Image, null, tint = SoftWhite) },
                        onClick = {
                            menuExpanded = false
                            onChooseBackground()
                        }
                    )
                    if (hasCustomBackground) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_reset_background), color = PureWhite) },
                            leadingIcon = { Icon(Icons.Outlined.Restore, null, tint = SoftWhite) },
                            onClick = {
                                menuExpanded = false
                                onResetBackground()
                            }
                        )
                    }

                    HorizontalDivider(color = GlassBorderLight, thickness = 0.5.dp)

                    if (availableAccounts.size > 1) {
                        availableAccounts.forEach { account ->
                            val isActive = account.id == activeAccountId
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = account.name,
                                        color = if (isActive) GalaxyAiMint else PureWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.AccountCircle, null, tint = if (isActive) GalaxyAiMint else SoftWhite)
                                },
                                trailingIcon = {
                                    if (isActive) {
                                        Icon(Icons.Rounded.Check, null, tint = GalaxyAiMint, modifier = Modifier.size(18.dp))
                                    }
                                },
                                onClick = {
                                    menuExpanded = false
                                    onSwitchAccount(account)
                                }
                            )
                        }
                    } else if (!activeAccountName.isNullOrBlank()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = activeAccountName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SoftWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = { Icon(Icons.Outlined.AccountCircle, null, tint = GalaxyAiMint) },
                            enabled = false,
                            onClick = {}
                        )
                    }

                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.cf_disconnect), color = ErrorCoral) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = ErrorCoral)
                        },
                        onClick = {
                            menuExpanded = false
                            onDisconnectCloudflare()
                        }
                    )
                }
            }

            IconButton(
                onClick = onCloseClick,
                modifier = Modifier.testTag("close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_close),
                    tint = PureWhite,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
