package ir.jklqw.vaultsync.ui

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Telephony
import android.util.Base64
import androidx.core.content.ContextCompat
import ir.jklqw.vaultsync.core.model.PendingChatAttachment
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ir.jklqw.vaultsync.VaultSyncApp
import ir.jklqw.vaultsync.core.VaultLockState
import ir.jklqw.vaultsync.core.model.BookmarkItem
import ir.jklqw.vaultsync.core.model.CalendarVaultEntry
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.DriveFileManagerLogic
import ir.jklqw.vaultsync.core.model.DriveTransferRecord
import ir.jklqw.vaultsync.core.model.VaultDriveFolder
import ir.jklqw.vaultsync.core.model.GalleryAssetSummary
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.core.model.InstalledAppRule
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.core.model.MemoirEntry
import ir.jklqw.vaultsync.core.model.MessagesMetaState
import ir.jklqw.vaultsync.core.model.ScheduledSmsEntry
import ir.jklqw.vaultsync.core.model.OverviewDashboardConfig
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.model.SyncReport
import ir.jklqw.vaultsync.core.network.AccountProfileLogic
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.core.launcher.HomeWorkspaceLogic
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherShortcutEntry
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherWorkspaceConfig
import ir.jklqw.vaultsync.core.launcher.StableTreeMemory
import ir.jklqw.vaultsync.core.network.VaultAccountProfile
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.navigation.NotesSubTab
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.navigation.VaultNavState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ir.jklqw.vaultsync.core.launcher.DeviceQuickControls
import ir.jklqw.vaultsync.core.launcher.FocusTimerLogic
import ir.jklqw.vaultsync.core.launcher.FocusTimerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class SetupReadiness(
    val isDefaultHome: Boolean = false,
    val isDefaultDialer: Boolean = false,
    val isDefaultSms: Boolean = false,
    val callsAndContactsGranted: Boolean = false,
    val smsPermissionsGranted: Boolean = false,
    val mediaPermissionsGranted: Boolean = false,
    val calendarPermissionsGranted: Boolean = false,
    val notificationsGranted: Boolean = false
)

