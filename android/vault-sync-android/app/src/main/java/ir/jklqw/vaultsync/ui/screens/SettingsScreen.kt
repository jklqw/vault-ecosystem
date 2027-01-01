package ir.jklqw.vaultsync.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.app.WallpaperManager
import android.graphics.Bitmap
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.core.network.TrafficVerdict
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import ir.jklqw.vaultsync.core.launcher.LauncherDoubleTapAction
import ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherSwipeDownAction
import ir.jklqw.vaultsync.core.launcher.VaultDockMode
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import ir.jklqw.vaultsync.ui.theme.VaultAccentPreset
import ir.jklqw.vaultsync.ui.theme.VaultThemeMode

private enum class SettingsCategory(val label: String) {
    SECURITY("Security"),
    FIREWALL("Firewall"),
    SERVER("Server & AI"),
    MEDIA("Gallery")
}

/**
 * Unified Settings Center opened from the Google-style Account Menu.
 * Consolidates Security/Auto-Lock, VPN Firewall & DNS Audit Log, Drive/AI Server Policy,
 * Gallery Privacy, and System Roles out of the Drive file-manager tab.
 */
@Composable
fun SettingsScreen(
    state: VaultUiState,
    firewallRunning: Boolean,
    onBack: () -> Unit,
    onSelectGalleryQuality: (GalleryQualityPreset) -> Unit,
    onToggleAppBypass: (String) -> Unit,
    onExportBootstrap: () -> Unit,
    onImportBootstrap: () -> Unit = {},
    onSyncRemoteBootstrap: (passphrase: String, recoveryKey: String?) -> Unit = { _, _ -> },
    onRequestPermissions: () -> Unit,
    onRequestDialerRole: () -> Unit,
    onRequestSmsRole: () -> Unit,
    onRequestHomeRole: () -> Unit = {},
    onOpenNotificationAccess: () -> Unit = {},
    onToggleFirewallDots: (Boolean) -> Unit = {},
    onToggleNotificationDots: (Boolean) -> Unit = {},
    onBackupLauncherLayout: () -> Unit = {},
    onRestoreLauncherLayout: () -> Unit = {},
    notificationAccessConnected: Boolean = false,
    onOpenInitialSetup: () -> Unit,
    onSaveConfig: (AllowedServerConfig) -> Unit,
    onStartFirewall: (allAppsMode: Boolean) -> Unit,
    onStopFirewall: () -> Unit,
    onLock: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var selectedCategory by remember { mutableStateOf(SettingsCategory.SECURITY) }
    var blackWallpaperApplied by remember { mutableStateOf(false) }
    val cfg = state.serverConfig

    var useMockDrive by remember(cfg) { mutableStateOf(cfg.useLocalMockDrive) }
    var driveUrl by remember(cfg) { mutableStateOf(cfg.driveBaseUrl) }
    var useMockAi by remember(cfg) { mutableStateOf(cfg.useLocalMockAi) }
    var aiUrl by remember(cfg) { mutableStateOf(cfg.aiBaseUrl) }
    var aiPath by remember(cfg) { mutableStateOf(cfg.aiEndpointPath) }
    var aiModel by remember(cfg) { mutableStateOf(cfg.aiModelName) }
    var hostsRaw by remember(cfg) { mutableStateOf(cfg.allowedHosts.joinToString(", ")) }
    var ipsRaw by remember(cfg) { mutableStateOf(cfg.allowedIps.joinToString(", ")) }
    var pinsRaw by remember(cfg) { mutableStateOf(cfg.spkiSha256Pins.joinToString(", ")) }
    var pubKey by remember(cfg) { mutableStateOf(cfg.serverPublicKeyBase64) }
    var strictSig by remember(cfg) { mutableStateOf(cfg.strictSignatureCheck) }
    var token by remember(cfg) { mutableStateOf(cfg.authToken) }
    var allAppsMode by remember(cfg) { mutableStateOf(cfg.firewallModeAllApps) }
    var stripExif by remember(cfg) { mutableStateOf(cfg.stripGalleryExif) }
    var wifiOnlyGallery by remember(cfg) { mutableStateOf(cfg.syncGalleryWifiOnly) }
    var autoLockMins by remember(cfg) { mutableIntStateOf(cfg.autoLockMinutes) }
    var themeMode by remember(cfg) { mutableStateOf(VaultThemeMode.fromStored(cfg.themeMode)) }
    var dualModeLock by remember(cfg) { mutableStateOf(cfg.launcherDualModeLock) }
    var drawerCols by remember(cfg) { mutableIntStateOf(cfg.drawerColumns) }
    var swipeDownAction by remember(cfg) { mutableStateOf(LauncherSwipeDownAction.fromStored(cfg.swipeDownAction)) }
    var doubleTapAction by remember(cfg) { mutableStateOf(LauncherDoubleTapAction.fromStored(cfg.doubleTapHomeAction)) }
    var iconShape by remember(cfg) { mutableStateOf(LauncherIconShape.fromStored(cfg.iconShape)) }
    var dockMode by remember(cfg) { mutableStateOf(VaultDockMode.fromStored(cfg.dockMode)) }
    var wallpaperScrim by remember(cfg) { mutableStateOf(cfg.wallpaperScrimAlpha) }
    var accentPreset by remember(cfg) { mutableStateOf(VaultAccentPreset.fromStored(cfg.accentPreset)) }
    var nowBarEnabled by remember(cfg) { mutableStateOf(cfg.nowBarEnabled) }
    var edgePanelEnabled by remember(cfg) { mutableStateOf(cfg.edgePanelEnabled) }
    var authBoundBiometric by remember(cfg) { mutableStateOf(cfg.authBoundBiometric) }
    var biometricPasskeyEnabled by remember(cfg) { mutableStateOf(cfg.biometricPasskeyEnabled) }
    var lockOnlyOnScreenOff by remember(cfg) { mutableStateOf(cfg.lockOnlyOnScreenOff) }
    var promoAlgo by remember(cfg) { mutableStateOf(AppPromotionAlgorithm.fromStored(cfg.appPromotionAlgorithm)) }
    var showAppRules by remember { mutableStateOf(false) }

    val logs by TrafficAuditLog.entries.collectAsState()
    val blocked by TrafficAuditLog.blockedCount.collectAsState()
    val allowed by TrafficAuditLog.allowedCount.collectAsState()

    fun buildConfig(): AllowedServerConfig = AllowedServerConfig(
        useLocalMockDrive = useMockDrive,
        driveBaseUrl = driveUrl.trim(),
        useLocalMockAi = useMockAi,
        aiBaseUrl = aiUrl.trim(),
        aiEndpointPath = aiPath.trim(),
        aiModelName = aiModel.trim(),
        allowedHosts = hostsRaw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
        allowedIps = ipsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        spkiSha256Pins = pinsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        serverPublicKeyBase64 = pubKey.trim(),
        strictSignatureCheck = strictSig,
        authToken = token.trim(),
        firewallModeAllApps = allAppsMode,
        firewallBypassPackages = cfg.firewallBypassPackages,
        galleryQuality = cfg.galleryQuality,
        stripGalleryExif = stripExif,
        syncGalleryWifiOnly = wifiOnlyGallery,
        autoLockMinutes = autoLockMins,
        onboardingCompleted = cfg.onboardingCompleted,
        themeMode = themeMode.name,
        launcherDualModeLock = dualModeLock,
        drawerColumns = drawerCols,
        swipeDownAction = swipeDownAction.name,
        doubleTapHomeAction = doubleTapAction.name,
        iconShape = iconShape.name,
        wallpaperScrimAlpha = wallpaperScrim,
        dockMode = dockMode.name,
        dockAppPackages = cfg.dockAppPackages,
        accentPreset = accentPreset.name,
        nowBarEnabled = nowBarEnabled,
        edgePanelEnabled = edgePanelEnabled,
        authBoundBiometric = authBoundBiometric,
        biometricPasskeyEnabled = biometricPasskeyEnabled,
        lockOnlyOnScreenOff = lockOnlyOnScreenOff,
        appPromotionAlgorithm = promoAlgo.name,
        blackBackgroundTipDismissed = cfg.blackBackgroundTipDismissed
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
            .navigationBarsPadding()
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(OneUiColors.CardSurface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                SettingsBackArrowIcon(color = OneUiColors.TextPrimary)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Vault Settings",
                    color = OneUiColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Zero-Knowledge • Firewall • Server Policy",
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.5.sp
                )
            }
            TextButton(onClick = onLock) {
                Text("Lock", color = OneUiColors.CallMissedRed, fontWeight = FontWeight.SemiBold)
            }
        }

        // Category Selector Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SettingsCategory.entries.forEach { cat ->
                val active = cat == selectedCategory
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardSurface)
                        .border(
                            1.dp,
                            if (active) OneUiColors.IslandBorder else OneUiColors.Hairline,
                            RoundedCornerShape(16.dp)
                        )
                        .clickable { selectedCategory = cat }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = cat.label,
                        color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedCategory) {
                SettingsCategory.SECURITY -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "قفل خودکار و مدیریت خزانه",
                                    color = OneUiColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "قفل خودکار پس از عدم فعالیت (پاک کردن کلیدها از RAM):",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(0 to "Off", 1 to "1m", 5 to "5m", 15 to "15m", 30 to "30m").forEach { (m, label) ->
                                        val active = autoLockMins == m
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                .clickable {
                                                    autoLockMins = m
                                                    onSaveConfig(buildConfig().copy(autoLockMinutes = m))
                                                }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }

                                // Pure Black AMOLED Background Recommendation Card
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color(0xFF0B0C10),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "پیشنهاد VaultSync: پس‌زمینه مشکی مطلق (Pure Black)",
                                            color = OneUiColors.CallOutgoingGreen,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "برای بهترین کنتراست ویجت‌ها، ظاهر یکدست و کاهش مصرف باتری نمایشگرهای OLED/AMOLED پیشنهاد می‌کنیم تم AMOLED یا والپیپر مشکی مطلق بگذارید.",
                                            color = OneUiColors.TextSecondary,
                                            fontSize = 11.sp,
                                            lineHeight = 16.sp
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (themeMode != VaultThemeMode.AMOLED) {
                                                OutlinedButton(
                                                    onClick = {
                                                        themeMode = VaultThemeMode.AMOLED
                                                        onSaveConfig(buildConfig().copy(themeMode = VaultThemeMode.AMOLED.name))
                                                    },
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("تم مشکی AMOLED", fontSize = 11.sp, maxLines = 1)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val ok = runCatching {
                                                        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                                                        bmp.eraseColor(android.graphics.Color.BLACK)
                                                        WallpaperManager.getInstance(context).setBitmap(bmp)
                                                        true
                                                    }.getOrDefault(false)
                                                    blackWallpaperApplied = ok
                                                    if (ok) onSaveConfig(buildConfig().copy(themeMode = VaultThemeMode.AMOLED.name, blackBackgroundTipDismissed = true))
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(
                                                    text = if (blackWallpaperApplied) "والپیپر مشکی اعمال شد ✓" else "تنظیم والپیپر مشکی",
                                                    fontSize = 11.sp,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                Text(
                                    "پوسته ظاهری (Theme Mode):",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    VaultThemeMode.entries.forEach { mode ->
                                        val active = themeMode == mode
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                .clickable {
                                                    themeMode = mode
                                                    onSaveConfig(buildConfig().copy(themeMode = mode.name))
                                                }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = mode.label,
                                                color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = onExportBootstrap,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Export .zkcal.json", maxLines = 1, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onImportBootstrap,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Import .zkcal.json", maxLines = 1, fontSize = 12.sp)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    var showBootstrapDialog by remember { mutableStateOf(false) }
                                    OutlinedButton(
                                        onClick = { showBootstrapDialog = true },
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Drive v2 Bootstrap", maxLines = 1, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onBack()
                                            onOpenInitialSetup()
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Setup Wizard", maxLines = 1, fontSize = 12.sp)
                                    }
                                    if (showBootstrapDialog) {
                                        var bootPass by remember { mutableStateOf("") }
                                        var bootRec by remember { mutableStateOf("") }
                                        androidx.compose.material3.AlertDialog(
                                            onDismissRequest = { showBootstrapDialog = false },
                                            title = { Text("Sync Remote v2 Vault Bootstrap") },
                                            text = {
                                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedTextField(
                                                        value = bootPass,
                                                        onValueChange = { bootPass = it },
                                                        label = { Text("Vault Passphrase") },
                                                        singleLine = true
                                                    )
                                                    OutlinedTextField(
                                                        value = bootRec,
                                                        onValueChange = { bootRec = it },
                                                        label = { Text("Recovery Key (optional, 53 chars)") },
                                                        singleLine = true
                                                    )
                                                }
                                            },
                                            confirmButton = {
                                                TextButton(
                                                    onClick = {
                                                        showBootstrapDialog = false
                                                        onSyncRemoteBootstrap(bootPass, bootRec.ifBlank { null })
                                                    },
                                                    enabled = bootPass.isNotBlank() || bootRec.isNotBlank()
                                                ) { Text("Sync") }
                                            },
                                            dismissButton = {
                                                TextButton(onClick = { showBootstrapDialog = false }) { Text("Cancel") }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "نقش‌های پیش‌فرض و مجوزهای سیستم",
                                    color = OneUiColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                RoleStatusRow(
                                    title = "Default Home Launcher",
                                    granted = state.setupReadiness.isDefaultHome,
                                    onAction = onRequestHomeRole
                                )
                                HorizontalDivider(color = OneUiColors.Hairline)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Fingerprint / Passkey Auto-Unlock", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("Automatically unlock Launcher Vault when phone unlocks via Fingerprint/Passkey", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = biometricPasskeyEnabled,
                                        onCheckedChange = {
                                            biometricPasskeyEnabled = it
                                            onSaveConfig(buildConfig().copy(biometricPasskeyEnabled = it))
                                        }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Auth-Bound Biometric Key", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("Require biometric prompt per CryptoObject unwrap (AndroidKeyStore)", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = authBoundBiometric,
                                        onCheckedChange = {
                                            authBoundBiometric = it
                                            onSaveConfig(buildConfig().copy(authBoundBiometric = it))
                                        }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Stay Unlocked Until Screen Locks", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("Only wipe RAM keys when the phone screen turns off/locks", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = lockOnlyOnScreenOff,
                                        onCheckedChange = {
                                            lockOnlyOnScreenOff = it
                                            onSaveConfig(buildConfig().copy(lockOnlyOnScreenOff = it))
                                        }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Dual-Mode Launcher Lock", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("Keep everyday apps & sensors usable while encrypted Vault stays locked", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = dualModeLock,
                                        onCheckedChange = {
                                            dualModeLock = it
                                            onSaveConfig(buildConfig().copy(launcherDualModeLock = it))
                                        }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("App Drawer Grid Columns", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(4, 5).forEach { cols ->
                                            val active = drawerCols == cols
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                    .clickable {
                                                        drawerCols = cols
                                                        onSaveConfig(buildConfig().copy(drawerColumns = cols))
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                                            ) {
                                                Text("${cols} col", color = OneUiColors.TextPrimary, fontSize = 11.5.sp)
                                            }
                                        }
                                    }
                                }
                                Text("Accent & Material You Palette:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    VaultAccentPreset.entries.forEach { preset ->
                                        val active = accentPreset == preset
                                        val dotColor = Color(preset.primaryHex)
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (active) dotColor.copy(alpha = 0.24f) else OneUiColors.CardElevated)
                                                .border(1.dp, if (active) dotColor else OneUiColors.Hairline, RoundedCornerShape(14.dp))
                                                .clickable {
                                                    accentPreset = preset
                                                    onSaveConfig(buildConfig().copy(accentPreset = preset.name))
                                                }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(dotColor)
                                            )
                                            Text(
                                                text = preset.label,
                                                color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("One UI Now Bar (Media / Focus / Call)", color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                    Switch(
                                        checked = nowBarEnabled,
                                        onCheckedChange = {
                                            nowBarEnabled = it
                                            onSaveConfig(buildConfig().copy(nowBarEnabled = it))
                                        }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Right-Edge Quick Panel", color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                    Switch(
                                        checked = edgePanelEnabled,
                                        onCheckedChange = {
                                            edgePanelEnabled = it
                                            onSaveConfig(buildConfig().copy(edgePanelEnabled = it))
                                        }
                                    )
                                }

                                Text("الگوریتم هوشمند اولویت و بزرگ‌نمایی برنامه‌ها:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AppPromotionAlgorithm.entries.forEach { algo ->
                                        val active = promoAlgo == algo
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (active) OneUiColors.AccentPrimary.copy(alpha = 0.18f) else OneUiColors.CardElevated)
                                                .border(
                                                    width = if (active) 1.2.dp else 0.8.dp,
                                                    color = if (active) OneUiColors.AccentPrimary else OneUiColors.Hairline,
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                                .clickable {
                                                    promoAlgo = algo
                                                    onSaveConfig(buildConfig().copy(appPromotionAlgorithm = algo.name))
                                                }
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = algo.titleFa,
                                                    color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = algo.formulaTag,
                                                    color = if (active) OneUiColors.AccentPrimary else OneUiColors.TextSecondary,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            Text(
                                                text = algo.descriptionFa,
                                                color = OneUiColors.TextSecondary,
                                                fontSize = 10.5.sp,
                                                lineHeight = 14.sp
                                            )
                                        }
                                    }
                                }

                                Text("App Icon Shape:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LauncherIconShape.entries.forEach { sh ->
                                        val active = iconShape == sh
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                .clickable {
                                                    iconShape = sh
                                                    onSaveConfig(buildConfig().copy(iconShape = sh.name))
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(sh.label, color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary, fontSize = 10.5.sp, maxLines = 1)
                                        }
                                    }
                                }

                                Text("Bottom Floating Dock Mode:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    VaultDockMode.entries.forEach { dm ->
                                        val active = dockMode == dm
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                .clickable {
                                                    dockMode = dm
                                                    onSaveConfig(buildConfig().copy(dockMode = dm.name))
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(dm.label, color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
                                        }
                                    }
                                }

                                if (themeMode == VaultThemeMode.WALLPAPER) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "Wallpaper Dimming Scrim: ${(wallpaperScrim * 100).toInt()}%",
                                            color = OneUiColors.TextSecondary,
                                            fontSize = 11.5.sp
                                        )
                                        Slider(
                                            value = wallpaperScrim,
                                            onValueChange = { wallpaperScrim = it },
                                            onValueChangeFinished = {
                                                onSaveConfig(buildConfig().copy(wallpaperScrimAlpha = wallpaperScrim))
                                            },
                                            valueRange = 0.15f..0.88f
                                        )
                                    }
                                }

                                Text("Swipe Down on Home Header:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LauncherSwipeDownAction.entries.forEach { act ->
                                        val active = swipeDownAction == act
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                .clickable {
                                                    swipeDownAction = act
                                                    onSaveConfig(buildConfig().copy(swipeDownAction = act.name))
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(act.label, color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
                                        }
                                    }
                                }

                                Text("Double-Tap Home Header:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LauncherDoubleTapAction.entries.forEach { act ->
                                        val active = doubleTapAction == act
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                                .clickable {
                                                    doubleTapAction = act
                                                    onSaveConfig(buildConfig().copy(doubleTapHomeAction = act.name))
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(act.label, color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Firewall Dots on App Icons", color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                    Switch(checked = state.launcherPrivacy.showFirewallDots, onCheckedChange = onToggleFirewallDots)
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Local Notification Dots on Icons", color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                    Switch(checked = state.launcherPrivacy.showNotificationDots, onCheckedChange = onToggleNotificationDots)
                                }

                                RoleStatusRow(
                                    title = "Local Notification Dots Access (RAM-only)",
                                    granted = notificationAccessConnected,
                                    onAction = onOpenNotificationAccess
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = onBackupLauncherLayout,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Backup Layout", fontSize = 11.5.sp, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = onRestoreLauncherLayout,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Restore Layout", fontSize = 11.5.sp, maxLines = 1)
                                    }
                                }

                                HorizontalDivider(color = OneUiColors.Hairline)
                                RoleStatusRow(
                                    title = "Default Phone App (Dialer)",
                                    granted = state.setupReadiness.isDefaultDialer,
                                    onAction = onRequestDialerRole
                                )
                                HorizontalDivider(color = OneUiColors.Hairline)
                                RoleStatusRow(
                                    title = "Default SMS App",
                                    granted = state.setupReadiness.isDefaultSms,
                                    onAction = onRequestSmsRole
                                )
                                HorizontalDivider(color = OneUiColors.Hairline)
                                OutlinedButton(
                                    onClick = onRequestPermissions,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Request All Sync Permissions")
                                }
                            }
                        }
                    }
                }

                SettingsCategory.FIREWALL -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "محدودکننده ترافیک + رصدگر DNS (VpnService)",
                                    color = OneUiColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "تمام بسته‌های غیرمجاز و کوئری‌های DNS به دامنه‌های ترکر در سطح کرنل مسدود و در لاگ زیر ثبت می‌شوند.",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("اعمال روی تمام برنامه‌های گوشی", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Switch(checked = allAppsMode, onCheckedChange = { allAppsMode = it })
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            if (firewallRunning) onStopFirewall() else onStartFirewall(allAppsMode)
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (firewallRunning) OneUiColors.CallMissedRed else OneUiColors.CallOutgoingGreen
                                        ),
                                        shape = RoundedCornerShape(18.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(if (firewallRunning) "توقف فایروال" else "فعال‌سازی فایروال")
                                    }
                                    OutlinedButton(
                                        onClick = { TrafficAuditLog.clear() },
                                        shape = RoundedCornerShape(18.dp)
                                    ) {
                                        Text("پاکسازی لاگ")
                                    }
                                }
                                TextButton(onClick = { showAppRules = !showAppRules }) {
                                    Text(
                                        if (showAppRules) "بستن لیست برنامه‌ها"
                                        else "مدیریت استثنای برنامه‌ها (سبک NetGuard • ${cfg.firewallBypassPackages.size} استثنا)",
                                        color = OneUiColors.SimBlue,
                                        fontSize = 12.sp
                                    )
                                }
                                if (showAppRules && state.installedApps.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        state.installedApps.take(30).forEach { app ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 2.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(app.label, color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                                    Text(app.packageName, color = OneUiColors.TextSecondary, fontSize = 10.sp)
                                                }
                                                Checkbox(
                                                    checked = app.bypassFirewall,
                                                    onCheckedChange = { onToggleAppBypass(app.packageName) }
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = "مسدودشده: $blocked • مجاز: $allowed • ترکرهای داخلی: 0",
                                    color = OneUiColors.CallOutgoingGreen,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    if (logs.isNotEmpty()) {
                        item {
                            Text(
                                "لاگ زنده ممیزی ترافیک و DNS (${logs.size})",
                                color = OneUiColors.TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 6.dp)
                            )
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = OneUiColors.CardSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column {
                                    logs.take(35).forEachIndexed { idx, entry ->
                                        val c = when (entry.verdict) {
                                            TrafficVerdict.BLOCKED -> OneUiColors.CallMissedRed
                                            TrafficVerdict.ALLOWED, TrafficVerdict.SIGNATURE_OK -> OneUiColors.CallOutgoingGreen
                                            TrafficVerdict.SIGNATURE_WARN -> OneUiColors.AiAccent
                                        }
                                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                            Text(
                                                "[${entry.timestamp}] ${entry.verdict} • ${entry.layer} • ${entry.protocol}",
                                                color = c,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(entry.destination, color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                            Text(entry.detail, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        if (idx < minOf(logs.size, 35) - 1) {
                                            HorizontalDivider(
                                                color = OneUiColors.Hairline,
                                                modifier = Modifier.padding(horizontal = 16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SettingsCategory.SERVER -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "تنظیمات سرور Drive، AI سایت و امضای سرور",
                                    color = OneUiColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("شبیه‌ساز محلی Drive (آفلاین)", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Switch(checked = useMockDrive, onCheckedChange = { useMockDrive = it })
                                }
                                OutlinedTextField(
                                    value = driveUrl,
                                    onValueChange = { driveUrl = it },
                                    label = { Text("آدرس HTTPS سرور Drive") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("شبیه‌ساز محلی AI (آفلاین)", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Switch(checked = useMockAi, onCheckedChange = { useMockAi = it })
                                }
                                OutlinedTextField(
                                    value = aiUrl,
                                    onValueChange = { aiUrl = it },
                                    label = { Text("آدرس HTTPS سرور AI سایت") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = aiPath,
                                    onValueChange = { aiPath = it },
                                    label = { Text("مسیر API چت AI") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = aiModel,
                                    onValueChange = { aiModel = it },
                                    label = { Text("نام مدل AI پیش‌فرض") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = hostsRaw,
                                    onValueChange = { hostsRaw = it },
                                    label = { Text("دامنه‌های مجاز (Allowed Hosts)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = ipsRaw,
                                    onValueChange = { ipsRaw = it },
                                    label = { Text("آی‌پی‌های مجاز (Allowed IPs)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = pinsRaw,
                                    onValueChange = { pinsRaw = it },
                                    label = { Text("پین گواهی TLS SPKI SHA-256") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = pubKey,
                                    onValueChange = { pubKey = it },
                                    label = { Text("کلید عمومی امضای سرور (Base64)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = token,
                                    onValueChange = { token = it },
                                    label = { Text("توکن Bearer") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "رد کردن پاسخ در صورت خطای امضای سرور (Strict)",
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Switch(checked = strictSig, onCheckedChange = { strictSig = it })
                                }
                                Button(
                                    onClick = { onSaveConfig(buildConfig()) },
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("ذخیره سیاست کامل")
                                }
                            }
                        }
                    }
                }

                SettingsCategory.MEDIA -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "کیفیت و حریم خصوصی آپلود گالری",
                                    color = OneUiColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "عکس‌ها پیش از رمزنگاری با کیفیت انتخابی فشرده و فایل‌های بالای 1MB تیکه‌بندی (Chunked) با هش SHA-256 مستقل ارسال می‌شوند.",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                                GalleryQualityPreset.entries.forEach { preset ->
                                    val active = cfg.galleryQuality == preset
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                            .clickable { onSelectGalleryQuality(preset) }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(preset.titleFa, color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                            Text(preset.subtitleFa, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        if (active) {
                                            Text("✓", color = OneUiColors.CallOutgoingGreen, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("حذف خودکار متادیتای EXIF / GPS", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Switch(
                                        checked = stripExif,
                                        onCheckedChange = {
                                            stripExif = it
                                            onSaveConfig(buildConfig().copy(stripGalleryExif = it))
                                        }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("سینک گالری فقط روی Wi-Fi", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                                    Switch(
                                        checked = wifiOnlyGallery,
                                        onCheckedChange = {
                                            wifiOnlyGallery = it
                                            onSaveConfig(buildConfig().copy(syncGalleryWifiOnly = it))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleStatusRow(
    title: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (granted) "Active" else "Not set",
                color = if (granted) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                fontSize = 11.5.sp
            )
        }
        if (!granted) {
            TextButton(onClick = onAction) {
                Text("Set Default", color = OneUiColors.SimBlue, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Text("✓", color = OneUiColors.CallOutgoingGreen, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SettingsBackArrowIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(w * 0.56f, h * 0.20f)
            lineTo(w * 0.24f, h * 0.50f)
            lineTo(w * 0.56f, h * 0.80f)
        }
        drawPath(p, color, style = stroke)
        drawLine(color, Offset(w * 0.26f, h * 0.50f), Offset(w * 0.82f, h * 0.50f), 2.dp.toPx(), StrokeCap.Round)
    }
}
