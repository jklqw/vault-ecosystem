package ir.jklqw.vaultsync.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.theme.OneUiColors

@Composable
fun OverviewScreen(
    state: VaultUiState,
    firewallRunning: Boolean,
    onOpenSection: (PrimarySection) -> Unit
) {
    val totalRecords = state.moduleCounts.values.sum()
    val blocked by TrafficAuditLog.blockedCount.collectAsState()
    val allowed by TrafficAuditLog.allowedCount.collectAsState()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                Text(
                    text = "VaultSync",
                    color = OneUiColors.TextPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (state.serverConfig.useLocalMockDrive) {
                        "Zero-Knowledge Vault • Local Offline Mode"
                    } else {
                        "Zero-Knowledge Vault • ${state.serverConfig.driveBaseUrl}"
                    },
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.5.sp
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(24.dp))
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Encrypted Vault Records", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                        Text(
                            "$totalRecords items",
                            color = OneUiColors.TextPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = if (firewallRunning) "Firewall ON" else "Firewall OFF",
                            color = if (firewallRunning) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Blocked $blocked • Allowed $allowed",
                            color = OneUiColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OverviewQuickTile(
                    title = "Phone",
                    metric = "${state.callList.size} calls • ${state.contacts.size} contacts",
                    accent = OneUiColors.CallOutgoingGreen,
                    onClick = { onOpenSection(PrimarySection.PHONE) },
                    modifier = Modifier.weight(1f)
                )
                OverviewQuickTile(
                    title = "Messages",
                    metric = "${state.messengerThreads.size} conversations",
                    accent = OneUiColors.SimBlue,
                    onClick = { onOpenSection(PrimarySection.MESSAGES) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OverviewQuickTile(
                    title = "Notes",
                    metric = "${state.memoirEntries.size + state.syncBoardDocs.size} docs • ${state.calendarEvents.size} events",
                    accent = OneUiColors.AiAccent,
                    onClick = { onOpenSection(PrimarySection.NOTES) },
                    modifier = Modifier.weight(1f)
                )
                OverviewQuickTile(
                    title = "Drive",
                    metric = "${state.galleryAssets.size} media • ${state.moduleCounts.size} vaults",
                    accent = Color(0xFF6366F1),
                    onClick = { onOpenSection(PrimarySection.DRIVE) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun OverviewQuickTile(
    title: String,
    metric: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(OneUiColors.CardSurface)
            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(16.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.18f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(title, color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        Text(metric, color = OneUiColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}
