package ir.jklqw.vaultsync

import android.Manifest
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.VaultLockState
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.firewall.VaultFirewallVpnService
import ir.jklqw.vaultsync.ui.VaultViewModel
import ir.jklqw.vaultsync.ui.components.AccountAvatarButton
import ir.jklqw.vaultsync.ui.components.AccountMenuDialog
import ir.jklqw.vaultsync.core.launcher.HomeWorkspaceLogic
import ir.jklqw.vaultsync.core.launcher.HostedAndroidWidgetInfo
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherDoubleTapAction
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherSwipeDownAction
import ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherStyleLogic
import ir.jklqw.vaultsync.core.launcher.VaultAppWidgetManager
import ir.jklqw.vaultsync.core.launcher.VaultDockMode
import ir.jklqw.vaultsync.core.launcher.VaultNotificationListenerService
import ir.jklqw.vaultsync.ui.components.FloatingIslandBar
import ir.jklqw.vaultsync.ui.components.QuickUnlockDialog
import ir.jklqw.vaultsync.ui.screens.launcher.AppDrawerScreen
import ir.jklqw.vaultsync.ui.screens.launcher.LauncherSearchSheet
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.screens.OverviewScreen
import ir.jklqw.vaultsync.ui.screens.SettingsScreen
import ir.jklqw.vaultsync.ui.screens.DriveScreen
import ir.jklqw.vaultsync.ui.screens.InitialSetupScreen
import ir.jklqw.vaultsync.ui.screens.MessengerScreen
import ir.jklqw.vaultsync.ui.screens.NotesScreen
import ir.jklqw.vaultsync.ui.screens.PhoneScreen
import ir.jklqw.vaultsync.ui.screens.UnlockVaultScreen
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import ir.jklqw.vaultsync.ui.theme.VaultSyncTheme
import ir.jklqw.vaultsync.core.launcher.DeviceQuickControls
import ir.jklqw.vaultsync.core.launcher.LiveMediaController
import ir.jklqw.vaultsync.core.launcher.NowBarPriorityLogic
import ir.jklqw.vaultsync.modules.calls.VaultInCallService
import ir.jklqw.vaultsync.ui.components.EdgeQuickPanelOverlay
import ir.jklqw.vaultsync.ui.components.NowBarPill
import ir.jklqw.vaultsync.ui.theme.VaultAccentPreset
import ir.jklqw.vaultsync.ui.theme.VaultThemeMode

class MainActivity : ComponentActivity() {

