package ir.jklqw.vaultsync.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.ui.SetupReadiness
import ir.jklqw.vaultsync.ui.theme.OneUiColors

private const val TOTAL_STEPS = 4

@Composable
fun InitialSetupScreen(
    config: AllowedServerConfig,
    readiness: SetupReadiness,
    firewallRunning: Boolean,
    onRequestDialerRole: () -> Unit,
    onRequestSmsRole: () -> Unit,
    onRequestHomeRole: () -> Unit = {},
    onRequestCallsAndContactsPerms: () -> Unit,
    onRequestSmsPerms: () -> Unit,
    onRequestMediaPerms: () -> Unit,
    onRequestCalendarPerms: () -> Unit,
    onRequestNotificationPerms: () -> Unit,
    onRequestAllPermissions: () -> Unit,
    onStartFirewall: (allAppsMode: Boolean) -> Unit,
    onStopFirewall: () -> Unit,
    onFinish: (updatedConfig: AllowedServerConfig, collectGrantedNow: Boolean) -> Unit
) {
    var step by remember { mutableIntStateOf(0) }

    // Editable preferences captured during first-run setup
    var galleryQuality by remember(config) { mutableStateOf(config.galleryQuality) }
    var stripExif by remember(config) { mutableStateOf(config.stripGalleryExif) }
    var wifiOnlyGallery by remember(config) { mutableStateOf(config.syncGalleryWifiOnly) }
    var autoLockMins by remember(config) { mutableIntStateOf(config.autoLockMinutes) }
    var promoAlgo by remember(config) { mutableStateOf(AppPromotionAlgorithm.fromStored(config.appPromotionAlgorithm)) }

    var useMockDrive by remember(config) { mutableStateOf(config.useLocalMockDrive) }
    var driveUrl by remember(config) { mutableStateOf(config.driveBaseUrl) }
    var useMockAi by remember(config) { mutableStateOf(config.useLocalMockAi) }
    var aiUrl by remember(config) { mutableStateOf(config.aiBaseUrl) }
    var hostsRaw by remember(config) { mutableStateOf(config.allowedHosts.joinToString(", ")) }
    var ipsRaw by remember(config) { mutableStateOf(config.allowedIps.joinToString(", ")) }
    var authToken by remember(config) { mutableStateOf(config.authToken) }
    var firewallAllApps by remember(config) { mutableStateOf(config.firewallModeAllApps) }
    var collectNow by remember { mutableStateOf(true) }

    fun buildUpdatedConfig(): AllowedServerConfig = config.copy(
        galleryQuality = galleryQuality,
        stripGalleryExif = stripExif,
        syncGalleryWifiOnly = wifiOnlyGallery,
        autoLockMinutes = autoLockMins,
        appPromotionAlgorithm = promoAlgo.name,
        useLocalMockDrive = useMockDrive,
        driveBaseUrl = driveUrl.trim().ifBlank { config.driveBaseUrl },
        useLocalMockAi = useMockAi,
        aiBaseUrl = aiUrl.trim().ifBlank { config.aiBaseUrl },
        allowedHosts = hostsRaw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet().ifEmpty { config.allowedHosts },
        allowedIps = ipsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet().ifEmpty { config.allowedIps },
        authToken = authToken.trim(),
        firewallModeAllApps = firewallAllApps,
        onboardingCompleted = true
    )

    val stepMeta = listOf(
        Triple("اتصال تماس و پیامک", "Calls & Messages", "VaultSync را به جای تماس و پیامک متصل کنید تا همه‌چیز رمزنگاری و سینک شود."),
        Triple("گالری، تقویم و اعلان", "Media & Calendar", "دسترسی‌ها فقط برای رمزنگاری محلی روی گوشی استفاده می‌شوند."),
        Triple("کیفیت گالری و حریم خصوصی", "Quality & Privacy", "وضوح آپلود عکس، حذف EXIF/GPS و زمان قفل خودکار را انتخاب کنید."),
        Triple("سرور سینک و فایروال", "Sync & Firewall", "حالت آفلاین را نگه دارید یا سرور Drive / AI اختصاصی خودتان را وصل کنید.")
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A0D1A), OneUiColors.OledBlack, OneUiColors.OledBlack)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top bar with step pills & Skip
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x1F6366F1))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "STEP ${step + 1} / $TOTAL_STEPS",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF9BA4FF),
                                letterSpacing = 0.6.sp
                            )
                        }
                        Text(
                            text = stepMeta[step].second,
                            fontSize = 12.sp,
                            color = OneUiColors.TextSecondary
                        )
                    }
                    TextButton(onClick = { onFinish(buildUpdatedConfig(), false) }) {
                        Text("رد شدن", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Segmented progress bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeat(TOTAL_STEPS) { idx ->
                        val active = idx <= step
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary else Color(0xFF23232A)
                                )
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = stepMeta[step].first,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    color = OneUiColors.TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stepMeta[step].third,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = OneUiColors.TextSecondary
                )
            }

            // Step Content
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(tween(240)) { it / 3 * dir } + fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(200)) { -it / 3 * dir } + fadeOut(tween(150)))
                    },
                    label = "setupStep"
                ) { currentStep ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (currentStep) {
                            0 -> CallsAndMessagesStep(
                                readiness = readiness,
                                onRequestHomeRole = onRequestHomeRole,
                                onRequestDialerRole = onRequestDialerRole,
                                onRequestSmsRole = onRequestSmsRole,
                                onRequestCallsAndContactsPerms = onRequestCallsAndContactsPerms,
                                onRequestSmsPerms = onRequestSmsPerms
                            )
                            1 -> MediaAndCalendarStep(
                                readiness = readiness,
                                onRequestMediaPerms = onRequestMediaPerms,
                                onRequestCalendarPerms = onRequestCalendarPerms,
                                onRequestNotificationPerms = onRequestNotificationPerms,
                                onRequestAllPermissions = onRequestAllPermissions
                            )
                            2 -> QualityAndPrivacyStep(
                                selectedQuality = galleryQuality,
                                onSelectQuality = { galleryQuality = it },
                                selectedAlgorithm = promoAlgo,
                                onSelectAlgorithm = { promoAlgo = it },
                                stripExif = stripExif,
                                onToggleStripExif = { stripExif = it },
                                wifiOnlyGallery = wifiOnlyGallery,
                                onToggleWifiOnly = { wifiOnlyGallery = it },
                                autoLockMins = autoLockMins,
                                onSelectAutoLock = { autoLockMins = it }
                            )
                            else -> ServerAndFirewallStep(
                                useMockDrive = useMockDrive,
                                onToggleMockDrive = { useMockDrive = it },
                                driveUrl = driveUrl,
                                onDriveUrlChange = { driveUrl = it },
                                useMockAi = useMockAi,
                                onToggleMockAi = { useMockAi = it },
                                aiUrl = aiUrl,
                                onAiUrlChange = { aiUrl = it },
                                hostsRaw = hostsRaw,
                                onHostsChange = { hostsRaw = it },
                                ipsRaw = ipsRaw,
                                onIpsChange = { ipsRaw = it },
                                authToken = authToken,
                                onAuthTokenChange = { authToken = it },
                                firewallRunning = firewallRunning,
                                firewallAllApps = firewallAllApps,
                                onToggleFirewallAllApps = { firewallAllApps = it },
                                onStartFirewall = { onStartFirewall(firewallAllApps) },
                                onStopFirewall = onStopFirewall,
                                collectNow = collectNow,
                                onToggleCollectNow = { collectNow = it }
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            // Bottom Navigation Bar
            Surface(
                color = Color(0xFF0B0B0E),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(width = 1.dp, color = Color(0xFF1E1E24))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (step > 0) {
                        OutlinedButton(
                            onClick = { step -= 1 },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("قبلی", fontSize = 13.5.sp)
                        }
                    }

                    Button(
                        onClick = {
                            if (step < TOTAL_STEPS - 1) {
                                step += 1
                            } else {
                                onFinish(buildUpdatedConfig(), collectNow)
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(
                            text = if (step < TOTAL_STEPS - 1) "مرحله بعد" else "تکمیل و ورود به برنامه",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallsAndMessagesStep(
    readiness: SetupReadiness,
    onRequestHomeRole: () -> Unit,
    onRequestDialerRole: () -> Unit,
    onRequestSmsRole: () -> Unit,
    onRequestCallsAndContactsPerms: () -> Unit,
    onRequestSmsPerms: () -> Unit
) {
    val setupCtx = LocalContext.current
    var pureBlackSet by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFF0A0C10),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "پیشنهاد VaultSync: پس‌زمینه مشکی مطلق (AMOLED)",
                color = OneUiColors.CallOutgoingGreen,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "برای بهترین کنتراست ویجت‌ها و کمترین مصرف باتری نمایشگر، پیشنهاد می‌کنیم با یک لمس والپیپر را مشکی مطلق کنید.",
                color = OneUiColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp
            )
            Button(
                onClick = {
                    val ok = runCatching {
                        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.BLACK)
                        WallpaperManager.getInstance(setupCtx).setBitmap(bmp)
                        true
                    }.getOrDefault(false)
                    pureBlackSet = ok
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (pureBlackSet) Color(0xFF1F2A22) else OneUiColors.CallOutgoingGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (pureBlackSet) "والپیپر مشکی مطلق اعمال شد ✓" else "اعمال والپیپر مشکی مطلق",
                    color = if (pureBlackSet) OneUiColors.CallOutgoingGreen else Color.Black,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
    SetupActionCard(
        badge = "HOME",
        badgeColor = Color(0xFF6366F1),
        title = "لانچر صفحه اصلی (Default Home Launcher)",
        subtitle = "استفاده از VaultSync به عنوان صفحه اصلی گوشی با داشبورد Bento و App Drawer",
        connected = readiness.isDefaultHome,
        actionLabel = if (readiness.isDefaultHome) "متصل" else "تنظیم لانچر",
        onClick = onRequestHomeRole
    )
    SetupActionCard(
        badge = "TEL",
        badgeColor = OneUiColors.CallOutgoingGreen,
        title = "اپلیکیشن پیش‌فرض تماس (Dialer)",
        subtitle = "مدیریت تماس‌ها، شماره‌گیر هوشمند T9 فارسی/انگلیسی و ثبت رمزنگاری‌شده سابقه تماس",
        connected = readiness.isDefaultDialer,
        actionLabel = if (readiness.isDefaultDialer) "متصل" else "تنظیم پیش‌فرض",
        onClick = onRequestDialerRole
    )
    SetupActionCard(
        badge = "SMS",
        badgeColor = OneUiColors.SimBlue,
        title = "اپلیکیشن پیش‌فرض پیامک (SMS)",
        subtitle = "دریافت و ارسال پیامک، رمزنگاری خطی [ZK1] و چت‌های مستقل با AI سایت در Messenger",
        connected = readiness.isDefaultSms,
        actionLabel = if (readiness.isDefaultSms) "متصل" else "تنظیم پیش‌فرض",
        onClick = onRequestSmsRole
    )
    SetupActionCard(
        badge = "CNT",
        badgeColor = Color(0xFF818CF8),
        title = "دسترسی مخاطبین و تاریخچه تماس",
        subtitle = "خواندن و رمزنگاری مخاطبین، شماره‌گیری مستقیم و خروجی استاندارد vCard (.vcf)",
        connected = readiness.callsAndContactsGranted,
        actionLabel = if (readiness.callsAndContactsGranted) "مجاز" else "اعطای دسترسی",
        onClick = onRequestCallsAndContactsPerms
    )
    SetupActionCard(
        badge = "MSG",
        badgeColor = OneUiColors.AiAccent,
        title = "دسترسی پیامک‌ها",
        subtitle = "آرشیو و رمزنگاری پیامک‌های موجود گوشی قبل از ارسال به Drive",
        connected = readiness.smsPermissionsGranted,
        actionLabel = if (readiness.smsPermissionsGranted) "مجاز" else "اعطای دسترسی",
        onClick = onRequestSmsPerms
    )
}

@Composable
private fun MediaAndCalendarStep(
    readiness: SetupReadiness,
    onRequestMediaPerms: () -> Unit,
    onRequestCalendarPerms: () -> Unit,
    onRequestNotificationPerms: () -> Unit,
    onRequestAllPermissions: () -> Unit
) {
    SetupActionCard(
        badge = "GAL",
        badgeColor = Color(0xFFF59E0B),
        title = "گالری عکس و ویدیو",
        subtitle = "پردازش کیفیت روی گوشی، حذف خودکار EXIF/GPS و آپلود تیکه‌ای با هش SHA-256",
        connected = readiness.mediaPermissionsGranted,
        actionLabel = if (readiness.mediaPermissionsGranted) "مجاز" else "اتصال گالری",
        onClick = onRequestMediaPerms
    )
    SetupActionCard(
        badge = "CAL",
        badgeColor = OneUiColors.SimBlue,
        title = "تقویم گوشی (iCalendar)",
        subtitle = "همگام‌سازی رویدادها با وب‌اپ calendar-vault و خروجی استاندارد .ics",
        connected = readiness.calendarPermissionsGranted,
        actionLabel = if (readiness.calendarPermissionsGranted) "مجاز" else "اتصال تقویم",
        onClick = onRequestCalendarPerms
    )
    SetupActionCard(
        badge = "NTF",
        badgeColor = OneUiColors.CallOutgoingGreen,
        title = "اعلان‌ها و وضعیت فایروال",
        subtitle = "نمایش پایدار سرویس فایروال VPN و وضعیت همگام‌سازی پس‌زمینه",
        connected = readiness.notificationsGranted,
        actionLabel = if (readiness.notificationsGranted) "مجاز" else "فعال‌سازی",
        onClick = onRequestNotificationPerms
    )

    Spacer(Modifier.height(4.dp))

    OutlinedButton(
        onClick = onRequestAllPermissions,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().height(46.dp)
    ) {
        Text("درخواست یکجای همه دسترسی‌های باقی‌مانده", fontSize = 13.sp)
    }
}

@Composable
private fun QualityAndPrivacyStep(
    selectedQuality: GalleryQualityPreset,
    onSelectQuality: (GalleryQualityPreset) -> Unit,
    selectedAlgorithm: AppPromotionAlgorithm,
    onSelectAlgorithm: (AppPromotionAlgorithm) -> Unit,
    stripExif: Boolean,
    onToggleStripExif: (Boolean) -> Unit,
    wifiOnlyGallery: Boolean,
    onToggleWifiOnly: (Boolean) -> Unit,
    autoLockMins: Int,
    onSelectAutoLock: (Int) -> Unit
) {
    Text(
        "الگوریتم هوشمند اولویت و بزرگ‌نمایی برنامه‌ها",
        color = OneUiColors.TextPrimary,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 2.dp)
    )
    AppPromotionAlgorithm.entries.forEach { algo ->
        val selected = algo == selectedAlgorithm
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (selected) Color(0xFF1A1E36) else OneUiColors.CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else OneUiColors.IslandBorder,
                    shape = RoundedCornerShape(18.dp)
                )
                .clickable { onSelectAlgorithm(algo) }
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = algo.titleFa,
                        color = OneUiColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = algo.formulaTag,
                        color = if (selected) MaterialTheme.colorScheme.primary else OneUiColors.TextSecondary,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = algo.descriptionFa,
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }

    Spacer(Modifier.height(4.dp))

    Text(
        "کیفیت آپلود عکس‌های گالری",
        color = OneUiColors.TextPrimary,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 2.dp)
    )
    GalleryQualityPreset.entries.forEach { preset ->
        val selected = preset == selectedQuality
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (selected) Color(0xFF1A1E36) else OneUiColors.CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else OneUiColors.IslandBorder,
                    shape = RoundedCornerShape(18.dp)
                )
                .clickable { onSelectQuality(preset) }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(
                            width = 2.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else OneUiColors.TextSecondary,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        preset.titleFa,
                        color = OneUiColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        preset.subtitleFa,
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(4.dp))

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = OneUiColors.CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToggleRow(
                title = "حذف خودکار متادیتای EXIF / GPS",
                subtitle = "موقعیت مکانی و مشخصات دوربین پیش از رمزنگاری حذف می‌شوند",
                checked = stripExif,
                onCheckedChange = onToggleStripExif
            )
            ToggleRow(
                title = "سینک گالری فقط روی Wi-Fi",
                subtitle = "جلوگیری از مصرف اینترنت همراه برای فایل‌های حجیم",
                checked = wifiOnlyGallery,
                onCheckedChange = onToggleWifiOnly
            )
            Spacer(Modifier.height(2.dp))
            Text("زمان قفل خودکار خزانه", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1 to "1m", 5 to "5m", 15 to "15m", 30 to "30m", 0 to "Off").forEach { (mins, label) ->
                    val sel = autoLockMins == mins
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (sel) MaterialTheme.colorScheme.primary else Color(0xFF101013))
                            .border(1.dp, if (sel) MaterialTheme.colorScheme.primary else OneUiColors.IslandBorder, RoundedCornerShape(12.dp))
                            .clickable { onSelectAutoLock(mins) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal, color = if (sel) Color.White else OneUiColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerAndFirewallStep(
    useMockDrive: Boolean,
    onToggleMockDrive: (Boolean) -> Unit,
    driveUrl: String,
    onDriveUrlChange: (String) -> Unit,
    useMockAi: Boolean,
    onToggleMockAi: (Boolean) -> Unit,
    aiUrl: String,
    onAiUrlChange: (String) -> Unit,
    hostsRaw: String,
    onHostsChange: (String) -> Unit,
    ipsRaw: String,
    onIpsChange: (String) -> Unit,
    authToken: String,
    onAuthTokenChange: (String) -> Unit,
    firewallRunning: Boolean,
    firewallAllApps: Boolean,
    onToggleFirewallAllApps: (Boolean) -> Unit,
    onStartFirewall: () -> Unit,
    onStopFirewall: () -> Unit,
    collectNow: Boolean,
    onToggleCollectNow: (Boolean) -> Unit
) {
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = OneUiColors.IslandBorder,
        focusedContainerColor = Color(0xFF101013),
        unfocusedContainerColor = Color(0xFF101013),
        focusedTextColor = OneUiColors.TextPrimary,
        unfocusedTextColor = OneUiColors.TextPrimary,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = OneUiColors.TextSecondary
    )

    // Mode chooser cards
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ModeSelectCard(
            title = "حالت آفلاین",
            subtitle = "0 بایت ارسال • شبیه‌ساز محلی",
            selected = useMockDrive && useMockAi,
            onClick = { onToggleMockDrive(true); onToggleMockAi(true) },
            modifier = Modifier.weight(1f)
        )
        ModeSelectCard(
            title = "سرور اختصاصی",
            subtitle = "Drive و AI شخصی با HTTPS",
            selected = !useMockDrive || !useMockAi,
            onClick = { onToggleMockDrive(false); onToggleMockAi(false) },
            modifier = Modifier.weight(1f)
        )
    }

    AnimatedVisibility(visible = !useMockDrive || !useMockAi) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = OneUiColors.CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ToggleRow(
                    title = "Drive آفلاین (Mock)",
                    subtitle = "تست بدون اینترنت",
                    checked = useMockDrive,
                    onCheckedChange = onToggleMockDrive
                )
                if (!useMockDrive) {
                    OutlinedTextField(
                        value = driveUrl,
                        onValueChange = onDriveUrlChange,
                        label = { Text("آدرس سرور Drive (HTTPS)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                ToggleRow(
                    title = "AI سایت آفلاین (Mock)",
                    subtitle = "تست چت AI بدون ارسال داده",
                    checked = useMockAi,
                    onCheckedChange = onToggleMockAi
                )
                if (!useMockAi) {
                    OutlinedTextField(
                        value = aiUrl,
                        onValueChange = onAiUrlChange,
                        label = { Text("آدرس AI Gateway (HTTPS)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = hostsRaw,
                    onValueChange = onHostsChange,
                    label = { Text("دامنه‌های مجاز (Allowed Hosts)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = ipsRaw,
                    onValueChange = onIpsChange,
                    label = { Text("IPهای مجاز سرور (با کاما)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = authToken,
                    onValueChange = onAuthTokenChange,
                    label = { Text("Bearer Token (اختیاری)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // VPN Firewall Card
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = OneUiColors.CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("فایروال محلی VPN + رصد DNS", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (firewallRunning) "وضعیت: فعال و در حال محافظت" else "وضعیت: غیرفعال (اختیاری)",
                        color = if (firewallRunning) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                }
                Button(
                    onClick = if (firewallRunning) onStopFirewall else onStartFirewall,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (firewallRunning) OneUiColors.CallMissedRed else Color(0xFF283056)
                    )
                ) {
                    Text(if (firewallRunning) "توقف" else "فعال‌سازی", fontSize = 12.sp)
                }
            }
            ToggleRow(
                title = "حالت سختگیرانه (All Apps)",
                subtitle = "مسدودسازی ترافیک همه اپلیکیشن‌های غیراستثنا",
                checked = firewallAllApps,
                onCheckedChange = onToggleFirewallAllApps
            )
        }
    }

    // Auto-collect card
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = OneUiColors.CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            ToggleRow(
                title = "رمزنگاری اولیه بخش‌های مجاز پس از اتمام",
                subtitle = "بلافاصله مخاطبین، تماس‌ها، پیامک، تقویم و گالری را با AES-256-GCM ذخیره می‌کند",
                checked = collectNow,
                onCheckedChange = onToggleCollectNow
            )
        }
    }
}

@Composable
private fun SetupActionCard(
    badge: String,
    badgeColor: Color,
    title: String,
    subtitle: String,
    connected: Boolean,
    actionLabel: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = OneUiColors.CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (connected) OneUiColors.CallOutgoingGreen.copy(alpha = 0.45f) else OneUiColors.IslandBorder,
                shape = RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(badgeColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (connected) "✓" else badge,
                    color = if (connected) OneUiColors.CallOutgoingGreen else badgeColor,
                    fontSize = if (connected) 17.sp else 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    color = OneUiColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (connected) OneUiColors.CallOutgoingGreen.copy(alpha = 0.18f)
                        else MaterialTheme.colorScheme.primary
                    )
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = actionLabel,
                    color = if (connected) OneUiColors.CallOutgoingGreen else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ModeSelectCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Color(0xFF1A1E36) else OneUiColors.CardSurface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else OneUiColors.IslandBorder,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color(0xFF2B2B33))
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = OneUiColors.TextSecondary, fontSize = 11.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = OneUiColors.TextSecondary, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
