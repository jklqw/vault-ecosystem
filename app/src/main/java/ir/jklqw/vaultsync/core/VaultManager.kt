package ir.jklqw.vaultsync.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import ir.jklqw.vaultsync.core.crypto.BiometricPasskeyStore
import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.crypto.VaultCryptoRegistry
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.integration.EcosystemIntegrationRegistry
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.core.model.InstalledAppRule
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.model.SyncReport
import ir.jklqw.vaultsync.core.network.AccountProfileLogic
import ir.jklqw.vaultsync.core.network.AccountProfileStore
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.core.network.VaultAccountProfile
import ir.jklqw.vaultsync.core.network.DriveTransport
import ir.jklqw.vaultsync.core.network.LocalMockDriveTransport
import ir.jklqw.vaultsync.core.network.ServerConfigStore
import ir.jklqw.vaultsync.core.model.OverviewDashboardConfig
import ir.jklqw.vaultsync.core.model.MessagesMetaState
import ir.jklqw.vaultsync.core.storage.DashboardPrefsStore
import ir.jklqw.vaultsync.core.storage.MessagesMetaStore
import ir.jklqw.vaultsync.core.launcher.InstalledAppsRepository
import ir.jklqw.vaultsync.core.launcher.LauncherBackupBundle
import ir.jklqw.vaultsync.core.launcher.LauncherBackupCodec
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherWorkspaceConfig
import ir.jklqw.vaultsync.core.launcher.HuffmanTreeStabilityStore
import ir.jklqw.vaultsync.core.launcher.StableTreeMemory
import ir.jklqw.vaultsync.core.storage.LauncherPrivacyStore
import ir.jklqw.vaultsync.core.storage.LauncherWorkspaceStore
import ir.jklqw.vaultsync.core.storage.PhonePrefsStore
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import ir.jklqw.vaultsync.core.storage.VaultBootstrapCodec
import ir.jklqw.vaultsync.core.sync.DriveSyncEngine
import ir.jklqw.vaultsync.core.sync.SyncWorker
import ir.jklqw.vaultsync.modules.ai.AiChatVaultManager
import ir.jklqw.vaultsync.modules.ai.AiGatewayClient
import ir.jklqw.vaultsync.modules.ai.LocalMockAiGatewayClient
import ir.jklqw.vaultsync.modules.ai.PinnedHttpsAiGatewayClient
import ir.jklqw.vaultsync.modules.bookmarks.BookmarkManager
import ir.jklqw.vaultsync.modules.calendar.CalendarSyncCollector
import ir.jklqw.vaultsync.modules.calendar.ICalCodec
import ir.jklqw.vaultsync.modules.calls.CallVaultManager
import ir.jklqw.vaultsync.modules.contacts.ContactsSyncCollector
import ir.jklqw.vaultsync.modules.contacts.VCardCodec
import ir.jklqw.vaultsync.modules.gallery.GallerySyncCollector
import ir.jklqw.vaultsync.modules.notes.NotesAndSyncBoardRepo
import ir.jklqw.vaultsync.modules.sms.SmsVaultManager
import org.json.JSONObject
import java.util.UUID

enum class VaultLockState {
    UNINITIALIZED,
    LOCKED,
    UNLOCKED
}

class VaultManager(private val context: Context) {

    val crypto: VaultCryptoEngine = VaultCryptoRegistry.createEngine()
    val db = EncryptedVaultDb(context)
    val serverConfigStore = ServerConfigStore(context)
    val accountProfileStore = AccountProfileStore(context)
    val dashboardPrefsStore = DashboardPrefsStore(context)
    val messagesMetaStore = MessagesMetaStore(context)
    val phonePrefsStore = PhonePrefsStore(context)
    val launcherWorkspaceStore = LauncherWorkspaceStore(context)
    val launcherPrivacyStore = LauncherPrivacyStore(context)
    val huffmanStabilityStore = HuffmanTreeStabilityStore(context)
    val biometricPasskeyStore = BiometricPasskeyStore(context)
    val installedAppsRepo = InstalledAppsRepository(context)

