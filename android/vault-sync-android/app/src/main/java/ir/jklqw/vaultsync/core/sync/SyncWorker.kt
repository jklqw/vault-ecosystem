package ir.jklqw.vaultsync.core.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ir.jklqw.vaultsync.VaultSyncApp
import ir.jklqw.vaultsync.core.model.SyncModule
import java.util.concurrent.TimeUnit

/**
 * WorkManager background worker that automatically syncs encrypted local changes
 * with Drive as soon as internet connectivity becomes available.
 * Honors `syncGalleryWifiOnly` so heavy encrypted gallery chunks wait for Wi-Fi.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VaultSyncApp ?: return Result.failure()
        val manager = app.vaultManager
        if (!manager.isUnlocked) return Result.success()

        val cfg = manager.loadServerConfig()
        val modules = if (cfg.syncGalleryWifiOnly && !isOnUnmeteredWifi(applicationContext)) {
            SyncModule.entries.filter { it != SyncModule.GALLERY }
        } else {
            SyncModule.entries
        }

        return try {
            manager.syncWithDrive(modules)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun isOnUnmeteredWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "zk_vault_periodic_sync"
        private const val ONETIME_WORK_NAME = "zk_vault_online_sync"

        fun scheduleAutoSyncOnConnect(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val periodic = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodic
            )
        }

        fun enqueueImmediateWhenOnline(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                ONETIME_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
