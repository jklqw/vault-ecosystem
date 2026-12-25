package ir.jklqw.vaultsync

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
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
import ir.jklqw.vaultsync.ui.components.FloatingIslandBar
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
import ir.jklqw.vaultsync.ui.theme.VaultThemeMode

class MainActivity : ComponentActivity() {

    private val viewModel: VaultViewModel by viewModels()
    private var pendingFirewallAllApps: Boolean = false
    private var pendingExportKind: String = "bootstrap"
    private var pendingExportDocId: String? = null
    private var pendingUploadFolderPath: String = "/"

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
            viewModel.importExternalFile(uri, pendingUploadFolderPath)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.state.collectAsState()
            val activeTheme = VaultThemeMode.fromStored(state.serverConfig.themeMode)
            VaultSyncTheme(themeMode = activeTheme) {
                val firewallRunning by VaultFirewallVpnService.isRunning.collectAsState()

                if (state.lockState != VaultLockState.UNLOCKED) {
                    Surface(modifier = Modifier.fillMaxSize(), color = OneUiColors.OledBlack) {
                        UnlockVaultScreen(
                            lockState = state.lockState,
                            busy = state.busy,
                            errorMessage = state.errorMessage,
                            onInitialize = viewModel::initializeVault,
                            onUnlock = viewModel::unlockVault,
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
                            onRequestPermissions = ::requestAllSyncPermissions,
                            onRequestDialerRole = { requestSystemRole(RoleManager.ROLE_DIALER) },
                            onRequestSmsRole = { requestSystemRole(RoleManager.ROLE_SMS) },
                            onOpenInitialSetup = {
                                viewModel.closeSettings()
                                viewModel.openInitialSetup()
                            },
                            onSaveConfig = viewModel::saveServerConfig,
                            onStartFirewall = ::startVpnFirewall,
                            onStopFirewall = { VaultFirewallVpnService.stop(this@MainActivity) },
                            onLock = viewModel::lockVault
                        )
                    }
                } else {
                    var hideBottomIsland by remember { mutableStateOf(false) }
                    var showAccountMenu by remember { mutableStateOf(false) }
                    val activeProfile = state.accountProfiles.firstOrNull { it.isActive }
                        ?: state.accountProfiles.firstOrNull()

                    val avatarAction: @Composable () -> Unit = {
                        AccountAvatarButton(
                            profile = activeProfile,
                            firewallRunning = firewallRunning,
                            onClick = { showAccountMenu = true },
                            size = 36.dp
                        )
                    }

                    BackHandler(enabled = !state.navState.isOverview) {
                        hideBottomIsland = false
                        viewModel.handleSystemBack()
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
                                    onResetDashboard = viewModel::resetDashboardLayout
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
                                    topBarTrailing = avatarAction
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
                                    topBarTrailing = avatarAction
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
                                    topBarTrailing = avatarAction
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

                        FloatingIslandBar(
                            navState = state.navState,
                            hidden = hideBottomIsland,
                            onSelectPrimary = { target ->
                                hideBottomIsland = false
                                viewModel.openSection(target)
                            },
                            onReturnToOverview = {
                                hideBottomIsland = false
                                viewModel.returnToOverview()
                            },
                            onSelectPhoneTab = viewModel::selectPhoneSubTab,
                            onSelectMessagesTab = viewModel::selectMessagesSubTab,
                            onSelectNotesTab = viewModel::selectNotesSubTab,
                            onSelectDriveTab = viewModel::selectDriveSubTab,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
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
