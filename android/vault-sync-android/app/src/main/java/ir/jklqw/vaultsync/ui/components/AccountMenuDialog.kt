package ir.jklqw.vaultsync.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.network.VaultAccountProfile
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Google-style Account Switcher & Vault Control Modal opened from the top-right Avatar.
 * Houses active vault identity, multi-server account switching, quick security controls,
 * and direct entry to VaultSync Settings.
 */
@Composable
fun AccountMenuDialog(
    profiles: List<VaultAccountProfile>,
    totalEncryptedRecords: Int,
    firewallRunning: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchAccount: (profileId: String) -> Unit,
    onAddAccount: (name: String, driveUrl: String, aiUrl: String, offlineMock: Boolean) -> Unit,
    onRemoveAccount: (profileId: String) -> Unit,
    onSyncNow: () -> Unit,
    onToggleFirewall: () -> Unit,
    onExportBootstrap: () -> Unit,
    onLockVault: () -> Unit
) {
    val active = profiles.firstOrNull { it.isActive } ?: profiles.firstOrNull()
    val others = profiles.filter { it.id != active?.id }

    var showAddForm by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newDriveUrl by remember { mutableStateOf("https://drive.jklqw.local:8443") }
    var newAiUrl by remember { mutableStateOf("https://ai.jklqw.local:8443") }
    var newOfflineMock by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF15161A),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(28.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top Brand Header + Close
                Box(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "VaultSync Account",
                        color = OneUiColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.Center)
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(OneUiColors.CardElevated)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                    }
                }

                // Active Account Card (Google-style)
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = OneUiColors.CardSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(22.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AccountAvatarButton(
                                profile = active,
                                firewallRunning = firewallRunning,
                                onClick = {},
                                size = 48.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = active?.displayName ?: "Personal Vault",
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = active?.endpointLabel ?: "Local Offline Vault",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "AES-256-GCM • $totalEncryptedRecords records • 0 Trackers",
                                    color = OneUiColors.CallOutgoingGreen,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onOpenSettings()
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Manage Vault & Settings",
                                color = OneUiColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Quick Control Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AccountQuickChip(
                        title = if (busy) "Syncing..." else "Sync Now",
                        subtitle = "SHA-256",
                        accent = OneUiColors.SimBlue,
                        onClick = {
                            onSyncNow()
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    AccountQuickChip(
                        title = if (firewallRunning) "Firewall ON" else "Firewall OFF",
                        subtitle = "VPN + DNS",
                        accent = if (firewallRunning) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                        onClick = onToggleFirewall,
                        modifier = Modifier.weight(1f)
                    )
                    AccountQuickChip(
                        title = "Bootstrap",
                        subtitle = ".zkcal.json",
                        accent = OneUiColors.AiAccent,
                        onClick = {
                            onDismiss()
                            onExportBootstrap()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Other Accounts / Switcher Card
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = OneUiColors.CardSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(22.dp))
                ) {
                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                        if (others.isNotEmpty()) {
                            Text(
                                text = "Switch vault server",
                                color = OneUiColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                            others.forEachIndexed { idx, prof ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onSwitchAccount(prof.id)
                                            onDismiss()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color(prof.avatarColorHex).copy(alpha = 0.25f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            prof.initials,
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            prof.displayName,
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            prof.endpointLabel,
                                            color = OneUiColors.TextSecondary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "Remove",
                                        color = OneUiColors.CallMissedRed.copy(alpha = 0.85f),
                                        fontSize = 11.5.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onRemoveAccount(prof.id) }
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                if (idx < others.lastIndex) {
                                    HorizontalDivider(
                                        color = OneUiColors.Hairline,
                                        modifier = Modifier.padding(horizontal = 16.dp)
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = OneUiColors.Hairline,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }

                        // Add another vault account toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAddForm = !showAddForm }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.CardElevated),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (showAddForm) "−" else "+",
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = "Add another vault server profile",
                                color = OneUiColors.TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        AnimatedVisibility(visible = showAddForm) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = newName,
                                    onValueChange = { newName = it },
                                    label = { Text("Profile name (e.g. Home Server)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Offline Mock mode", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Switch(checked = newOfflineMock, onCheckedChange = { newOfflineMock = it })
                                }
                                if (!newOfflineMock) {
                                    OutlinedTextField(
                                        value = newDriveUrl,
                                        onValueChange = { newDriveUrl = it },
                                        label = { Text("Drive HTTPS URL") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = newAiUrl,
                                        onValueChange = { newAiUrl = it },
                                        label = { Text("AI Gateway HTTPS URL") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Button(
                                    onClick = {
                                        onAddAccount(newName, newDriveUrl, newAiUrl, newOfflineMock)
                                        newName = ""
                                        showAddForm = false
                                        onDismiss()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Save & Switch Profile")
                                }
                            }
                        }
                    }
                }

                // Bottom Lock Vault Button
                Button(
                    onClick = {
                        onDismiss()
                        onLockVault()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OneUiColors.CallMissedRed.copy(alpha = 0.20f),
                        contentColor = Color(0xFFFF8A82)
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Lock Vault & Wipe Keys from RAM",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountQuickChip(
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(OneUiColors.CardSurface)
            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            color = OneUiColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1
        )
    }
}
