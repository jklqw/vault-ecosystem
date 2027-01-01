package ir.jklqw.vaultsync.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.network.VaultAccountProfile
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Circular Google-style Account Avatar button positioned at the top-right.
 * Ring color reflects live privacy posture:
 * - Green: VPN Firewall active or pure Local Offline mode
 * - Indigo: Live pinned HTTPS server active
 */
@Composable
fun AccountAvatarButton(
    profile: VaultAccountProfile?,
    firewallRunning: Boolean,
    onClick: () -> Unit,
    size: Dp = 38.dp,
    modifier: Modifier = Modifier
) {
    val initials = profile?.initials ?: "VS"
    val fill = Color(profile?.avatarColorHex ?: 0xFF6366F1L)
    val ringColor = if (firewallRunning || (profile?.useLocalMockDrive != false)) {
        OneUiColors.CallOutgoingGreen
    } else {
        Color(0xFF6366F1)
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(width = 2.dp, color = ringColor.copy(alpha = 0.85f), shape = CircleShape)
            .padding(3.dp)
            .clip(CircleShape)
            .background(fill.copy(alpha = 0.28f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            color = OneUiColors.TextPrimary,
            fontSize = if (size >= 44.dp) 16.sp else 12.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/**
 * Minimal top bar used on Overview, hosting security/sync status on the left,
 * optional trailing actions (e.g. Privacy Blur & Edit Dashboard), and the Account Avatar on the right.
 */
@Composable
fun OverviewTopAccountBar(
    profile: VaultAccountProfile?,
    firewallRunning: Boolean,
    busy: Boolean,
    onOpenAccountMenu: () -> Unit,
    extraActions: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "VaultSync",
                    color = OneUiColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(OneUiColors.CardElevated)
                        .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    busy -> Color(0xFFF59E0B)
                                    firewallRunning -> OneUiColors.CallOutgoingGreen
                                    else -> OneUiColors.SimBlue
                                }
                            )
                    )
                    Text(
                        text = when {
                            busy -> "Syncing"
                            firewallRunning -> "Shield ON"
                            profile?.useLocalMockDrive != false -> "Offline"
                            else -> "Pinned"
                        },
                        color = OneUiColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
            Text(
                text = profile?.endpointLabel ?: "Zero-Knowledge Vault",
                color = OneUiColors.TextSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            extraActions()
            AccountAvatarButton(
                profile = profile,
                firewallRunning = firewallRunning,
                onClick = onOpenAccountMenu
            )
        }
    }
}