    private val localMockTransport = LocalMockDriveTransport(context)
    private val pinnedHttpsTransport: DriveTransport = EcosystemIntegrationRegistry.createRemoteDriveTransport { serverConfigStore.load() }

    private val localMockAiClient = LocalMockAiGatewayClient()
    private val pinnedHttpsAiClient = PinnedHttpsAiGatewayClient { serverConfigStore.load() }

    val galleryCollector = GallerySyncCollector(context, crypto, db)
    val calendarCollector = CalendarSyncCollector(context, crypto, db)
    val contactsCollector = ContactsSyncCollector(context, crypto, db)
    val smsManager = SmsVaultManager(context, crypto, db)
    val aiChatManager = AiChatVaultManager(crypto, db) { activeAiGateway() }
    val callManager = CallVaultManager(context, crypto, db)
    val bookmarkManager = BookmarkManager(crypto, db)
    val notesRepo = NotesAndSyncBoardRepo(context, crypto, db)

    private val syncEngine = DriveSyncEngine(crypto, db) { activeDriveTransport() }

    @Volatile
    private var vaultId: String? = null

    @Volatile
    private var lastActivityMs: Long = System.currentTimeMillis()

    val isUnlocked: Boolean
        get() = crypto.isUnlocked

    fun touchActivity() {
        lastActivityMs = System.currentTimeMillis()
    }

    fun checkAutoLockTimeout(): Boolean {
        if (!isUnlocked) return false
        val cfg = serverConfigStore.load()
        if (cfg.lockOnlyOnScreenOff) return false
        val mins = cfg.autoLockMinutes
        if (mins <= 0) return false
        val elapsedMs = System.currentTimeMillis() - lastActivityMs
        if (elapsedMs >= mins * 60_000L) {
            lock()
            return true
        }
        return false
    }

    fun activeDriveTransport(): DriveTransport {
        val cfg = serverConfigStore.load()
        return if (cfg.useLocalMockDrive) localMockTransport else pinnedHttpsTransport
    }

    fun activeAiGateway(): AiGatewayClient {
        val cfg = serverConfigStore.load()
        return if (cfg.useLocalMockAi) localMockAiClient else pinnedHttpsAiClient
    }

    fun getLockState(): VaultLockState {
        val salt = db.getMeta(META_SALT)
        if (salt.isNullOrBlank()) return VaultLockState.UNINITIALIZED
        return if (crypto.isUnlocked) VaultLockState.UNLOCKED else VaultLockState.LOCKED
    }

    fun getOrCreateDeviceId(): String {
        val existing = db.getMeta(META_DEVICE_ID)
        if (!existing.isNullOrBlank()) return existing
        val created = "android_${UUID.randomUUID().toString().take(8)}"
        db.setMeta(META_DEVICE_ID, created)
        return created
    }

    fun initializeVault(passphrase: String) {
        require(passphrase.trim().length >= 6) { "رمز عبور اصلی باید حداقل ۶ کاراکتر باشد." }
        val salt = crypto.randomBytes(32)
        val newVaultId = "vault_${UUID.randomUUID()}"
        crypto.unlockWithPassphrase(passphrase, salt)
        val verifier = crypto.createVerifierEnvelope(newVaultId)

        db.setMeta(META_SALT, ZeroKnowledgeCrypto.toBase64(salt))
        db.setMeta(META_VERIFIER, verifier.toJson().toString())
        db.setMeta(META_VAULT_ID, newVaultId)
        getOrCreateDeviceId()
        vaultId = newVaultId
        if (serverConfigStore.load().biometricPasskeyEnabled) {
            biometricPasskeyStore.savePassphrase(passphrase)
            biometricPasskeyStore.saveAuthBoundPassphrase(passphrase)
        }
        touchActivity()
        SyncWorker.scheduleAutoSyncOnConnect(context)
    }