    private val viewModel: VaultViewModel by viewModels()
    private var pendingFirewallAllApps: Boolean = false
    private var pendingExportKind: String = "bootstrap"
    private var pendingExportDocId: String? = null
    private var pendingUploadFolderPath: String = "/"
    private var pendingBootstrapImport: Boolean = false
    private val pendingBootstrapImportUriState = mutableStateOf<android.net.Uri?>(null)
    private lateinit var widgetHostManager: VaultAppWidgetManager
    private val hostedAndroidWidgetsState = mutableStateOf<List<HostedAndroidWidgetInfo>>(emptyList())
    private var pendingAppWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private val screenLockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> viewModel.onDeviceScreenLocked()
                Intent.ACTION_USER_PRESENT -> viewModel.onDeviceUserPresent()
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshSetupReadiness()
        viewModel.triggerAutoSyncIfDue(force = true)
    }

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            VaultFirewallVpnService.start(this, pendingFirewallAllApps)
        }
        viewModel.refreshSetupReadiness()
    }

    private val roleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshSetupReadiness()
        viewModel.triggerAutoSyncIfDue(force = true)
    }

    private val documentPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            if (pendingBootstrapImport) {
                pendingBootstrapImport = false
                pendingBootstrapImportUriState.value = uri
            } else {
                viewModel.importExternalFile(uri, pendingUploadFolderPath)
            }
        } else {
            pendingBootstrapImport = false
        }
    }

    private val exportFileLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            val docId = pendingExportDocId
            if (pendingExportKind == "drive_doc" && docId != null) {
                viewModel.exportDriveDocToUri(uri, docId)
                pendingExportDocId = null
            } else {
                viewModel.writeExportToUri(uri, pendingExportKind)
            }
        }
    }


    private val appWidgetConfigureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val id = pendingAppWidgetId
        pendingAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        if (result.resultCode == RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            hostedAndroidWidgetsState.value = widgetHostManager.persistWidget(id)
        } else if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            widgetHostManager.deleteWidgetId(id)
        }
    }

    private val appWidgetPickLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val id = result.data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingAppWidgetId)
            ?: pendingAppWidgetId
        if (result.resultCode == RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val info = widgetHostManager.getProviderInfo(id)
            if (info?.configure != null) {
                pendingAppWidgetId = id
                val cfgIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                    component = info.configure
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                }
                runCatching { appWidgetConfigureLauncher.launch(cfgIntent) }.onFailure {
                    hostedAndroidWidgetsState.value = widgetHostManager.persistWidget(id)
                    pendingAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                }
            } else {
                hostedAndroidWidgetsState.value = widgetHostManager.persistWidget(id)
                pendingAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            }
        } else if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            widgetHostManager.deleteWidgetId(id)
            pendingAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetHostManager = VaultAppWidgetManager(this)
        hostedAndroidWidgetsState.value = widgetHostManager.loadHostedWidgets()
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screenLockReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        // Dynamic FLAG_SECURE is managed inside setContent based on VaultLockState

        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.state.collectAsState()
            val activeTheme = VaultThemeMode.fromStored(state.serverConfig.themeMode)
            val activeAccent = VaultAccentPreset.fromStored(state.serverConfig.accentPreset)
            VaultSyncTheme(
                themeMode = activeTheme,
                accentPreset = activeAccent,
                wallpaperScrimAlpha = state.serverConfig.wallpaperScrimAlpha
            ) {
                val firewallRunning by VaultFirewallVpnService.isRunning.collectAsState()
                val notificationBadges by VaultNotificationListenerService.badges.collectAsState()
                val notifListenerConnected by VaultNotificationListenerService.isConnected.collectAsState()
                val hostedAndroidWidgets by hostedAndroidWidgetsState
                val liveMedia by LiveMediaController.mediaState.collectAsState()
                val torchEnabled by DeviceQuickControls.torchEnabled.collectAsState()
                val activeCall by VaultInCallService.activeCall.collectAsState()
                val isVaultLocked = state.lockState != VaultLockState.UNLOCKED
                val showFullScreenLock = state.lockState == VaultLockState.UNINITIALIZED ||
                    (isVaultLocked && !state.serverConfig.launcherDualModeLock)

                LaunchedEffect(state.lockState) {
                    if (state.lockState == VaultLockState.UNLOCKED) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }

                if (showFullScreenLock) {
                    Surface(modifier = Modifier.fillMaxSize(), color = OneUiColors.OledBlack) {
                        val bioReady = viewModel.hasBiometricPasskeyReady()
                        UnlockVaultScreen(
                            lockState = state.lockState,
                            busy = state.busy,
                            errorMessage = state.errorMessage,
                            onInitialize = viewModel::initializeVault,
                            onUnlock = viewModel::unlockVault,
                            onBiometricUnlock = if (bioReady) {
                                { viewModel.authenticateBiometricPasskey(this@MainActivity) }
                            } else null,
                            onWipe = viewModel::wipeLocalVault
                        )
                    }
                } else if (state.showInitialSetup) {
                    Surface(modifier = Modifier.fillMaxSize(), color = OneUiColors.OledBlack) {
                        InitialSetupScreen(
                            config = state.serverConfig,
                            readiness = state.setupReadiness,
                            firewallRunning = firewallRunning,
                            onRequestDialerRole = { requestSystemRole(RoleManager.ROLE_DIALER) },
                            onRequestSmsRole = { requestSystemRole(RoleManager.ROLE_SMS) },
                            onRequestHomeRole = ::requestHomeLauncherRole,
                            onRequestCallsAndContactsPerms = ::requestCallsAndContactsPermissions,
                            onRequestSmsPerms = ::requestSmsPermissions,
                            onRequestMediaPerms = ::requestMediaPermissions,
                            onRequestCalendarPerms = ::requestCalendarPermissions,
                            onRequestNotificationPerms = ::requestNotificationPermission,
                            onRequestAllPermissions = ::requestAllSyncPermissions,
                            onStartFirewall = ::startVpnFirewall,
                            onStopFirewall = { VaultFirewallVpnService.stop(this@MainActivity) },
                            onFinish = viewModel::completeInitialSetup
                        )
                    }
                } else if (state.showSettings) {
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(OneUiColors.OledBlack)
                            .statusBarsPadding(),
                        color = OneUiColors.OledBlack
                    ) {
                        SettingsScreen(
                            state = state,
                            firewallRunning = firewallRunning,
                            onBack = viewModel::closeSettings,
                            onSelectGalleryQuality = viewModel::setGalleryQuality,
                            onToggleAppBypass = viewModel::toggleFirewallAppBypass,
                            onExportBootstrap = { launchExport("bootstrap", "vaultsync-backup.zkcal.json") },
                            onImportBootstrap = {
                                pendingBootstrapImport = true
                                documentPickerLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                            },
                            onSyncRemoteBootstrap = viewModel::syncRemoteVaultBootstrap,
                            onRequestPermissions = ::requestAllSyncPermissions,
                            onRequestDialerRole = { requestSystemRole(RoleManager.ROLE_DIALER) },
                            onRequestSmsRole = { requestSystemRole(RoleManager.ROLE_SMS) },
                            onRequestHomeRole = ::requestHomeLauncherRole,
                            onOpenNotificationAccess = ::openNotificationListenerSettings,
                            onToggleFirewallDots = viewModel::setShowFirewallDots,
                            onToggleNotificationDots = viewModel::setShowNotificationDots,
                            onBackupLauncherLayout = viewModel::backupLauncherLayoutToVault,
                            onRestoreLauncherLayout = viewModel::restoreLauncherLayoutFromVault,
                            notificationAccessConnected = notifListenerConnected,
                            onOpenInitialSetup = {
                                viewModel.closeSettings()
                                viewModel.openInitialSetup()
                            },
                            onSaveConfig = viewModel::saveServerConfig,
                            onStartFirewall = ::startVpnFirewall,
                            onStopFirewall = { VaultFirewallVpnService.stop(this@MainActivity) },
                            onLock = viewModel::lockVault
                        )
                        val importUri = pendingBootstrapImportUriState.value
                        if (importUri != null) {
                            var importPassphrase by remember(importUri) { mutableStateOf("") }
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { pendingBootstrapImportUriState.value = null },
                                title = { androidx.compose.material3.Text("Import Encrypted Vault Bundle") },
                                text = {
                                    androidx.compose.material3.OutlinedTextField(
                                        value = importPassphrase,
                                        onValueChange = { importPassphrase = it },
                                        label = { androidx.compose.material3.Text("Vault Passphrase") },
                                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                        singleLine = true
                                    )
                                },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            val uri = importUri
                                            val pass = importPassphrase
                                            pendingBootstrapImportUriState.value = null
                                            viewModel.importBootstrapFromUri(uri, pass)
                                        },
                                        enabled = importPassphrase.isNotEmpty()
                                    ) { androidx.compose.material3.Text("Import") }
                                },
                                dismissButton = {
                                    androidx.compose.material3.TextButton(
                                        onClick = { pendingBootstrapImportUriState.value = null }
                                    ) { androidx.compose.material3.Text("Cancel") }
                                }
                            )
                        }
                    }
                } else {
                    var hideBottomIsland by remember { mutableStateOf(false) }
                    var showAccountMenu by remember { mutableStateOf(false) }
                    var quickUnlockReason by remember { mutableStateOf<String?>(null) }
                    var pendingSectionAfterUnlock by remember { mutableStateOf<PrimarySection?>(null) }
                    var pendingAppAfterUnlock by remember { mutableStateOf<LauncherAppEntry?>(null) }

                    LaunchedEffect(state.lockState) {
                        if (state.lockState == VaultLockState.UNLOCKED && quickUnlockReason != null) {
                            quickUnlockReason = null
                            pendingSectionAfterUnlock?.let { target ->
                                viewModel.openSection(target)
                                pendingSectionAfterUnlock = null
                            }
                            pendingAppAfterUnlock?.let { app ->
                                viewModel.launchInstalledApp(app)
                                pendingAppAfterUnlock = null
                            }
                        }
                    }

                    fun launchAppWithPrivacyGate(app: LauncherAppEntry) {
                        if (LauncherPrivacyLogic.requiresVaultUnlockToLaunch(app.packageName, isVaultLocked, state.launcherPrivacy)) {
                            pendingAppAfterUnlock = app
                            quickUnlockReason = "Unlock VaultSync to launch protected app «${app.label}»"
                        } else {
                            viewModel.launchInstalledApp(app)
                        }
                    }

                    val activeIconShape = LauncherIconShape.fromStored(state.serverConfig.iconShape)
                    val activeDockMode = VaultDockMode.fromStored(state.serverConfig.dockMode)
                    val hybridDockApps = remember(
                        state.launcherApps,
                        state.serverConfig.dockAppPackages,
                        state.launcherWorkspace,
                        state.launcherPrivacy.hiddenPackages
                    ) {
                        LauncherStyleLogic.resolveHybridDockApps(
                            allApps = state.launcherApps,
                            dockPackages = state.serverConfig.dockAppPackages,
                            workspace = state.launcherWorkspace,
                            hiddenPackages = state.launcherPrivacy.hiddenPackages
                        )
                    }
                    val activeProfile = state.accountProfiles.firstOrNull { it.isActive }
                        ?: state.accountProfiles.firstOrNull()

                    val avatarAction: @Composable () -> Unit = {
                        AccountAvatarButton(
                            profile = activeProfile,
                            firewallRunning = firewallRunning,
                            onClick = {
                                if (isVaultLocked) quickUnlockReason = "Unlock to manage your Vault account & settings"
                                else showAccountMenu = true
                            },
                            size = 36.dp
                        )
                    }

                    // As a Home Launcher, Back returns to Overview and never exits Home
                    BackHandler(enabled = !state.navState.isOverview || state.setupReadiness.isDefaultHome) {
                        if (!state.navState.isOverview) {
                            hideBottomIsland = false
                            viewModel.handleSystemBack()
                        }
                    }

                    // Auto-dismiss transient status banners so they never stick over titles
                    LaunchedEffect(state.statusMessage) {
                        if (!state.statusMessage.isNullOrBlank()) {
                            delay(3200L)
                            viewModel.clearBanner()
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(OneUiColors.OledBlack)
                            .statusBarsPadding()
                    ) {
                        AnimatedContent(
                            targetState = state.navState.activeSection,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                            label = "primarySectionTransition"
                        ) { section ->
                            when (section) {
                                null -> OverviewScreen(
                                    state = state,
                                    firewallRunning = firewallRunning,
                                    onOpenSection = { target ->
                                        hideBottomIsland = false
                                        viewModel.openSection(target)
                                    },
                                    onOpenPhoneTab = { tab ->
                                        hideBottomIsland = false
                                        viewModel.selectPhoneSubTab(tab)
                                    },
                                    onOpenMessagesTab = { tab ->
                                        hideBottomIsland = false
                                        viewModel.selectMessagesSubTab(tab)
                                    },
                                    onOpenNotesTab = { tab ->
                                        hideBottomIsland = false
                                        viewModel.selectNotesSubTab(tab)
                                    },
                                    onOpenDriveTab = { tab ->
                                        hideBottomIsland = false
                                        viewModel.selectDriveSubTab(tab)
                                    },
                                    onOpenAccountMenu = { showAccountMenu = true },
                                    onOpenSettings = viewModel::openSettings,
                                    onSyncNow = viewModel::syncWithDrive,
                                    onLockVault = viewModel::lockVault,
                                    onQuickSaveMemoir = { title, body ->
                                        viewModel.addMemoir(title = title, body = body, mood = "یادداشت سریع")
                                    },
                                    onQuickAiPrompt = viewModel::launchQuickAiPromptFromOverview,
                                    onAddGadget = viewModel::addDashboardGadget,
                                    onRemoveGadget = viewModel::removeDashboardGadget,
                                    onResizeGadget = viewModel::setDashboardGadgetSize,
                                    onReorderGadget = viewModel::reorderDashboardGadget,
                                    onTogglePrivacyBlur = viewModel::toggleDashboardPrivacyBlur,
                                    onResetDashboard = viewModel::resetDashboardLayout,
                                    isVaultLocked = isVaultLocked,
                                    homeResetNonce = state.homeResetNonce,
                                    onRequestUnlock = { quickUnlockReason = "Unlock VaultSync to view encrypted data" },
                                    loadAppIcon = viewModel::loadAppIcon,
                                    onLaunchApp = ::launchAppWithPrivacyGate,
                                    onPinAppToPage = viewModel::pinAppToHomePage,
                                    onRemoveHomeItem = viewModel::removeHomeItem,
                                    onCreateHomeFolder = viewModel::createHomeFolder,
                                    onAddAppToHomeFolder = viewModel::addAppToHomeFolder,
                                    onRemoveAppFromHomeFolder = viewModel::removeAppFromHomeFolder,
                                    onRenameHomeFolder = viewModel::renameHomeFolder,
                                    onMovePinToHomeFolder = viewModel::movePinToHomeFolder,
                                    onReorderHomeItems = viewModel::reorderHomeItems,
                                    onMergePinsToHomeFolder = viewModel::mergePinsToHomeFolder,
                                    onAddHomePage = viewModel::addHomePage,
                                    onRenameHomePage = viewModel::renameHomePage,
                                    onMoveHomePage = viewModel::moveHomePage,
                                    onRemoveHomePage = viewModel::removeHomePage,
                                    iconShape = activeIconShape,
                                    onToggleFirewallBypass = viewModel::toggleFirewallAppBypass,
                                    onToggleDockApp = viewModel::toggleDockAppPackage,
                                    dockAppPackages = state.serverConfig.dockAppPackages,
                                    onOpenAppInfo = viewModel::openAppInfo,
                                    onOpenAppDrawer = viewModel::openAppDrawer,
                                    onOpenSpotlight = viewModel::openSpotlightSearch,
                                    onSwipeDownGesture = {
                                        when (LauncherSwipeDownAction.fromStored(state.serverConfig.swipeDownAction)) {
                                            LauncherSwipeDownAction.SEARCH -> viewModel.openSpotlightSearch()
                                            LauncherSwipeDownAction.NOTIFICATIONS -> expandSystemNotificationShade()
                                        }
                                    },
                                    onDoubleTapGesture = {
                                        when (LauncherDoubleTapAction.fromStored(state.serverConfig.doubleTapHomeAction)) {
                                            LauncherDoubleTapAction.LOCK_VAULT -> if (!isVaultLocked) viewModel.lockVault()
                                            LauncherDoubleTapAction.SEARCH -> viewModel.openSpotlightSearch()
                                            LauncherDoubleTapAction.NONE -> Unit
                                        }
                                    },
                                    notificationBadges = notificationBadges,
                                    hostedAndroidWidgets = hostedAndroidWidgets,
                                    createAndroidWidgetView = widgetHostManager::createHostView,
                                    onPickAndroidWidget = ::launchAndroidWidgetPicker,
                                    onCycleAndroidWidgetHeight = { id ->
                                        hostedAndroidWidgetsState.value = widgetHostManager.cycleWidgetHeight(id)
                                    },
                                    onRemoveAndroidWidget = { id ->
                                        widgetHostManager.deleteWidgetId(id)
                                        hostedAndroidWidgetsState.value = widgetHostManager.loadHostedWidgets()
                                    },
                                    focusTimer = state.focusTimer,
                                    liveMedia = liveMedia,
                                    torchEnabled = torchEnabled,
                                    onStartFocusPreset = viewModel::startFocusPreset,
                                    onToggleFocusTimer = viewModel::toggleFocusTimer,
                                    onStopFocusTimer = viewModel::stopFocusTimer,
                                    onMediaPrev = { LiveMediaController.skipPrevious(this@MainActivity) },
                                    onMediaPlayPause = { LiveMediaController.playPause(this@MainActivity) },
                                    onMediaNext = { LiveMediaController.skipNext(this@MainActivity) },
                                    onToggleTorch = {
                                        if (!DeviceQuickControls.toggleTorch(this@MainActivity)) {
                                            viewModel.reportError("Flashlight unavailable on this device.")
                                        }
                                    },
                                    onToggleFirewall = {
                                        if (firewallRunning) VaultFirewallVpnService.stop(this@MainActivity)
                                        else startVpnFirewall(state.serverConfig.firewallModeAllApps)
                                    }
                                )
                                PrimarySection.PHONE -> PhoneScreen(
                                    state = state,
                                    selectedSubTab = state.navState.phoneTab,
                                    onPlaceCall = viewModel::placeCall,
                                    onMessageNumber = viewModel::jumpToSmsFromPhone,
                                    onToggleFavoriteContact = viewModel::toggleFavoriteContact,
                                    onAddContact = viewModel::addEncryptedContact,
                                    onSetSpeedDial = viewModel::setSpeedDial,
                                    onRequestDialerRole = { requestSystemRole(RoleManager.ROLE_DIALER) },
                                    onExportVCard = { launchExport("vcf", "vaultsync-contacts.vcf") },
                                    onNotify = viewModel::showStatus,
                                    topBarTrailing = null
                                )
                                PrimarySection.MESSAGES -> MessengerScreen(
                                    state = state,
                                    selectedSubTab = state.navState.messagesTab,
                                    onSelectThread = viewModel::selectThread,
                                    onOpenSmsConversation = viewModel::openSmsConversation,
                                    onStartModelConversation = { modelId ->
                                        viewModel.startModelConversation(modelId = modelId, title = modelId)
                                    },
                                    onSendAiMessage = viewModel::sendAiMessage,
                                    onDeleteAiThread = viewModel::deleteAiThread,
                                    onSendSms = viewModel::sendSms,
                                    onScheduleSms = viewModel::scheduleSms,
                                    onCancelScheduledSms = viewModel::cancelScheduledSms,
                                    onTogglePinThread = viewModel::togglePinThread,
                                    onToggleArchiveThread = viewModel::toggleArchiveThread,
                                    onToggleUnreadThread = viewModel::toggleUnreadThread,
                                    onCreateAttachmentFromUri = viewModel::createAttachmentFromUri,
                                    onCreateBitmapAttachment = viewModel::createBitmapAttachment,
                                    onPlaceCall = viewModel::placeCall,
                                    onRequestSmsRole = { requestSystemRole(RoleManager.ROLE_SMS) },
                                    onNotify = viewModel::showStatus,
                                    onReportError = viewModel::reportError,
                                    onComposingStateChange = { hideBottomIsland = it },
                                    topBarTrailing = avatarAction
                                )
                                PrimarySection.NOTES -> NotesScreen(
                                    state = state,
                                    selectedSubTab = state.navState.notesTab,
                                    onAddMemoir = viewModel::addMemoir,
                                    onAddSyncBoardDoc = viewModel::addSyncBoardDoc,
                                    onPickExternalFile = { documentPickerLauncher.launch(arrayOf("*/*")) },
                                    onAddBookmark = viewModel::addBookmark,
                                    onExportCalendarIcs = { launchExport("ics", "vaultsync-calendar.ics") },
                                    onNotify = viewModel::showStatus,
                                    topBarTrailing = null
                                )
                                PrimarySection.DRIVE -> DriveScreen(
                                    state = state,
                                    selectedSubTab = state.navState.driveTab,
                                    firewallRunning = firewallRunning,
                                    onChangeDrivePath = viewModel::setCurrentDrivePath,
                                    onPickUploadFile = { folder ->
                                        pendingUploadFolderPath = folder
                                        documentPickerLauncher.launch(arrayOf("*/*"))
                                    },
                                    onCreateFolder = viewModel::createDriveFolder,
                                    onCreateQuickFile = viewModel::createQuickDriveFile,
                                    onRenameFile = viewModel::renameDriveFile,
                                    onMoveFiles = viewModel::moveDriveFiles,
                                    onDeleteDriveItems = viewModel::deleteDriveItems,
                                    onExportDecryptedFile = { docId, suggestedName ->
                                        pendingExportDocId = docId
                                        launchExport("drive_doc", suggestedName)
                                    },
                                    onSyncNow = viewModel::syncWithDrive,
                                    onExportBootstrap = { launchExport("bootstrap", "vaultsync-backup.zkcal.json") },
                                    onOpenSettings = viewModel::openSettings,
                                    onEncryptLocalFileToVault = viewModel::importLocalFileToVault,
                                    onOpenGalleryTab = { viewModel.selectDriveSubTab(ir.jklqw.vaultsync.ui.navigation.DriveSubTab.GALLERY) },
                                    onOpenAccountMenu = {
                                        if (isVaultLocked) quickUnlockReason = "Unlock to manage your Vault account & settings"
                                        else showAccountMenu = true
                                    },
                                    onNotify = viewModel::showStatus,
                                    topBarTrailing = null
                                )
                            }
                        }

                        if (showAccountMenu) {
                            AccountMenuDialog(
                                profiles = state.accountProfiles,
                                totalEncryptedRecords = state.moduleCounts.values.sum(),
                                firewallRunning = firewallRunning,
                                busy = state.busy,
                                onDismiss = { showAccountMenu = false },
                                onOpenSettings = viewModel::openSettings,
                                onSwitchAccount = viewModel::switchAccountProfile,
                                onAddAccount = viewModel::addAccountProfile,
                                onRemoveAccount = viewModel::removeAccountProfile,
                                onSyncNow = viewModel::syncWithDrive,
                                onToggleFirewall = {
                                    if (firewallRunning) {
                                        VaultFirewallVpnService.stop(this@MainActivity)
                                    } else {
                                        startVpnFirewall(state.serverConfig.firewallModeAllApps)
                                    }
                                },
                                onExportBootstrap = { launchExport("bootstrap", "vaultsync-backup.zkcal.json") },
                                onLockVault = viewModel::lockVault
                            )
                        }

                        val banner = state.errorMessage ?: state.statusMessage
                        if (!banner.isNullOrBlank()) {
                            Surface(
                                color = if (state.errorMessage != null) {
                                    OneUiColors.CallMissedRed.copy(alpha = 0.25f)
                                } else {
                                    OneUiColors.CardElevated.copy(alpha = 0.96f)
                                },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        bottom = if (hideBottomIsland) 76.dp else 78.dp
                                    )
                                    .clickable { viewModel.clearBanner() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = banner,
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "✕",
                                        color = OneUiColors.TextSecondary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(start = 10.dp)
                                    )
                                }
                            }
                        }

                        // Samsung One UI 7 Now Bar / Dynamic Live Pill above the Bottom Island
                        val nowBarActivity = remember(
                            state.serverConfig.nowBarEnabled,
                            activeCall,
                            state.focusTimer,
                            liveMedia,
                            state.busy
                        ) {
                            if (!state.serverConfig.nowBarEnabled) null
                            else NowBarPriorityLogic.resolveTopActivity(
                                activeCallNumber = activeCall?.number,
                                activeCallState = activeCall?.stateLabel,
                                focusActive = state.focusTimer.isActive,
                                focusLabel = state.focusTimer.modeLabel,
                                focusRemaining = state.focusTimer.formattedRemaining,
                                focusProgress = state.focusTimer.progress,
                                focusRunning = state.focusTimer.isRunning,
                                media = liveMedia,
                                syncBusy = state.busy
                            )
                        }
                        if (!hideBottomIsland && !state.showAppDrawer && !state.showSpotlightSearch && state.navState.isOverview) {
                            NowBarPill(
                                activity = nowBarActivity,
                                onOpenCall = {
                                    if (isVaultLocked) {
                                        pendingSectionAfterUnlock = PrimarySection.PHONE
                                        quickUnlockReason = "Unlock VaultSync to open Phone"
                                    } else {
                                        viewModel.openSection(PrimarySection.PHONE)
                                    }
                                },
                                onToggleFocus = viewModel::toggleFocusTimer,
                                onStopFocus = viewModel::stopFocusTimer,
                                onMediaPrev = { LiveMediaController.skipPrevious(this@MainActivity) },
                                onMediaPlayPause = { LiveMediaController.playPause(this@MainActivity) },
                                onMediaNext = { LiveMediaController.skipNext(this@MainActivity) },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 74.dp)
                            )
                        }

                        // Samsung One UI Right-Edge Quick Panel (when on Launcher Home)
                        if (state.navState.isOverview && !state.showAppDrawer && !state.showSpotlightSearch) {
                            EdgeQuickPanelOverlay(
                                enabled = state.serverConfig.edgePanelEnabled,
                                quickApps = hybridDockApps + state.launcherApps.filter {
                                    it.packageName !in state.launcherPrivacy.hiddenPackages &&
                                        hybridDockApps.none { d -> d.packageName == it.packageName }
                                }.take(4),
                                iconShape = activeIconShape,
                                isVaultLocked = isVaultLocked,
                                firewallRunning = firewallRunning,
                                torchEnabled = torchEnabled,
                                focusTimer = state.focusTimer,
                                loadIcon = viewModel::loadAppIcon,
                                onLaunchApp = ::launchAppWithPrivacyGate,
                                onToggleTorch = {
                                    if (!DeviceQuickControls.toggleTorch(this@MainActivity)) {
                                        viewModel.reportError("Flashlight unavailable on this device.")
                                    }
                                },
                                onToggleFirewall = {
                                    if (firewallRunning) VaultFirewallVpnService.stop(this@MainActivity)
                                    else startVpnFirewall(state.serverConfig.firewallModeAllApps)
                                },
                                onToggleFocus = viewModel::toggleFocusTimer,
                                onOpenSpotlight = viewModel::openSpotlightSearch,
                                onOpenSettings = {
                                    if (isVaultLocked) quickUnlockReason = "Unlock VaultSync to open Settings"
                                    else viewModel.openSettings()
                                },
                                onActivateStealthFocus = viewModel::activateStealthFocusMode,
                                onLockOrUnlock = {
                                    if (isVaultLocked) quickUnlockReason = "Unlock VaultSync"
                                    else viewModel.lockVault()
                                },
                                onNotify = viewModel::showStatus
                            )
                        }

                        FloatingIslandBar(
                            navState = state.navState,
                            hidden = hideBottomIsland || state.showAppDrawer || state.showSpotlightSearch,
                            onSelectPrimary = { target ->
                                if (isVaultLocked) {
                                    pendingSectionAfterUnlock = target
                                    quickUnlockReason = "Unlock VaultSync to open ${target.label}"
                                } else {
                                    hideBottomIsland = false
                                    viewModel.openSection(target)
                                }
                            },
                            onReturnToOverview = {
                                hideBottomIsland = false
                                viewModel.returnToOverview()
                            },
                            onSelectPhoneTab = viewModel::selectPhoneSubTab,
                            onSelectMessagesTab = viewModel::selectMessagesSubTab,
                            onSelectNotesTab = viewModel::selectNotesSubTab,
                            onSelectDriveTab = viewModel::selectDriveSubTab,
                            onOpenAppDrawer = viewModel::openAppDrawer,
                            isVaultLocked = isVaultLocked,
                            dockMode = activeDockMode,
                            dockApps = hybridDockApps,
                            iconShape = activeIconShape,
                            loadAppIcon = viewModel::loadAppIcon,
                            onLaunchDockApp = ::launchAppWithPrivacyGate,
                            onUnpinDockApp = viewModel::toggleDockAppPackage,
                            dockVersionNonce = state.dockVersionNonce,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )

                        if (state.showAppDrawer) {
                            val pinnedKeys = remember(state.launcherWorkspace) {
                                HomeWorkspaceLogic.allPinnedKeys(state.launcherWorkspace)
                            }
                            AppDrawerScreen(
                                apps = state.launcherApps,
                                columns = state.serverConfig.drawerColumns,
                                pinnedKeys = pinnedKeys,
                                isVaultLocked = isVaultLocked,
                                privacyConfig = state.launcherPrivacy,
                                notificationBadges = notificationBadges,
                                iconShape = activeIconShape,
                                promotionAlgorithm = AppPromotionAlgorithm.fromStored(state.serverConfig.appPromotionAlgorithm),
                                treeStabilityMemory = state.treeStabilityMemory,
                                onUpdateStabilityMemory = viewModel::persistTreeStabilityMemory,
                                onChangePromotionAlgorithm = { algo -> viewModel.setAppPromotionAlgorithm(algo.name) },
                                onResetTreeMemory = viewModel::resetTreeStabilityMemory,
                                firewallRunning = firewallRunning,
                                firewallBypassPackages = state.serverConfig.firewallBypassPackages,
                                loadIcon = viewModel::loadAppIcon,
                                loadShortcuts = viewModel::loadAppShortcuts,
                                onLaunchApp = ::launchAppWithPrivacyGate,
                                onLaunchShortcut = viewModel::launchAppShortcut,
                                onPinToHome = { app -> viewModel.pinAppToHomePage(0, app) },
                                onToggleDockApp = viewModel::toggleDockAppPackage,
                                dockAppPackages = state.serverConfig.dockAppPackages,
                                onToggleHideApp = viewModel::toggleHideApp,
                                onToggleLockApp = viewModel::toggleLockApp,
                                onToggleFirewallBypass = viewModel::toggleFirewallAppBypass,
                                onOpenAppInfo = viewModel::openAppInfo,
                                onUninstallApp = viewModel::requestUninstallApp,
                                onClose = viewModel::closeAppDrawer
                            )
                        }

                        if (state.showSpotlightSearch) {
                            LauncherSearchSheet(
                                state = state,
                                isVaultLocked = isVaultLocked,
                                hiddenPackages = state.launcherPrivacy.hiddenPackages,
                                iconShape = activeIconShape,
                                loadIcon = viewModel::loadAppIcon,
                                onLaunchApp = ::launchAppWithPrivacyGate,
                                onCallNumber = viewModel::placeCall,
                                onMessageNumber = viewModel::jumpToSmsFromPhone,
                                onOpenDriveFile = viewModel::openDriveFolderFromSearch,
                                onOpenMemoir = {
                                    viewModel.selectNotesSubTab(ir.jklqw.vaultsync.ui.navigation.NotesSubTab.MEMOIR)
                                },
                                onAskAi = viewModel::launchQuickAiPromptFromOverview,
                                onRunCommand = { cmdId ->
                                    when (cmdId) {
                                        "lock" -> viewModel.lockVault()
                                        "firewall" -> {
                                            if (firewallRunning) VaultFirewallVpnService.stop(this@MainActivity)
                                            else startVpnFirewall(state.serverConfig.firewallModeAllApps)
                                        }
                                        "sync" -> viewModel.syncWithDrive()
                                        "drawer" -> viewModel.openAppDrawer()
                                        "settings" -> viewModel.openSettings()
                                    }
                                },
                                onNotify = viewModel::showStatus,
                                onClose = viewModel::closeSpotlightSearch
                            )
                        }

                        quickUnlockReason?.let { reason ->
                            val bioReady = viewModel.hasBiometricPasskeyReady()
                            QuickUnlockDialog(
                                reason = reason,
                                busy = state.busy,
                                errorMessage = state.errorMessage,
                                onUnlock = viewModel::unlockVault,
                                onBiometricUnlock = if (bioReady) {
                                    { viewModel.authenticateBiometricPasskey(this@MainActivity) }
                                } else null,
                                onDismiss = {
                                    quickUnlockReason = null
                                    pendingSectionAfterUnlock = null
                                    pendingAppAfterUnlock = null
                                    viewModel.clearBanner()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenLockReceiver) }
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        widgetHostManager.startListening()
    }

    override fun onStop() {
        widgetHostManager.stopListening()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
        LiveMediaController.refreshFromSessions(this)
    }

    override fun onPause() {
        super.onPause()
        viewModel.onAppBackgrounded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun launchExport(kind: String, suggestedName: String) {
        pendingExportKind = kind
        exportFileLauncher.launch(suggestedName)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            viewModel.onHomeButtonPressed()
            return
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedText.isNullOrBlank() && (sharedText.startsWith("http://") || sharedText.startsWith("https://"))) {
                viewModel.onSharedUrlReceived(sharedText)
            }
        }
    }

    private fun startVpnFirewall(allAppsMode: Boolean) {
        pendingFirewallAllApps = allAppsMode
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnConsentLauncher.launch(prepareIntent)
        } else {
            VaultFirewallVpnService.start(this, allAppsMode)
        }
    }


    private fun launchAndroidWidgetPicker() {
        val id = widgetHostManager.allocateWidgetId()
        pendingAppWidgetId = id
        runCatching {
            appWidgetPickLauncher.launch(widgetHostManager.buildPickWidgetIntent(id))
        }.onFailure {
            widgetHostManager.deleteWidgetId(id)
            pendingAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            viewModel.reportError("System widget picker unavailable on this device.")
        }
    }

    private fun openNotificationListenerSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }.onFailure {
            viewModel.reportError("Could not open Notification Access settings.")
        }
    }

    private fun expandSystemNotificationShade() {
        runCatching {
            val service = getSystemService("statusbar") ?: return
            val cls = Class.forName("android.app.StatusBarManager")
            cls.getMethod("expandNotificationsPanel").invoke(service)
        }
    }

    private fun requestHomeLauncherRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                return
            }
        }
        runCatching {
            roleLauncher.launch(Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }

    private fun requestSystemRole(role: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(role) && !rm.isRoleHeld(role)) {
                roleLauncher.launch(rm.createRequestRoleIntent(role))
            }
        } else if (role == RoleManager.ROLE_SMS) {
            val intent = Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).apply {
                putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
            }
            roleLauncher.launch(intent)
        }
    }

    private fun requestCallsAndContactsPermissions() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.WRITE_CONTACTS,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.ANSWER_PHONE_CALLS
            )
        )
    }

    private fun requestSmsPermissions() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS
            )
        )
    }

    private fun requestMediaPermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(perms)
    }

    private fun requestCalendarPermissions() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR
            )
        )
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        } else {
            viewModel.refreshSetupReadiness()
        }
    }

    private fun requestAllSyncPermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.READ_MEDIA_IMAGES)
            perms.add(Manifest.permission.READ_MEDIA_VIDEO)
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}
