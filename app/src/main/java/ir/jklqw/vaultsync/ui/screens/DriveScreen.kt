package ir.jklqw.vaultsync.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab

import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.core.network.TrafficVerdict
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.theme.OneUiColors

@Composable
fun DriveScreen(
    state: VaultUiState,
    selectedSubTab: DriveSubTab,
    firewallRunning: Boolean,
    onSelectGalleryQuality: (GalleryQualityPreset) -> Unit,
    onToggleAppBypass: (String) -> Unit,
    onExportBootstrap: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenInitialSetup: () -> Unit,
    onSaveConfig: (AllowedServerConfig) -> Unit,
    onStartFirewall: (allAppsMode: Boolean) -> Unit,
    onStopFirewall: () -> Unit,
    onLock: () -> Unit,
    onPickExternalFile: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    topBarTrailing: @Composable (() -> Unit)? = null
) {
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
    var showAppRules by remember { mutableStateOf(false) }

    val logs by TrafficAuditLog.entries.collectAsState()
    val blocked by TrafficAuditLog.blockedCount.collectAsState()
    val allowed by TrafficAuditLog.allowedCount.collectAsState()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Drive", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = OneUiColors.TextPrimary)
                    Text(selectedSubTab.label, fontSize = 12.sp, color = OneUiColors.TextSecondary)
                }
                topBarTrailing?.invoke()
            }
        }

        // Sync Control Card
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("همگام‌سازی رمزنگاری‌شده + تایید SHA-256", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (cfg.useLocalMockDrive) "Drive: شبیه‌ساز محلی (تایید هش فعال)" else cfg.driveBaseUrl,
                                color = OneUiColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        TextButton(onClick = onLock) {
                            Text("قفل خزانه", color = OneUiColors.CallMissedRed)
                        }
                    }

                    state.lastSync?.let { rep ->
                        Text(
                            text = "آخرین سینک: ارسال ${rep.pushed} • تیکه‌های گالری ${rep.chunksUploaded} • هش‌های تاییدشده ${rep.hashesVerified} • کل Blob: ${rep.remoteBlobCount}",
                            color = OneUiColors.CallOutgoingGreen,
                            fontSize = 11.5.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("همگام‌سازی خودکار فعال است", color = OneUiColors.CallOutgoingGreen, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            Text(
                                text = if (state.busy) "در حال همگام‌سازی پس‌زمینه..." else "بدون نیاز به زدن دکمه • رمزنگاری و تایید SHA-256 خودکار",
                                color = OneUiColors.TextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        OutlinedButton(onClick = onRequestPermissions, shape = RoundedCornerShape(18.dp)) {
                            Text("مجوزها")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onExportBootstrap,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("خروجی Bootstrap وب", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenInitialSetup,
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Text("راه‌اندازی اولیه", maxLines = 1)
                        }
                    }
                }
            }
        }

        // Gallery Upload Quality Selector Card
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("کیفیت و حریم خصوصی آپلود گالری", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "عکس‌ها پیش از رمزنگاری در گوشی با کیفیت انتخابی فشرده شده و فایل‌های بالای 1MB به صورت تیکه‌ای (Chunked) با هش SHA-256 جداگانه ارسال می‌شوند.",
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

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("حذف خودکار متادیتای EXIF / GPS دوربین", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                        Switch(checked = stripExif, onCheckedChange = { stripExif = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("سینک خودکار گالری فقط روی Wi-Fi", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                        Switch(checked = wifiOnlyGallery, onCheckedChange = { wifiOnlyGallery = it })
                    }
                }
            }
        }

        // All 9 Synced Modules Grouped One UI Card
        item {
            Text("ماژول‌های رمزنگاری‌شده (با هدر X-Vault-Data-Type + X-Ciphertext-SHA256)", color = OneUiColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
        }
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                Column {
                    SyncModule.entries.forEachIndexed { idx, module ->
                        val count = state.moduleCounts[module] ?: 0
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${module.titleFa} ($count)", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("type=${module.namespace} • ${module.drivePrefix}/ • ${module.domain.info}", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                            }
                            Text(
                                text = "خودکار",
                                color = OneUiColors.CallOutgoingGreen,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (idx < SyncModule.entries.lastIndex) {
                            HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }

        // Traffic Restrictor VPN Firewall Card (with DNS Sniffer + NetGuard-style Per-App Rules)
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("محدودکننده ترافیک + رصدگر DNS (VpnService)", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "تمام بسته‌های غیرمجاز و کوئری‌های DNS به دامنه‌های ترکر در سطح کرنل مسدود و نام دامنه در لاگ زیر ثبت می‌شود.",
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
                        OutlinedButton(onClick = { TrafficAuditLog.clear() }, shape = RoundedCornerShape(18.dp)) {
                            Text("پاکسازی لاگ")
                        }
                    }
                    TextButton(onClick = { showAppRules = !showAppRules }) {
                        Text(
                            if (showAppRules) "بستن لیست برنامه‌های گوشی" else "مدیریت دسترسی برنامه‌ها (سبک NetGuard • ${cfg.firewallBypassPackages.size} استثنا)",
                            color = OneUiColors.SimBlue,
                            fontSize = 12.sp
                        )
                    }
                    if (showAppRules && state.installedApps.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.installedApps.take(25).forEach { app ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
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

        // Allowed Server + AI Gateway + Auto-Lock + Signature Policy Card
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("تنظیمات سرور Drive، AI سایت، قفل خودکار و امضا", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)

                    // Auto-lock timeout selector
                    Text("قفل خودکار خزانه پس از عدم فعالیت (دقیقه):", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "خاموش", 1 to "۱ د", 5 to "۵ د", 15 to "۱۵ د").forEach { (m, label) ->
                            val active = autoLockMins == m
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardElevated)
                                    .clickable { autoLockMins = m }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(label, color = OneUiColors.TextPrimary, fontSize = 12.sp)
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("شبیه‌ساز محلی Drive (آفلاین)", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                        Switch(checked = useMockDrive, onCheckedChange = { useMockDrive = it })
                    }
                    OutlinedTextField(value = driveUrl, onValueChange = { driveUrl = it }, label = { Text("آدرس HTTPS سرور Drive") }, modifier = Modifier.fillMaxWidth())

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("شبیه‌ساز محلی AI (آفلاین)", color = OneUiColors.TextPrimary, fontSize = 13.sp)
                        Switch(checked = useMockAi, onCheckedChange = { useMockAi = it })
                    }
                    OutlinedTextField(value = aiUrl, onValueChange = { aiUrl = it }, label = { Text("آدرس HTTPS سرور AI سایت شما") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = aiPath, onValueChange = { aiPath = it }, label = { Text("مسیر API چت AI") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = aiModel, onValueChange = { aiModel = it }, label = { Text("نام مدل AI") }, modifier = Modifier.fillMaxWidth())

                    OutlinedTextField(value = hostsRaw, onValueChange = { hostsRaw = it }, label = { Text("دامنه‌های مجاز (Allowed Hosts)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = ipsRaw, onValueChange = { ipsRaw = it }, label = { Text("آی‌پی‌های مجاز (Allowed IPs)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pinsRaw, onValueChange = { pinsRaw = it }, label = { Text("پین گواهی TLS SPKI SHA-256") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pubKey, onValueChange = { pubKey = it }, label = { Text("کلید عمومی امضای سرور (Base64)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("توکن Bearer") }, modifier = Modifier.fillMaxWidth())

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("رد کردن پاسخ در صورت خطای امضای سرور (Strict)", color = OneUiColors.TextPrimary, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                        Switch(checked = strictSig, onCheckedChange = { strictSig = it })
                    }

                    Button(
                        onClick = {
                            onSaveConfig(
                                AllowedServerConfig(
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
                                    onboardingCompleted = cfg.onboardingCompleted
                                )
                            )
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("ذخیره سیاست کامل") }
                }
            }
        }

        // Traffic Audit Log Card
        if (logs.isNotEmpty()) {
            item {
                Text("لاگ زنده ممیزی ترافیک و DNS (${logs.size})", color = OneUiColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
            }
            item {
                Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        logs.take(30).forEachIndexed { idx, entry ->
                            val c = when (entry.verdict) {
                                TrafficVerdict.BLOCKED -> OneUiColors.CallMissedRed
                                TrafficVerdict.ALLOWED, TrafficVerdict.SIGNATURE_OK -> OneUiColors.CallOutgoingGreen
                                TrafficVerdict.SIGNATURE_WARN -> OneUiColors.AiAccent
                            }
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text("[${entry.timestamp}] ${entry.verdict} • ${entry.layer} • ${entry.protocol}", color = c, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(entry.destination, color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                                Text(entry.detail, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                            }
                            if (idx < minOf(logs.size, 30) - 1) {
                                HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