    fun unlock(passphrase: String) {
        val saltB64 = db.getMeta(META_SALT)
            ?: throw IllegalStateException("هنوز هیچ Vault ساخته نشده است.")
        val verifierRaw = db.getMeta(META_VERIFIER)
            ?: throw IllegalStateException("اطلاعات Verifier یافت نشد.")

        crypto.unlockWithPassphrase(passphrase, ZeroKnowledgeCrypto.fromBase64(saltB64))
        try {
            val env = EncryptedEnvelope.fromJson(JSONObject(verifierRaw))
            vaultId = crypto.verifyPassphraseEnvelope(env)
            getOrCreateDeviceId()
            if (serverConfigStore.load().biometricPasskeyEnabled) {
                biometricPasskeyStore.savePassphrase(passphrase)
                biometricPasskeyStore.saveAuthBoundPassphrase(passphrase)
            }
            touchActivity()
            SyncWorker.scheduleAutoSyncOnConnect(context)
        } catch (_: Exception) {
            crypto.lock()
            throw SecurityException("رمز عبور اشتباه است.")
        }
    }

    /**
     * Fetches Drive's `/api/v1/vault/server-public-key` & `/api/v1/vault/bootstrap`:
     * - If remote bootstrap exists, unlocks the shared v2 Hybrid PQC vault (passphrase or recovery key).
     * - Otherwise creates a v2 bootstrap bundle and uploads it via PUT `/api/v1/vault/bootstrap`.
     */
    fun syncOrCreateRemoteBootstrap(passphrase: String, recoveryKey: String? = null): String? {
        val transport = activeDriveTransport()
        val cfg = serverConfigStore.load()
        transport.fetchServerPublicKeyJson()?.let { pkJson ->
            val parsed = ir.jklqw.vaultsync.core.crypto.ServerSignatureVerifier.parseServerPublicKeyJson(pkJson)
            if (parsed != null) {
                serverConfigStore.save(cfg.copy(serverSignPublicKeyJson = pkJson, serverKeyKid = parsed.kid))
            }
        }
        val pqcEngine = crypto as? ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine
            ?: throw IllegalStateException("Remote v2 bootstrap requires HybridPqCryptoEngine.")

        val remote = transport.getVaultBootstrap()
        if (remote != null) {
            val bootJson = JSONObject(remote.first)
            if (!recoveryKey.isNullOrBlank()) {
                pqcEngine.unlockWithBootstrapRecoveryKey(recoveryKey, bootJson)
            } else {
                pqcEngine.unlockWithBootstrapPassphrase(passphrase, bootJson)
            }
            vaultId = pqcEngine.currentVaultId
            db.setMeta(META_VAULT_ID, vaultId.orEmpty())
            getOrCreateDeviceId()
            return null
        }

        val newVaultId = vaultId ?: db.getMeta(META_VAULT_ID) ?: "vault_${UUID.randomUUID()}"
        val (bootJson, formattedRecovery) = pqcEngine.createBootstrapJson(newVaultId, passphrase)
        transport.putVaultBootstrap(bootJson.toString())
        vaultId = newVaultId
        db.setMeta(META_VAULT_ID, newVaultId)
        getOrCreateDeviceId()
        return formattedRecovery
    }

    fun lock() {
        crypto.lock()
    }

    fun wipeLocalVault() {
        crypto.lock()
        biometricPasskeyStore.clear()
        db.clearAll()
        vaultId = null
    }

    fun getModuleCounts(): Map<SyncModule, Int> {
        val raw = db.countByNamespace()
        return SyncModule.entries.associateWith { raw[it.namespace] ?: 0 }
    }