data class VaultUiState(
    val lockState: VaultLockState = VaultLockState.LOCKED,
    val busy: Boolean = false,
    val aiThinking: Boolean = false,
    val showInitialSetup: Boolean = false,
    val setupReadiness: SetupReadiness = SetupReadiness(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val moduleCounts: Map<SyncModule, Int> = emptyMap(),
    val lastSync: SyncReport? = null,
    val serverConfig: AllowedServerConfig = AllowedServerConfig(),
    val messengerThreads: List<MessengerThreadItem> = emptyList(),
    val activeThreadKey: String? = null,
    val galleryAssets: List<GalleryAssetSummary> = emptyList(),
    val memoirEntries: List<MemoirEntry> = emptyList(),
    val syncBoardDocs: List<SyncBoardDocument> = emptyList(),
    val calendarEvents: List<CalendarVaultEntry> = emptyList(),
    val contacts: List<ContactVaultEntry> = emptyList(),
    val bookmarks: List<BookmarkItem> = emptyList(),
    val callList: List<CallVaultEntry> = emptyList(),
    val installedApps: List<InstalledAppRule> = emptyList(),
    val pendingSharedBookmarkUrl: String? = null,
    val navState: VaultNavState = VaultNavState(),
    val accountProfiles: List<VaultAccountProfile> = emptyList(),
    val showSettings: Boolean = false,
    val dashboardConfig: OverviewDashboardConfig = OverviewDashboardConfig.defaultConfig(),
    val driveFolders: List<VaultDriveFolder> = emptyList(),
    val currentDrivePath: String = "/",
    val recentTransfers: List<DriveTransferRecord> = emptyList(),
    val messagesMeta: MessagesMetaState = MessagesMetaState(),
    val favoriteContactIds: Set<String> = emptySet(),
    val speedDials: Map<String, String> = emptyMap(),
    val launcherApps: List<LauncherAppEntry> = emptyList(),
    val launcherWorkspace: LauncherWorkspaceConfig = LauncherWorkspaceConfig.defaultConfig(),
    val showAppDrawer: Boolean = false,
    val showSpotlightSearch: Boolean = false,
    val launcherPrivacy: LauncherPrivacyConfig = LauncherPrivacyConfig(),
    val homeResetNonce: Int = 0,
    val focusTimer: FocusTimerState = FocusTimerState(),
    val dockVersionNonce: Int = 0,
    val treeStabilityMemory: StableTreeMemory = StableTreeMemory()
)

class VaultViewModel(application: Application) : AndroidViewModel(application) {

    private val manager = (application as VaultSyncApp).vaultManager
    @Volatile
    private var lastAutoSyncMs: Long = 0L
    @Volatile
    private var autoSyncInFlight: Boolean = false
    private var focusTickerJob: Job? = null

    private val _state = MutableStateFlow(
        run {
            val initialCfg = manager.loadServerConfig()
            val initialLock = manager.getLockState()
            VaultUiState(
                lockState = initialLock,
                showInitialSetup = (initialLock == VaultLockState.UNLOCKED) && !initialCfg.onboardingCompleted,
                setupReadiness = inspectSetupReadiness(),
                serverConfig = initialCfg,
                accountProfiles = manager.loadAccountProfiles(),
                dashboardConfig = manager.loadDashboardConfig(),
                messagesMeta = manager.loadMessagesMeta(),
                favoriteContactIds = manager.loadFavoriteContactIds(),
                speedDials = manager.loadSpeedDials(),
                launcherWorkspace = manager.loadLauncherWorkspace(),
                launcherPrivacy = manager.loadLauncherPrivacy(),
                treeStabilityMemory = manager.loadTreeStabilityMemory()
            )
        }
    )
    val state: StateFlow<VaultUiState> = _state.asStateFlow()

    init {
        manager.installedAppsRepo.startObserving()
        viewModelScope.launch {
            manager.installedAppsRepo.apps.collect { apps ->
                _state.value = _state.value.copy(launcherApps = apps)
            }
        }
        if (!manager.isUnlocked && manager.getLockState() == VaultLockState.LOCKED) {
            tryAutoUnlockFromPhonePasskey()
        }
        if (manager.isUnlocked) {
            refreshAll()
            triggerAutoSyncIfDue(force = true)
        }
    }

    override fun onCleared() {
        manager.installedAppsRepo.stopObserving()
        super.onCleared()
    }

    fun onAppResumed() {
        if (manager.checkAutoLockTimeout()) {
            _state.value = VaultUiState(
                lockState = VaultLockState.LOCKED,
                serverConfig = manager.loadServerConfig(),
                accountProfiles = manager.loadAccountProfiles(),
                dashboardConfig = manager.loadDashboardConfig(),
                launcherApps = _state.value.launcherApps,
                launcherWorkspace = manager.loadLauncherWorkspace(),
                launcherPrivacy = manager.loadLauncherPrivacy(),
                treeStabilityMemory = manager.loadTreeStabilityMemory(),
                setupReadiness = inspectSetupReadiness(),
                statusMessage = "قفل خودکار پس از عدم فعالیت فعال شد."
            )
        } else {
            if (!manager.isUnlocked && manager.getLockState() == VaultLockState.LOCKED) {
                tryAutoUnlockFromPhonePasskey()
            }
            manager.touchActivity()
            refreshSetupReadiness()
            if (manager.isUnlocked) {
                triggerAutoSyncIfDue(force = false)
            }
        }
    }

    /**
     * Automatically collects all granted device modules and syncs encrypted envelopes
     * with Drive in the background (no manual sync buttons needed).
     */
    fun triggerAutoSyncIfDue(force: Boolean = false) {
        if (!manager.isUnlocked || autoSyncInFlight) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoSyncMs < 30_000L) return
        autoSyncInFlight = true
        lastAutoSyncMs = now

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val r = inspectSetupReadiness()
                if (r.callsAndContactsGranted) {
                    runCatching { manager.collectModuleFromDevice(SyncModule.CONTACTS) }
                    runCatching { manager.collectModuleFromDevice(SyncModule.CALLS) }
                }
                if (r.smsPermissionsGranted) {
                    runCatching { manager.collectModuleFromDevice(SyncModule.SMS) }
                }
                if (r.calendarPermissionsGranted) {
                    runCatching { manager.collectModuleFromDevice(SyncModule.CALENDAR) }
                }
                if (r.mediaPermissionsGranted) {
                    runCatching { manager.collectModuleFromDevice(SyncModule.GALLERY) }
                }
                runCatching { manager.syncWithDrive() }
                refreshAllInternal()
            } finally {
                autoSyncInFlight = false
            }
        }
    }

    fun inspectSetupReadiness(): SetupReadiness {
        val ctx = getApplication<Application>()
        fun has(perm: String) = ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

        val isHome = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_HOME) == true
        } else {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == ctx.packageName
        }

        val isDialer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true
        } else false

        val isSms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
        } else {
            Telephony.Sms.getDefaultSmsPackage(ctx) == ctx.packageName
        }

        val callsAndContacts = has(Manifest.permission.READ_CONTACTS) &&
            has(Manifest.permission.READ_CALL_LOG) &&
            has(Manifest.permission.CALL_PHONE)

        val smsPerms = has(Manifest.permission.READ_SMS) &&
            has(Manifest.permission.SEND_SMS) &&
            has(Manifest.permission.RECEIVE_SMS)

        val mediaPerms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            has(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val calendarPerms = has(Manifest.permission.READ_CALENDAR) && has(Manifest.permission.WRITE_CALENDAR)
        val notifPerms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            has(Manifest.permission.POST_NOTIFICATIONS)
        } else true

        return SetupReadiness(
            isDefaultHome = isHome,
            isDefaultDialer = isDialer,
            isDefaultSms = isSms,
            callsAndContactsGranted = callsAndContacts,
            smsPermissionsGranted = smsPerms,
            mediaPermissionsGranted = mediaPerms,
            calendarPermissionsGranted = calendarPerms,
            notificationsGranted = notifPerms
        )
    }

    fun refreshSetupReadiness() {
        _state.value = _state.value.copy(setupReadiness = inspectSetupReadiness())
    }

    fun openInitialSetup() {
        _state.value = _state.value.copy(
            showInitialSetup = true,
            setupReadiness = inspectSetupReadiness(),
            errorMessage = null
        )
    }

    fun completeInitialSetup(updatedConfig: AllowedServerConfig, collectGrantedNow: Boolean) {
        val finalCfg = updatedConfig.copy(onboardingCompleted = true)
        manager.saveServerConfig(finalCfg)
        _state.value = _state.value.copy(
            serverConfig = finalCfg,
            showInitialSetup = false,
            setupReadiness = inspectSetupReadiness(),
            statusMessage = "تنظیمات اولیه ذخیره شد و خزانه آماده استفاده است."
        )
        if (collectGrantedNow && manager.isUnlocked) {
            viewModelScope.launch(Dispatchers.IO) {
                val r = inspectSetupReadiness()
                val modules = buildList {
                    if (r.callsAndContactsGranted) {
                        add(SyncModule.CONTACTS)
                        add(SyncModule.CALLS)
                    }
                    if (r.smsPermissionsGranted) add(SyncModule.SMS)
                    if (r.calendarPermissionsGranted) add(SyncModule.CALENDAR)
                    if (r.mediaPermissionsGranted) add(SyncModule.GALLERY)
                }
                var totalCollected = 0
                modules.forEach { m ->
                    runCatching { totalCollected += manager.collectModuleFromDevice(m) }
                }
                refreshAllInternal()
                if (modules.isNotEmpty()) {
                    _state.value = _state.value.copy(
                        statusMessage = "راه‌اندازی کامل شد • $totalCollected مورد از ${modules.size} بخش رمزنگاری شد."
                    )
                }
            }
        }
    }

    fun onAppBackgrounded() {
        manager.touchActivity()
    }


    // --- 3-Level Morphing Island Navigation ---




    // --- Android Home Launcher, App Drawer & Multi-Page Workspace (Phases 13-15) ---

    fun openAppDrawer() {
        _state.value = _state.value.copy(showAppDrawer = true)
    }

    fun closeAppDrawer() {
        _state.value = _state.value.copy(showAppDrawer = false)
    }


    // --- Built-in Focus / Pomodoro Timer (Phase 23-24) ---

    fun startFocusPreset(minutes: Int, label: String) {
        _state.value = _state.value.copy(
            focusTimer = FocusTimerLogic.startPreset(_state.value.focusTimer, minutes, label),
            statusMessage = "Started $minutes-min $label session."
        )
        ensureFocusTickerRunning()
    }

    fun toggleFocusTimer() {
        val next = FocusTimerLogic.togglePause(_state.value.focusTimer)
        _state.value = _state.value.copy(focusTimer = next)
        if (next.isRunning) ensureFocusTickerRunning() else focusTickerJob?.cancel()
    }

    fun stopFocusTimer() {
        focusTickerJob?.cancel()
        _state.value = _state.value.copy(focusTimer = FocusTimerLogic.stop(_state.value.focusTimer))
    }

    private fun ensureFocusTickerRunning() {
        focusTickerJob?.cancel()
        focusTickerJob = viewModelScope.launch {
            while (_state.value.focusTimer.isActive && _state.value.focusTimer.isRunning) {
                delay(1_000L)
                val prev = _state.value.focusTimer
                val next = FocusTimerLogic.tickOneSecond(prev)
                val finished = prev.isActive && !next.isActive
                _state.value = _state.value.copy(
                    focusTimer = next,
                    statusMessage = if (finished) "${prev.modeLabel} session completed!" else _state.value.statusMessage
                )
            }
        }
    }

    fun openSpotlightSearch() {
        _state.value = _state.value.copy(showSpotlightSearch = true, showAppDrawer = false)
    }

    fun closeSpotlightSearch() {
        _state.value = _state.value.copy(showSpotlightSearch = false)
    }

    fun onHomeButtonPressed() {
        // Never abort Initial Setup when Android sends CATEGORY_HOME immediately after ROLE_HOME is granted!
        val keepSetupOpen = _state.value.showInitialSetup ||
            (manager.isUnlocked && !manager.loadServerConfig().onboardingCompleted)
        _state.value = _state.value.copy(
            showInitialSetup = keepSetupOpen,
            setupReadiness = inspectSetupReadiness(),
            showAppDrawer = false,
            showSpotlightSearch = false,
            showSettings = false,
            activeThreadKey = null,
            navState = _state.value.navState.returnToOverview(),
            homeResetNonce = _state.value.homeResetNonce + 1
        )
    }

    // --- Launcher Privacy Suite & Encrypted Layout Sync (Phases 17-18) ---

    private fun updateLauncherPrivacy(transform: (LauncherPrivacyConfig) -> LauncherPrivacyConfig) {
        val next = transform(_state.value.launcherPrivacy)
        manager.saveLauncherPrivacy(next)
        _state.value = _state.value.copy(launcherPrivacy = next)
    }

    fun toggleHideApp(packageName: String) {
        val wasHidden = packageName in _state.value.launcherPrivacy.hiddenPackages
        updateLauncherPrivacy { LauncherPrivacyLogic.toggleHidden(it, packageName) }
        _state.value = _state.value.copy(
            statusMessage = if (wasHidden) "App restored to App Drawer." else "App hidden inside Vault (invisible when locked)."
        )
    }

    fun toggleLockApp(packageName: String) {
        val wasLocked = packageName in _state.value.launcherPrivacy.lockedPackages
        updateLauncherPrivacy { LauncherPrivacyLogic.toggleLocked(it, packageName) }
        _state.value = _state.value.copy(
            statusMessage = if (wasLocked) "Removed Vault lock from app." else "App now requires Vault unlock to launch."
        )
    }

    fun setShowFirewallDots(enabled: Boolean) = updateLauncherPrivacy { it.copy(showFirewallDots = enabled) }
    fun setShowNotificationDots(enabled: Boolean) = updateLauncherPrivacy { it.copy(showNotificationDots = enabled) }

    fun backupLauncherLayoutToVault() {
        viewModelScope.launch(Dispatchers.IO) {
            manager.persistEncryptedLauncherBackupIfUnlocked()
            _state.value = _state.value.copy(statusMessage = "Launcher layout encrypted & queued for Drive sync.")
        }
    }

    fun restoreLauncherLayoutFromVault() {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = manager.restoreLauncherLayoutFromEncryptedVault()
            if (ok) {
                _state.value = _state.value.copy(
                    dashboardConfig = manager.loadDashboardConfig(),
                    launcherWorkspace = manager.loadLauncherWorkspace(),
                    launcherPrivacy = manager.loadLauncherPrivacy(),
                    speedDials = manager.loadSpeedDials(),
                    statusMessage = "Restored launcher pages, widgets & privacy rules from encrypted Vault."
                )
            } else {
                _state.value = _state.value.copy(errorMessage = "No encrypted launcher backup found in Vault yet.")
            }
        }
    }

    fun openDriveFolderFromSearch(folderPath: String) {
        _state.value = _state.value.copy(
            currentDrivePath = DriveFileManagerLogic.normalizePath(folderPath),
            navState = _state.value.navState.selectDriveTab(DriveSubTab.FILES)
        )
    }

    fun loadAppIcon(app: LauncherAppEntry): ImageBitmap? =
        manager.installedAppsRepo.loadIcon(app)

    fun loadAppShortcuts(app: LauncherAppEntry): List<LauncherShortcutEntry> =
        manager.installedAppsRepo.loadAppShortcuts(app)

    fun launchInstalledApp(app: LauncherAppEntry) {
        val ok = manager.installedAppsRepo.launchApp(app)
        if (!ok) {
            _state.value = _state.value.copy(errorMessage = "Could not launch ${app.label}")
        }
    }

    fun launchAppShortcut(shortcut: LauncherShortcutEntry) {
        manager.installedAppsRepo.launchShortcut(shortcut)
    }

    fun openAppInfo(app: LauncherAppEntry) = manager.installedAppsRepo.openAppInfo(app)
    fun requestUninstallApp(app: LauncherAppEntry) = manager.installedAppsRepo.requestUninstall(app)

    private fun updateWorkspace(transform: (LauncherWorkspaceConfig) -> LauncherWorkspaceConfig) {
        val next = transform(_state.value.launcherWorkspace)
        manager.saveLauncherWorkspace(next)
        _state.value = _state.value.copy(launcherWorkspace = next)
    }

    fun pinAppToHomePage(pageIndex: Int, app: LauncherAppEntry) {
        updateWorkspace { HomeWorkspaceLogic.pinApp(it, pageIndex, app) }
        _state.value = _state.value.copy(statusMessage = "Pinned «${app.label}» to Home.")
    }

    fun removeHomeItem(pageIndex: Int, itemId: String) =
        updateWorkspace { HomeWorkspaceLogic.removeItem(it, pageIndex, itemId) }

    fun createHomeFolder(pageIndex: Int, title: String) =
        updateWorkspace { HomeWorkspaceLogic.createFolder(it, pageIndex, title) }

    fun addAppToHomeFolder(pageIndex: Int, folderId: String, app: LauncherAppEntry) =
        updateWorkspace { HomeWorkspaceLogic.addAppToFolder(it, pageIndex, folderId, app) }

    fun removeAppFromHomeFolder(pageIndex: Int, folderId: String, componentKey: String) =
        updateWorkspace { HomeWorkspaceLogic.removeAppFromFolder(it, pageIndex, folderId, componentKey) }

    fun renameHomeFolder(pageIndex: Int, folderId: String, newTitle: String) =
        updateWorkspace { HomeWorkspaceLogic.renameFolder(it, pageIndex, folderId, newTitle) }

    fun movePinToHomeFolder(pageIndex: Int, pinId: String, folderId: String) =
        updateWorkspace { HomeWorkspaceLogic.movePinIntoFolder(it, pageIndex, pinId, folderId) }


    fun reorderHomeItems(pageIndex: Int, fromItemId: String, toItemId: String) =
        updateWorkspace { HomeWorkspaceLogic.reorderItems(it, pageIndex, fromItemId, toItemId) }

    fun mergePinsToHomeFolder(pageIndex: Int, draggedPinId: String, targetPinId: String) {
        updateWorkspace { HomeWorkspaceLogic.mergePinsIntoNewFolder(it, pageIndex, draggedPinId, targetPinId) }
        _state.value = _state.value.copy(statusMessage = "Created App Folder.")
    }

    fun renameHomePage(pageIndex: Int, newTitle: String) =
        updateWorkspace { HomeWorkspaceLogic.renamePage(it, pageIndex, newTitle) }

    fun moveHomePage(fromIndex: Int, toIndex: Int) =
        updateWorkspace { HomeWorkspaceLogic.movePage(it, fromIndex, toIndex) }

    fun toggleDockAppPackage(packageName: String) {
        val cfg = manager.loadServerConfig()
        val cur = cfg.dockAppPackages.toMutableList()
        val added = if (packageName in cur) {
            cur.remove(packageName)
            false
        } else {
            if (cur.size >= 4) cur.removeAt(0)
            cur.add(packageName)
            true
        }
        // Automatically activate HYBRID_DOCK when pinning so the user sees the pinned app immediately!
        val updated = cfg.copy(
            dockAppPackages = cur,
            dockMode = if (added) ir.jklqw.vaultsync.core.launcher.VaultDockMode.HYBRID_DOCK.name else cfg.dockMode
        )
        manager.saveServerConfig(updated)
        _state.value = _state.value.copy(
            serverConfig = updated,
            dockVersionNonce = _state.value.dockVersionNonce + 1,
            statusMessage = if (added) "Pinned to Hybrid Dock (${cur.size}/4)." else "Removed from Hybrid Dock."
        )
    }

    fun tryAutoUnlockFromPhonePasskey(): Boolean {
        if (manager.isUnlocked) return true
        val cfg = manager.loadServerConfig()
        if (!cfg.biometricPasskeyEnabled || !manager.biometricPasskeyStore.hasEnrolledPassphrase()) return false
        if (manager.biometricPasskeyStore.isKeyguardLocked()) return false
        val unwrapped = manager.biometricPasskeyStore.unwrapPassphrase() ?: return false
        return try {
            manager.unlock(unwrapped)
            _state.value = _state.value.copy(
                lockState = VaultLockState.UNLOCKED,
                showInitialSetup = !cfg.onboardingCompleted,
                setupReadiness = inspectSetupReadiness()
            )
            refreshAll()
            if (cfg.onboardingCompleted) {
                triggerAutoSyncIfDue(force = false)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun hasBiometricPasskeyReady(): Boolean =
        manager.loadServerConfig().biometricPasskeyEnabled && manager.biometricPasskeyStore.hasEnrolledPassphrase()

    fun authenticateBiometricPasskey(
        activityContext: android.content.Context,
        onError: (String) -> Unit = { reportError(it) }
    ) {
        val authBound = manager.loadServerConfig().authBoundBiometric
        manager.biometricPasskeyStore.authenticateAndUnwrap(
            activityContext = activityContext,
            authBound = authBound,
            onSuccess = { pass -> unlockVault(pass) },
            onError = onError
        )
    }

    fun syncRemoteVaultBootstrap(passphrase: String, recoveryKey: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                val createdRecovery = manager.syncOrCreateRemoteBootstrap(passphrase, recoveryKey)
                refreshAllInternal()
                _state.value = _state.value.copy(
                    busy = false,
                    lockState = VaultLockState.UNLOCKED,
                    statusMessage = if (createdRecovery != null) {
                        "Remote v2 vault created! Save Recovery Key: $createdRecovery"
                    } else {
                        "Remote v2 Hybrid PQC vault unlocked from Drive."
                    }
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false, errorMessage = "Bootstrap error: ${e.message}")
            }
        }
    }

    fun importBootstrapFromUri(uri: Uri, passphrase: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                    String(it.readBytes(), Charsets.UTF_8)
                } ?: throw IllegalStateException("Cannot read selected bootstrap file.")
                val count = manager.importEncryptedBootstrapJson(text, passphrase)
                refreshAllInternal()
                _state.value = _state.value.copy(
                    busy = false,
                    lockState = VaultLockState.UNLOCKED,
                    statusMessage = "Imported vault bootstrap ($count envelope(s))."
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false, errorMessage = "Import failed: ${e.message}")
            }
        }
    }

    fun onDeviceScreenLocked() {
        if (!manager.isUnlocked) return
        lockVault()
    }

    fun onDeviceUserPresent() {
        if (!manager.isUnlocked && manager.getLockState() == VaultLockState.LOCKED) {
            tryAutoUnlockFromPhonePasskey()
        }
    }

    fun persistTreeStabilityMemory(next: StableTreeMemory) {
        if (next == _state.value.treeStabilityMemory) return
        manager.saveTreeStabilityMemory(next)
        _state.value = _state.value.copy(treeStabilityMemory = next)
    }

    fun resetTreeStabilityMemory() {
        val empty = StableTreeMemory()
        manager.saveTreeStabilityMemory(empty)
        _state.value = _state.value.copy(
            treeStabilityMemory = empty,
            statusMessage = "Huffman folder memory reset — layout recalculated fresh."
        )
    }

    fun applyPureBlackBackground() {
        viewModelScope.launch(Dispatchers.IO) {
            val wallpaperOk = runCatching {
                val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.BLACK)
                android.app.WallpaperManager.getInstance(getApplication()).setBitmap(bmp)
                true
            }.getOrDefault(false)
            val updated = manager.loadServerConfig().copy(
                themeMode = "AMOLED",
                wallpaperScrimAlpha = 0.85f,
                blackBackgroundTipDismissed = true
            )
            manager.saveServerConfig(updated)
            _state.value = _state.value.copy(
                serverConfig = updated,
                statusMessage = if (wallpaperOk) "پس‌زمینه مشکی مطلق (AMOLED + Wallpaper) اعمال شد ✓" else "تم مشکی AMOLED فعال شد ✓"
            )
        }
    }

    fun dismissBlackBackgroundTip() {
        val updated = manager.loadServerConfig().copy(blackBackgroundTipDismissed = true)
        manager.saveServerConfig(updated)
        _state.value = _state.value.copy(serverConfig = updated)
    }

    fun activateStealthFocusMode() {
        val ctx = getApplication<Application>()
        val dash = _state.value.dashboardConfig
        if (!dash.privacyBlurEnabled) {
            val updatedDash = dash.copy(privacyBlurEnabled = true)
            manager.saveDashboardConfig(updatedDash)
            _state.value = _state.value.copy(dashboardConfig = updatedDash)
        }
        runCatching {
            val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
            am?.ringerMode = android.media.AudioManager.RINGER_MODE_VIBRATE
        }
        if (!_state.value.focusTimer.isRunning) {
            toggleFocusTimer()
        }
        _state.value = _state.value.copy(
            statusMessage = "Stealth Focus ON: Privacy Mask + Vibrate + 25m Timer."
        )
    }

    fun setAppPromotionAlgorithm(algoName: String) {
        val cfg = manager.loadServerConfig().copy(appPromotionAlgorithm = algoName)
        manager.saveServerConfig(cfg)
        _state.value = _state.value.copy(
            serverConfig = cfg,
            statusMessage = "Smart App Ranking set to ${ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm.fromStored(algoName).titleEn}."
        )
    }

    fun addHomePage() {
        updateWorkspace { HomeWorkspaceLogic.addPage(it) }
        _state.value = _state.value.copy(statusMessage = "Added new Home App page.")
    }

    fun removeHomePage(pageIndex: Int) =
        updateWorkspace { HomeWorkspaceLogic.removePage(it, pageIndex) }

    // --- Editable Overview Dashboard Gadgets ---

    private fun updateDashboard(transform: (OverviewDashboardConfig) -> OverviewDashboardConfig) {
        val next = transform(_state.value.dashboardConfig)
        manager.saveDashboardConfig(next)
        _state.value = _state.value.copy(dashboardConfig = next)
    }

    fun addDashboardGadget(type: GadgetType) = updateDashboard { it.addGadget(type) }
    fun removeDashboardGadget(type: GadgetType) = updateDashboard { it.removeGadget(type) }
    fun cycleDashboardGadgetSize(type: GadgetType) = updateDashboard { it.cycleSize(type) }
    fun moveDashboardGadgetUp(type: GadgetType) = updateDashboard { it.moveUp(type) }
    fun moveDashboardGadgetDown(type: GadgetType) = updateDashboard { it.moveDown(type) }
    fun setDashboardGadgetSize(type: GadgetType, size: GadgetSize) = updateDashboard { it.setSize(type, size) }
    fun reorderDashboardGadget(fromType: GadgetType, toType: GadgetType) = updateDashboard { it.reorderByType(fromType, toType) }
    fun toggleDashboardPrivacyBlur() = updateDashboard { it.togglePrivacyBlur() }
    fun resetDashboardLayout() = updateDashboard { OverviewDashboardConfig.defaultConfig() }

    fun launchQuickAiPromptFromOverview(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        val model = manager.loadServerConfig().aiModelName.ifBlank { "gemini-2.5-flash" }
        _state.value = _state.value.copy(
            navState = _state.value.navState.selectMessagesTab(MessagesSubTab.ALL)
        )
        startModelConversation(
            modelId = model,
            title = clean.take(28),
            firstPrompt = clean
        )
    }

    // --- Account Switcher & Settings Hub ---

    fun openSettings() {
        _state.value = _state.value.copy(showSettings = true)
    }

    fun closeSettings() {
        _state.value = _state.value.copy(showSettings = false)
    }

    fun switchAccountProfile(profileId: String) {
        val current = manager.loadAccountProfiles()
        val updated = AccountProfileLogic.switchActive(current, profileId)
        manager.saveAccountProfiles(updated)
        val active = updated.firstOrNull { it.isActive } ?: return
        val nextCfg = manager.loadServerConfig().copy(
            driveBaseUrl = active.driveBaseUrl,
            aiBaseUrl = active.aiBaseUrl,
            useLocalMockDrive = active.useLocalMockDrive,
            useLocalMockAi = active.useLocalMockAi
        )
        manager.serverConfigStore.save(nextCfg)
        _state.value = _state.value.copy(
            serverConfig = nextCfg,
            accountProfiles = updated,
            statusMessage = "Switched to «${active.displayName}» (${active.endpointLabel})"
        )
    }

    fun addAccountProfile(
        displayName: String,
        driveBaseUrl: String,
        aiBaseUrl: String,
        offlineMock: Boolean
    ) {
        val current = manager.loadAccountProfiles()
        val updated = AccountProfileLogic.addProfile(
            existing = current,
            displayName = displayName,
            driveBaseUrl = driveBaseUrl,
            aiBaseUrl = aiBaseUrl,
            useLocalMockDrive = offlineMock,
            useLocalMockAi = offlineMock
        )
        manager.saveAccountProfiles(updated)
        val active = updated.first { it.isActive }
        val nextCfg = manager.loadServerConfig().copy(
            driveBaseUrl = active.driveBaseUrl,
            aiBaseUrl = active.aiBaseUrl,
            useLocalMockDrive = active.useLocalMockDrive,
            useLocalMockAi = active.useLocalMockAi
        )
        manager.serverConfigStore.save(nextCfg)
        _state.value = _state.value.copy(
            serverConfig = nextCfg,
            accountProfiles = updated,
            statusMessage = "Added & activated «${active.displayName}»"
        )
    }

    fun removeAccountProfile(profileId: String) {
        val updated = AccountProfileLogic.removeProfile(manager.loadAccountProfiles(), profileId)
        manager.saveAccountProfiles(updated)
        _state.value = _state.value.copy(accountProfiles = updated)
    }

    fun openSection(section: PrimarySection) {
        if (section != PrimarySection.MESSAGES) {
            _state.value = _state.value.copy(
                activeThreadKey = null,
                navState = _state.value.navState.openSection(section)
            )
        } else {
            _state.value = _state.value.copy(
                navState = _state.value.navState.openSection(section)
            )
        }
    }

    fun returnToOverview() {
        _state.value = _state.value.copy(
            activeThreadKey = null,
            navState = _state.value.navState.returnToOverview()
        )
    }

    fun selectPhoneSubTab(tab: PhoneSubTab) {
        _state.value = _state.value.copy(navState = _state.value.navState.selectPhoneTab(tab))
    }

    fun selectMessagesSubTab(tab: MessagesSubTab) {
        _state.value = _state.value.copy(navState = _state.value.navState.selectMessagesTab(tab))
    }

    fun selectNotesSubTab(tab: NotesSubTab) {
        _state.value = _state.value.copy(navState = _state.value.navState.selectNotesTab(tab))
    }

    fun selectDriveSubTab(tab: DriveSubTab) {
        _state.value = _state.value.copy(navState = _state.value.navState.selectDriveTab(tab))
    }

    fun handleSystemBack(): Boolean {
        val (nextNav, consumed) = _state.value.navState.handleBack()
        if (consumed) {
            _state.value = _state.value.copy(activeThreadKey = null, navState = nextNav)
        }
        return consumed
    }

    fun selectThread(threadKey: String?) {
        val nextMeta = if (threadKey != null) {
            _state.value.messagesMeta.markRead(threadKey).also { manager.saveMessagesMeta(it) }
        } else _state.value.messagesMeta
        _state.value = _state.value.copy(activeThreadKey = threadKey, messagesMeta = nextMeta)
    }

    fun showStatus(message: String) {
        _state.value = _state.value.copy(statusMessage = message)
    }

    // --- Fossify Messages Metadata (Pin, Archive, Unread, Scheduled SMS) ---

    private fun updateMessagesMeta(transform: (MessagesMetaState) -> MessagesMetaState) {
        val next = transform(_state.value.messagesMeta)
        manager.saveMessagesMeta(next)
        _state.value = _state.value.copy(messagesMeta = next)
    }

    fun togglePinThread(threadKey: String) = updateMessagesMeta { it.togglePin(threadKey) }
    fun toggleArchiveThread(threadKey: String) = updateMessagesMeta { it.toggleArchive(threadKey) }
    fun toggleUnreadThread(threadKey: String) = updateMessagesMeta { it.toggleUnread(threadKey) }

    fun scheduleSms(
        address: String,
        body: String,
        delayMinutes: Long,
        simLabel: String,
        subscriptionId: Int?,
        encryptOnWire: Boolean
    ) {
        val entry = ScheduledSmsEntry(
            id = "sched_${UUID.randomUUID().toString().take(8)}",
            address = address.trim(),
            body = body.trim(),
            scheduledAtMs = System.currentTimeMillis() + delayMinutes * 60_000L,
            simSlotLabel = simLabel,
            subscriptionId = subscriptionId,
            encryptOnWire = encryptOnWire
        )
        updateMessagesMeta { it.addScheduled(entry) }
        _state.value = _state.value.copy(statusMessage = "SMS scheduled in $delayMinutes min ($simLabel).")
    }

    fun cancelScheduledSms(id: String) {
        updateMessagesMeta { it.removeScheduled(id) }
        _state.value = _state.value.copy(statusMessage = "Scheduled SMS cancelled.")
    }

    fun clearBanner() {
        _state.value = _state.value.copy(statusMessage = null, errorMessage = null)
    }

    fun reportError(message: String) {
        _state.value = _state.value.copy(errorMessage = message)
    }

    fun openSmsConversation(address: String) {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) return
        _state.value = _state.value.copy(activeThreadKey = "sms:$trimmed")
    }

    fun onSharedUrlReceived(url: String) {
        _state.value = _state.value.copy(pendingSharedBookmarkUrl = url)
        if (manager.isUnlocked) {
            addBookmark(title = "Shared Link", url = url, tagsRaw = "browser")
            _state.value = _state.value.copy(pendingSharedBookmarkUrl = null)
        }
    }

    fun initializeVault(passphrase: String, autoLockMinutes: Int = 5) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                manager.initializeVault(passphrase)
                val updatedCfg = manager.loadServerConfig().copy(autoLockMinutes = autoLockMinutes)
                manager.saveServerConfig(updatedCfg)
                _state.value = _state.value.copy(
                    lockState = VaultLockState.UNLOCKED,
                    busy = false,
                    serverConfig = updatedCfg,
                    showInitialSetup = !updatedCfg.onboardingCompleted,
                    setupReadiness = inspectSetupReadiness(),
                    statusMessage = "خزانه رمزنگاری‌شده ایجاد شد."
                )
                refreshAllInternal()
                if (!updatedCfg.onboardingCompleted) return@launch
                triggerAutoSyncIfDue(force = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false, errorMessage = e.message)
            }
        }
    }

    fun unlockVault(passphrase: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                manager.unlock(passphrase)
                val cfg = manager.loadServerConfig()
                _state.value = _state.value.copy(
                    lockState = VaultLockState.UNLOCKED,
                    busy = false,
                    showInitialSetup = !cfg.onboardingCompleted,
                    setupReadiness = inspectSetupReadiness()
                )
                refreshAllInternal()
                _state.value.pendingSharedBookmarkUrl?.let { pending ->
                    manager.bookmarkManager.addBookmark(
                        title = "Shared Link",
                        url = pending,
                        tags = listOf("browser"),
                        deviceId = manager.getOrCreateDeviceId()
                    )
                    _state.value = _state.value.copy(pendingSharedBookmarkUrl = null)
                    refreshAllInternal()
                }
                triggerAutoSyncIfDue(force = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false, errorMessage = e.message)
            }
        }
    }

    fun lockVault() {
        manager.lock()
        DeviceQuickControls.clearVolatileClipboard()
        _state.value = VaultUiState(
            lockState = VaultLockState.LOCKED,
            serverConfig = manager.loadServerConfig(),
            accountProfiles = manager.loadAccountProfiles(),
            dashboardConfig = manager.loadDashboardConfig(),
            launcherApps = _state.value.launcherApps,
            launcherWorkspace = manager.loadLauncherWorkspace(),
            launcherPrivacy = manager.loadLauncherPrivacy(),
            treeStabilityMemory = manager.loadTreeStabilityMemory(),
            setupReadiness = inspectSetupReadiness(),
            statusMessage = "کلیدها از RAM پاک شدند و خزانه قفل شد."
        )
    }

    fun wipeLocalVault() {
        viewModelScope.launch(Dispatchers.IO) {
            manager.wipeLocalVault()
            val resetCfg = manager.loadServerConfig().copy(onboardingCompleted = false)
            manager.saveServerConfig(resetCfg)
            _state.value = VaultUiState(
                lockState = VaultLockState.UNINITIALIZED,
                serverConfig = resetCfg,
                showInitialSetup = false,
                statusMessage = "خزانه محلی پاکسازی شد."
            )
        }
    }

    fun refreshAll() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshAllInternal()
        }
    }

    private fun refreshAllInternal() {
        if (!manager.isUnlocked) return
        _state.value = _state.value.copy(
            lockState = manager.getLockState(),
            moduleCounts = manager.getModuleCounts(),
            lastSync = manager.getLastSyncReport(),
            serverConfig = manager.loadServerConfig(),
            accountProfiles = manager.loadAccountProfiles(),
            dashboardConfig = manager.loadDashboardConfig(),
            messagesMeta = manager.loadMessagesMeta(),
            favoriteContactIds = manager.loadFavoriteContactIds(),
            speedDials = manager.loadSpeedDials(),
            messengerThreads = manager.getUnifiedMessengerThreads(),
            galleryAssets = manager.galleryCollector.listEncryptedGallery(),
            memoirEntries = manager.notesRepo.listMemoirEntries(),
            syncBoardDocs = manager.notesRepo.listSyncBoardDocuments(),
            driveFolders = manager.notesRepo.listDriveFolders(),
            calendarEvents = manager.calendarCollector.listEncryptedEvents(),
            contacts = manager.contactsCollector.listEncryptedContacts(),
            bookmarks = manager.bookmarkManager.listBookmarks(),
            callList = manager.callManager.listEncryptedCalls(),
            installedApps = manager.listInstalledUserApps()
        )
    }

    fun collectModule(module: SyncModule) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                val n = manager.collectModuleFromDevice(module)
                refreshAllInternal()
                val extra = if (module == SyncModule.GALLERY) {
                    " (کیفیت: ${manager.loadServerConfig().galleryQuality.titleFa})"
                } else ""
                _state.value = _state.value.copy(
                    busy = false,
                    statusMessage = "${module.titleFa}: $n مورد رمزنگاری و ذخیره شد$extra."
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    errorMessage = "خطا در خواندن ${module.titleFa}: ${e.message}"
                )
            }
        }
    }

    fun syncWithDrive() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                val report = manager.syncWithDrive()
                refreshAllInternal()
                recordTransfer("All 9 Modules", "SYNC", "DONE", "Pushed ${report.pushed} • Verified ${report.hashesVerified}")
                _state.value = _state.value.copy(
                    busy = false,
                    lastSync = report,
                    statusMessage = "سینک با Drive تکمیل شد (ارسال: ${report.pushed} • تیکه‌های گالری: ${report.chunksUploaded} • هش‌های تاییدشده: ${report.hashesVerified})"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    errorMessage = "خطا در سینک Drive: ${e.message}"
                )
            }
        }
    }

    fun setGalleryQuality(preset: GalleryQualityPreset) {
        manager.updateGalleryQuality(preset)
        _state.value = _state.value.copy(
            serverConfig = manager.loadServerConfig(),
            statusMessage = "کیفیت آپلود گالری روی «${preset.titleFa}» تنظیم شد."
        )
    }

    fun toggleFirewallAppBypass(pkg: String) {
        val cfg = manager.loadServerConfig()
        val next = cfg.firewallBypassPackages.toMutableSet()
        if (!next.add(pkg)) next.remove(pkg)
        val updated = cfg.copy(firewallBypassPackages = next)
        manager.saveServerConfig(updated)
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(
                serverConfig = updated,
                installedApps = manager.listInstalledUserApps(),
                statusMessage = "لیست استثنای فایروال به‌روزرسانی شد (برای اعمال، فایروال را ری‌استارت کنید)."
            )
        }
    }

    fun writeExportToUri(uri: Uri, kind: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val text = when (kind) {
                    "vcf" -> manager.exportContactsVCard()
                    "ics" -> manager.exportCalendarIcs()
                    "bootstrap" -> manager.exportEncryptedBootstrapJson()
                    else -> ""
                }
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                }
                _state.value = _state.value.copy(
                    statusMessage = when (kind) {
                        "vcf" -> "مخاطبین با فرمت استاندارد vCard (.vcf) خروجی گرفته شد."
                        "ics" -> "تقویم با فرمت استاندارد iCalendar (.ics) خروجی گرفته شد."
                        else -> "بسته Bootstrap رمزنگاری‌شده (.zkcal.json) برای همسان‌سازی با وب ذخیره شد."
                    }
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = "خطا در خروجی فایل: ${e.message}")
            }
        }
    }

    fun startModelConversation(
        modelId: String,
        title: String = modelId,
        systemPrompt: String = "",
        firstPrompt: String = "",
        attachment: PendingChatAttachment? = null
    ) {
        // Reuse an existing conversation with the same model title if no firstPrompt is given
        val existing = _state.value.messengerThreads
            .filterIsInstance<ir.jklqw.vaultsync.core.model.MessengerThreadItem.AiThread>()
            .firstOrNull { it.thread.model.equals(modelId, ignoreCase = true) && it.thread.title.equals(title, ignoreCase = true) }
        if (existing != null && firstPrompt.isBlank() && attachment == null) {
            _state.value = _state.value.copy(activeThreadKey = existing.threadKey)
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(aiThinking = firstPrompt.isNotBlank() || attachment != null, errorMessage = null)
            try {
                val deviceId = manager.getOrCreateDeviceId()
                val created = manager.aiChatManager.createThread(
                    title = title.ifBlank { modelId },
                    model = modelId,
                    systemPrompt = systemPrompt,
                    deviceId = deviceId
                )
                _state.value = _state.value.copy(activeThreadKey = "ai:${created.id}")
                refreshAllInternal()

                if (firstPrompt.isNotBlank() || attachment != null) {
                    manager.aiChatManager.sendMessage(created.id, firstPrompt, deviceId, attachment)
                    refreshAllInternal()
                }
                _state.value = _state.value.copy(aiThinking = false)
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    aiThinking = false,
                    errorMessage = "Message error: ${e.message}"
                )
            }
        }
    }

    fun startNewAiChat(title: String, systemPrompt: String, firstPrompt: String) {
        val cfg = manager.loadServerConfig()
        val model = cfg.aiModelName.ifBlank { "gemini-2.5-flash" }
        startModelConversation(
            modelId = model,
            title = title.ifBlank { model },
            systemPrompt = systemPrompt,
            firstPrompt = firstPrompt
        )
    }

    fun sendAiMessage(threadId: String, text: String, attachment: PendingChatAttachment? = null) {
        if (text.isBlank() && attachment == null) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(aiThinking = true, errorMessage = null)
            try {
                manager.aiChatManager.sendMessage(threadId, text, manager.getOrCreateDeviceId(), attachment)
                refreshAllInternal()
                _state.value = _state.value.copy(aiThinking = false)
            } catch (e: Exception) {
                refreshAllInternal()
                _state.value = _state.value.copy(
                    aiThinking = false,
                    errorMessage = "Error: ${e.message}"
                )
            }
        }
    }

    fun deleteAiThread(threadId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            manager.aiChatManager.deleteThread(threadId, manager.getOrCreateDeviceId())
            _state.value = _state.value.copy(activeThreadKey = null)
            refreshAllInternal()
        }
    }

    fun sendSms(
        address: String,
        body: String,
        encryptOnWire: Boolean,
        peerSecret: String,
        attachment: PendingChatAttachment? = null,
        subscriptionId: Int? = null
    ) {
        if (body.isBlank() && attachment == null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                manager.smsManager.sendSms(
                    destination = address,
                    plaintextMessage = body,
                    encryptOnWire = encryptOnWire,
                    peerSharedSecret = peerSecret,
                    deviceId = manager.getOrCreateDeviceId(),
                    attachment = attachment,
                    subscriptionId = subscriptionId
                )
                refreshAllInternal()
                _state.value = _state.value.copy(
                    activeThreadKey = "sms:${address.trim()}"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = "Failed to send: ${e.message}")
            }
        }
    }

    fun createAttachmentFromUri(uri: Uri, type: String): PendingChatAttachment? {
        return try {
            val ctx = getApplication<Application>()
            val cr = ctx.contentResolver
            var displayName = when (type) {
                "image" -> "photo_${System.currentTimeMillis()}.jpg"
                "voice" -> "voice_${System.currentTimeMillis()}.m4a"
                else -> "file_${System.currentTimeMillis()}"
            }
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) displayName = name
                }
            }
            val dir = File(ctx.filesDir, "chat_media").apply { mkdirs() }
            val safeExt = displayName.substringAfterLast('.', "").take(8).takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
            val dest = File(dir, "att_${UUID.randomUUID()}$safeExt")
            cr.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            } ?: return null

            val previewB64 = if (type == "image") {
                encodeImagePreviewBase64(dest)
            } else null

            PendingChatAttachment(
                type = type,
                localPath = dest.absolutePath,
                label = displayName,
                previewBase64 = previewB64
            )
        } catch (_: Exception) {
            null
        }
    }

    fun createBitmapAttachment(bitmap: Bitmap): PendingChatAttachment? {
        return try {
            val ctx = getApplication<Application>()
            val dir = File(ctx.filesDir, "chat_media").apply { mkdirs() }
            val dest = File(dir, "cam_${UUID.randomUUID()}.jpg")
            dest.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            PendingChatAttachment(
                type = "image",
                localPath = dest.absolutePath,
                label = "Camera photo",
                previewBase64 = encodeImagePreviewBase64(dest)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeImagePreviewBase64(file: File): String? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 480) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 72, out)
            bmp.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun addMemoir(title: String, body: String, mood: String) {
        viewModelScope.launch(Dispatchers.IO) {
            manager.notesRepo.saveMemoirEntry(
                title = title,
                body = body,
                mood = mood,
                deviceId = manager.getOrCreateDeviceId()
            )
            refreshAllInternal()
            _state.value = _state.value.copy(statusMessage = "خاطره با کلید MEMOIR رمزنگاری شد.")
        }
    }

    fun addSyncBoardDoc(title: String, type: SyncBoardDocType, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            manager.notesRepo.saveSyncBoardDocument(
                title = title,
                type = type,
                content = content,
                deviceId = manager.getOrCreateDeviceId()
            )
            refreshAllInternal()
            _state.value = _state.value.copy(statusMessage = "سند ${type.label} رمزنگاری و ذخیره شد.")
        }
    }


    // --- Drive File Manager Operations (Phase 4) ---

    private fun recordTransfer(title: String, direction: String, status: String, detail: String) {
        val rec = DriveTransferRecord(
            id = "tr_${UUID.randomUUID().toString().take(8)}",
            title = title,
            direction = direction,
            status = status,
            detail = detail,
            timestampMs = System.currentTimeMillis()
        )
        val next = (listOf(rec) + _state.value.recentTransfers).take(30)
        _state.value = _state.value.copy(recentTransfers = next)
    }

    fun setCurrentDrivePath(path: String) {
        _state.value = _state.value.copy(currentDrivePath = DriveFileManagerLogic.normalizePath(path))
    }

    fun createDriveFolder(name: String, parentPath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val created = manager.notesRepo.createDriveFolder(
                    name = name,
                    parentPath = parentPath,
                    deviceId = manager.getOrCreateDeviceId()
                )
                refreshAllInternal()
                _state.value = _state.value.copy(statusMessage = "Folder «${created.name}» created.")
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = e.message)
            }
        }
    }

    fun createQuickDriveFile(title: String, content: String, folderPath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val type = if (title.lowercase().endsWith(".csv")) SyncBoardDocType.SHEET
            else if (title.lowercase().endsWith(".md")) SyncBoardDocType.MARKDOWN
            else SyncBoardDocType.DOC
            val doc = manager.notesRepo.saveSyncBoardDocument(
                title = title,
                type = type,
                content = content,
                deviceId = manager.getOrCreateDeviceId(),
                folderPath = folderPath
            )
            refreshAllInternal()
            recordTransfer(doc.title, "UPLOAD", "DONE", "Encrypted in $folderPath")
            _state.value = _state.value.copy(statusMessage = "Encrypted «${doc.title}» in $folderPath")
        }
    }

    fun renameDriveFile(docId: String, newTitle: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (manager.notesRepo.renameSyncBoardDocument(docId, newTitle, manager.getOrCreateDeviceId())) {
                refreshAllInternal()
                _state.value = _state.value.copy(statusMessage = "Renamed to «$newTitle».")
            }
        }
    }

    fun moveDriveFiles(docIds: List<String>, targetFolder: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val devId = manager.getOrCreateDeviceId()
            var moved = 0
            docIds.forEach { id ->
                if (manager.notesRepo.moveSyncBoardDocument(id, targetFolder, devId)) moved++
            }
            refreshAllInternal()
            _state.value = _state.value.copy(statusMessage = "Moved $moved item(s) to $targetFolder.")
        }
    }

    fun deleteDriveItems(ids: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val devId = manager.getOrCreateDeviceId()
            var deleted = 0
            ids.forEach { id ->
                if (manager.notesRepo.softDeleteSyncBoardItem(id, devId)) deleted++
            }
            refreshAllInternal()
            _state.value = _state.value.copy(statusMessage = "Deleted $deleted item(s) (tombstone synced).")
        }
    }

    fun exportDriveDocToUri(uri: Uri, docId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val decoded = manager.notesRepo.decodeDocumentBytes(docId)
                    ?: throw IllegalStateException("File not found in vault.")
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(decoded.second)
                }
                recordTransfer(decoded.first, "EXPORT", "DONE", "${decoded.second.size} bytes decrypted")
                _state.value = _state.value.copy(statusMessage = "Decrypted & exported «${decoded.first}».")
            } catch (e: Exception) {
                recordTransfer(docId, "EXPORT", "FAILED", e.message ?: "Export error")
                _state.value = _state.value.copy(errorMessage = "Export error: ${e.message}")
            }
        }
    }

    fun importLocalFileToVault(file: java.io.File, targetFolder: String = "/") {
        if (!manager.isUnlocked) {
            _state.value = _state.value.copy(errorMessage = "Unlock VaultSync to encrypt files.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = file.readBytes()
                val name = file.name.ifBlank { "file.bin" }
                val ext = file.extension.lowercase()
                val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    ?: "application/octet-stream"
                val isText = mime.startsWith("text/") || ext in setOf("md", "txt", "csv", "json", "xml")
                val body = if (isText) {
                    String(bytes, Charsets.UTF_8)
                } else {
                    "base64:" + ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto.toBase64(bytes)
                }
                val docType = when {
                    ext == "md" || ext == "markdown" -> SyncBoardDocType.MARKDOWN
                    ext == "csv" || ext == "xlsx" -> SyncBoardDocType.SHEET
                    isText -> SyncBoardDocType.DOC
                    else -> SyncBoardDocType.IMPORTED_FILE
                }
                manager.notesRepo.saveSyncBoardDocument(
                    title = name,
                    type = docType,
                    content = body,
                    mimeType = mime,
                    sourceAppHint = "MyFiles",
                    deviceId = manager.getOrCreateDeviceId(),
                    folderPath = DriveFileManagerLogic.normalizePath(targetFolder),
                    sizeBytes = bytes.size.toLong()
                )
                recordTransfer(name, "UPLOAD", "DONE", "Encrypted from phone storage")
                refreshAllInternal()
                _state.value = _state.value.copy(statusMessage = "Encrypted «$name» into Vault Drive.")
            }.onFailure { err ->
                _state.value = _state.value.copy(errorMessage = "Encrypt failed: ${err.message}")
            }
        }
    }

    fun importExternalFile(uri: Uri, folderPath: String = "/") {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(busy = true, errorMessage = null)
            try {
                val doc = manager.notesRepo.importExternalDocument(uri, manager.getOrCreateDeviceId(), folderPath)
                recordTransfer(doc.title, "UPLOAD", "DONE", "Encrypted to $folderPath")
                refreshAllInternal()
                _state.value = _state.value.copy(
                    busy = false,
                    statusMessage = "فایل «${doc.title}» ایمپورت و رمزنگاری شد."
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false, errorMessage = e.message)
            }
        }
    }

    fun addBookmark(title: String, url: String, tagsRaw: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            manager.bookmarkManager.addBookmark(title, url, tags, manager.getOrCreateDeviceId())
            refreshAllInternal()
            _state.value = _state.value.copy(statusMessage = "بوکمارک رمزنگاری شد.")
        }
    }


    // --- Phone Favorites & Cross-Module SMS Jump (Phase 6) ---

    fun addEncryptedContact(name: String, phone: String, email: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = manager.contactsCollector.addLocalContact(
                displayName = name,
                phone = phone,
                email = email,
                deviceId = manager.getOrCreateDeviceId()
            )
            refreshAllInternal()
            _state.value = _state.value.copy(statusMessage = "Saved encrypted contact «${saved.displayName}».")
        }
    }

    fun setSpeedDial(digit: String, number: String) {
        val next = _state.value.speedDials.toMutableMap()
        val clean = number.trim()
        if (clean.isEmpty()) next.remove(digit) else next[digit] = clean
        manager.saveSpeedDials(next)
        _state.value = _state.value.copy(
            speedDials = next,
            statusMessage = if (clean.isEmpty()) "Cleared Speed Dial #$digit" else "Speed Dial #$digit set to $clean"
        )
    }

    fun toggleFavoriteContact(contactId: String) {
        val cur = _state.value.favoriteContactIds
        val next = if (contactId in cur) cur - contactId else cur + contactId
        manager.saveFavoriteContactIds(next)
        _state.value = _state.value.copy(favoriteContactIds = next)
    }

    fun jumpToSmsFromPhone(phoneNumber: String) {
        val clean = phoneNumber.trim()
        if (clean.isEmpty()) return
        _state.value = _state.value.copy(
            navState = _state.value.navState.selectMessagesTab(MessagesSubTab.ALL),
            activeThreadKey = "sms:$clean"
        )
    }

    fun placeCall(number: String) {
        try {
            manager.callManager.placeCall(number)
        } catch (e: Exception) {
            _state.value = _state.value.copy(errorMessage = "خطا در برقراری تماس: ${e.message}")
        }
    }

    fun saveServerConfig(cfg: AllowedServerConfig) {
        manager.saveServerConfig(cfg)
        _state.value = _state.value.copy(
            serverConfig = cfg,
            accountProfiles = manager.loadAccountProfiles(),
            statusMessage = "تنظیمات سرور، گالری، AI و فایروال ذخیره شد."
        )
    }
}
