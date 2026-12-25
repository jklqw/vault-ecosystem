package ir.jklqw.vaultsync

import android.app.Application
import ir.jklqw.vaultsync.core.VaultManager

class VaultSyncApp : Application() {
    lateinit var vaultManager: VaultManager
        private set

    override fun onCreate() {
        super.onCreate()
        // Zero network calls, zero third-party SDK initialization on startup.
        vaultManager = VaultManager(this)
    }
}