    fun getUnifiedMessengerThreads(): List<MessengerThreadItem> {
        if (!isUnlocked) return emptyList()

        val contactsByDigits = contactsCollector.listEncryptedContacts()
            .flatMap { c -> c.phones.map { p -> p.filter(Char::isDigit).takeLast(10) to c.displayName } }
            .filter { it.first.isNotEmpty() }
            .toMap()

        val smsByAddress = smsManager.listEncryptedSms()
            .groupBy { it.address.ifBlank { "ناشناس" } }
            .map { (addr, msgs) ->
                val chrono = msgs.sortedBy { it.timestampMs }
                val key = addr.filter(Char::isDigit).takeLast(10)
                val resolvedName = if (key.isNotEmpty()) contactsByDigits[key] ?: addr else addr
                MessengerThreadItem.SmsThread(
                    address = addr,
                    displayTitle = resolvedName,
                    messages = chrono,
                    hasWireEncrypted = chrono.any { it.isWireEncrypted },
                    lastTimestampMs = chrono.lastOrNull()?.timestampMs ?: 0L
                )
            }

        val aiThreads = aiChatManager.listThreads().map { MessengerThreadItem.AiThread(it) }
        return (smsByAddress + aiThreads).sortedByDescending { it.lastTimestampMs }
    }

    fun collectModuleFromDevice(module: SyncModule): Int {
        val deviceId = getOrCreateDeviceId()
        val cfg = serverConfigStore.load()
        val collected = when (module) {
            SyncModule.GALLERY -> galleryCollector.collectAndEncrypt(
                deviceId = deviceId,
                quality = cfg.galleryQuality,
                stripExif = cfg.stripGalleryExif
            )
            SyncModule.CALENDAR -> calendarCollector.collectAndEncrypt(deviceId)
            SyncModule.CONTACTS -> contactsCollector.collectAndEncrypt(deviceId)
            SyncModule.SMS -> smsManager.collectDeviceSms(deviceId)
            SyncModule.AI_CHAT -> aiChatManager.listThreads().size
            SyncModule.CALLS -> callManager.collectCallLogs(deviceId)
            SyncModule.BOOKMARKS -> bookmarkManager.listBookmarks().size
            SyncModule.MEMOIR -> notesRepo.listMemoirEntries().size
            SyncModule.SYNCBOARD -> notesRepo.listSyncBoardDocuments().size
        }
        SyncWorker.enqueueImmediateWhenOnline(context)
        return collected
    }

    fun syncWithDrive(modules: List<SyncModule> = SyncModule.entries): SyncReport {
        val vid = vaultId ?: db.getMeta(META_VAULT_ID)
            ?: throw IllegalStateException("Vault is not initialized.")
        val report = syncEngine.syncAllModules(vid, modules)
        db.setMeta(
            META_LAST_SYNC,
            JSONObject()
                .put("pushed", report.pushed)
                .put("pulled", report.pulled)
                .put("chunksUploaded", report.chunksUploaded)
                .put("conflictsResolved", report.conflictsResolved)
                .put("hashesVerified", report.hashesVerified)
                .put("syncedAt", report.syncedAt)
                .put("modulesSynced", report.modulesSynced)
                .put("remoteBlobCount", report.remoteBlobCount)
                .toString()
        )
        return report
    }

    fun getLastSyncReport(): SyncReport? {
        val raw = db.getMeta(META_LAST_SYNC) ?: return null
        return try {
            val o = JSONObject(raw)
            SyncReport(
                pushed = o.getInt("pushed"),
                pulled = o.getInt("pulled"),
                chunksUploaded = o.optInt("chunksUploaded", 0),
                conflictsResolved = o.getInt("conflictsResolved"),
                hashesVerified = o.optInt("hashesVerified", 0),
                syncedAt = o.getString("syncedAt"),
                modulesSynced = o.optInt("modulesSynced", SyncModule.entries.size),
                remoteBlobCount = o.optInt("remoteBlobCount", 0)
            )
        } catch (_: Exception) {
            null
        }
    }

    // --- Open-source standard exports (.vcf, .ics, .zkcal.json bootstrap) ---

    fun exportContactsVCard(): String = VCardCodec.exportToVCard(contactsCollector.listEncryptedContacts())

    fun exportCalendarIcs(): String = ICalCodec.exportToIcs(calendarCollector.listEncryptedEvents())

    fun exportEncryptedBootstrapJson(): String {
        val vid = vaultId ?: db.getMeta(META_VAULT_ID) ?: throw IllegalStateException("Missing vaultId")
        val salt = db.getMeta(META_SALT) ?: throw IllegalStateException("Missing salt")
        val verifierRaw = db.getMeta(META_VERIFIER) ?: throw IllegalStateException("Missing verifier")
        val verifier = EncryptedEnvelope.fromJson(JSONObject(verifierRaw))
        return VaultBootstrapCodec.exportEncryptedBundle(
            vaultId = vid,
            saltBase64 = salt,
            kdfAlgorithm = crypto.kdf.algorithm,
            kdfIterations = crypto.kdf.iterations,
            verifier = verifier,
            envelopes = db.getAllEnvelopes()
        )
    }

    fun importEncryptedBootstrapJson(jsonText: String, passphrase: String): Int {
        val trimmed = jsonText.trim()
        val pqcEngine = crypto as? ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine
        val rootObj = JSONObject(trimmed)
        if (pqcEngine != null && rootObj.optInt("schemaVersion", 0) == 2 && rootObj.has("wrappedKeyBundle")) {
            pqcEngine.unlockWithBootstrapPassphrase(passphrase, rootObj)
            vaultId = pqcEngine.currentVaultId
            db.setMeta(META_VAULT_ID, vaultId.orEmpty())
            getOrCreateDeviceId()
            return 0
        }
        val imported = VaultBootstrapCodec.parseAndVerifyBundle(jsonText, passphrase, crypto)
        db.clearAll()
        db.setMeta(META_VAULT_ID, imported.vaultId)
        db.setMeta(META_SALT, imported.saltBase64)
        db.setMeta(META_VERIFIER, imported.verifier.toJson().toString())
        imported.envelopes.forEach { db.putEnvelope(it) }
        unlock(passphrase)
        restoreLauncherLayoutFromEncryptedVault()
        return imported.envelopes.size
    }

    // --- NetGuard-style Installed App List for Per-App Firewall Rules ---

    fun listInstalledUserApps(): List<InstalledAppRule> {
        val pm = context.packageManager
        val bypass = serverConfigStore.load().firewallBypassPackages
        return try {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { app ->
                    app.packageName != context.packageName &&
                        (app.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                }
                .map { app ->
                    InstalledAppRule(
                        packageName = app.packageName,
                        label = pm.getApplicationLabel(app).toString(),
                        bypassFirewall = app.packageName in bypass
                    )
                }
                .sortedBy { it.label.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun updateGalleryQuality(preset: GalleryQualityPreset) {
        val cfg = serverConfigStore.load()
        serverConfigStore.save(cfg.copy(galleryQuality = preset))
    }

    fun loadServerConfig(): AllowedServerConfig = serverConfigStore.load()
    fun saveServerConfig(cfg: AllowedServerConfig) {
        serverConfigStore.save(cfg)
        val updatedProfiles = AccountProfileLogic.syncActiveWithServerConfig(
            accountProfileStore.load(cfg),
            cfg
        )
        accountProfileStore.save(updatedProfiles)
    }

    fun loadAccountProfiles(): List<VaultAccountProfile> = accountProfileStore.load(loadServerConfig())
    fun saveAccountProfiles(profiles: List<VaultAccountProfile>) = accountProfileStore.save(profiles)

    fun loadDashboardConfig(): OverviewDashboardConfig = dashboardPrefsStore.load()
    fun saveDashboardConfig(cfg: OverviewDashboardConfig) {
        dashboardPrefsStore.save(cfg)
        persistEncryptedLauncherBackupIfUnlocked()
    }

    fun loadMessagesMeta(): MessagesMetaState = messagesMetaStore.load()
    fun saveMessagesMeta(meta: MessagesMetaState) = messagesMetaStore.save(meta)

    fun loadFavoriteContactIds(): Set<String> = phonePrefsStore.loadFavoriteIds()
    fun saveFavoriteContactIds(ids: Set<String>) = phonePrefsStore.saveFavoriteIds(ids)

    fun loadSpeedDials(): Map<String, String> = phonePrefsStore.loadSpeedDials()
    fun saveSpeedDials(map: Map<String, String>) = phonePrefsStore.saveSpeedDials(map)

    fun loadLauncherWorkspace(): LauncherWorkspaceConfig = launcherWorkspaceStore.load()
    fun saveLauncherWorkspace(cfg: LauncherWorkspaceConfig) {
        launcherWorkspaceStore.save(cfg)
        persistEncryptedLauncherBackupIfUnlocked()
    }

    fun loadLauncherPrivacy(): LauncherPrivacyConfig = launcherPrivacyStore.load()
    fun loadTreeStabilityMemory(): StableTreeMemory = huffmanStabilityStore.load()
    fun saveTreeStabilityMemory(mem: StableTreeMemory) = huffmanStabilityStore.save(mem)
    fun saveLauncherPrivacy(cfg: LauncherPrivacyConfig) {
        launcherPrivacyStore.save(cfg)
        persistEncryptedLauncherBackupIfUnlocked()
    }

    fun persistEncryptedLauncherBackupIfUnlocked() {
        if (!crypto.isUnlocked) return
        runCatching {
            val now = java.time.Instant.now().toString()
            val sc = loadServerConfig()
            val payload = LauncherBackupCodec.encode(
                LauncherBackupBundle(
                    dashboard = loadDashboardConfig(),
                    workspace = loadLauncherWorkspace(),
                    privacy = loadLauncherPrivacy(),
                    speedDials = loadSpeedDials(),
                    iconShape = sc.iconShape,
                    dockMode = sc.dockMode,
                    wallpaperScrimAlpha = sc.wallpaperScrimAlpha,
                    accentPreset = sc.accentPreset,
                    nowBarEnabled = sc.nowBarEnabled,
                    edgePanelEnabled = sc.edgePanelEnabled,
                    appPromotionAlgorithm = sc.appPromotionAlgorithm
                )
            )
                .put("createdAt", now)
                .put("updatedAt", now)
                .put("deletedAt", JSONObject.NULL)
                .put("rev", 1)
                .put("deviceId", getOrCreateDeviceId())
            val env = crypto.encryptJsonEnvelope(
                domain = SyncModule.SYNCBOARD.domain,
                namespace = SyncModule.SYNCBOARD.namespace,
                id = LauncherBackupCodec.VAULT_RECORD_ID,
                payload = payload,
                updatedAt = now
            )
            db.putEnvelope(env)
        }
    }

    fun restoreLauncherLayoutFromEncryptedVault(): Boolean {
        if (!crypto.isUnlocked) return false
        val env = db.getEnvelope(SyncModule.SYNCBOARD.namespace, LauncherBackupCodec.VAULT_RECORD_ID) ?: return false
        return try {
            val obj = crypto.decryptJsonEnvelope(SyncModule.SYNCBOARD.domain, env)
            val bundle = LauncherBackupCodec.decode(obj) ?: return false
            dashboardPrefsStore.save(bundle.dashboard)
            launcherWorkspaceStore.save(bundle.workspace)
            launcherPrivacyStore.save(bundle.privacy)
            phonePrefsStore.saveSpeedDials(bundle.speedDials)
            val curCfg = loadServerConfig()
            serverConfigStore.save(
                curCfg.copy(
                    iconShape = bundle.iconShape,
                    dockMode = bundle.dockMode,
                    wallpaperScrimAlpha = bundle.wallpaperScrimAlpha,
                    accentPreset = bundle.accentPreset,
                    nowBarEnabled = bundle.nowBarEnabled,
                    edgePanelEnabled = bundle.edgePanelEnabled,
                    appPromotionAlgorithm = bundle.appPromotionAlgorithm
                )
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val META_SALT = "vault_salt_b64"
        private const val META_VERIFIER = "vault_verifier_env"
        private const val META_VAULT_ID = "vault_id"
        private const val META_DEVICE_ID = "device_id"
        private const val META_LAST_SYNC = "last_sync_report"
    }
}
