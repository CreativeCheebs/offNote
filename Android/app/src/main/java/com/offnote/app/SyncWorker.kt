package com.offnote.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Syncs finished notes with the web hub (push unsynced, then pull
 * newer), uploads voice/ink files, and keeps the shared account settings
 * current. Runs on connectivity with backoff; a pass is push-then-pull so a
 * local note always wins a slot before pulled rows arrive. Sync and delivery
 * are independent drains: pushed rows stay pending for delivery, pulled rows
 * land already processed.
 */
class SyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val account = SyncStore.load(applicationContext)
        if (!account.signedIn) return Result.success()
        val repo = SyncRepository()
        val dao = NoteDatabase.get(applicationContext).noteDao()
        val filesDir = applicationContext.filesDir
        return try {
            for (page in 0 until 20) {
                val (inserted, duplicates) = repo.push(account.serverUrl, account.token, dao, filesDir)
                if (inserted + duplicates < 200) break
            }
            val watermark = repo.pull(account.serverUrl, account.token, account.watermark, dao)
            SyncStore.saveWatermarkIfCurrent(applicationContext, account, watermark)
            // Drawings always go up; recordings only when the phone shares audio.
            try {
                repo.uploadAttachments(account.serverUrl, account.token, dao, filesDir, DevicePrefs.syncAudio(applicationContext))
            } catch (e: SyncRepository.StorageFullException) {
                // Files stay waiting; Settings tells the person once.
                DevicePrefs.noteStorageFull(applicationContext)
                throw e
            }
            // Shared settings are separate from notes: a failure here never
            // holds notes back (the next pass tries again).
            try {
                AccountSettings.syncPass(applicationContext, account, repo)
            } catch (e: SyncRepository.SyncAuthException) {
                throw e
            } catch (e: Exception) {
                // Older server (no settings endpoint), offline, or bad data: skip this pass.
            }
            Result.success()
        } catch (e: SyncRepository.SyncAuthException) {
            // Token revoked or expired: stop quietly, keep rows queued, and
            // let Settings sign-in fix it. A retry loop would never succeed.
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        /** One-off pass after each save and after sign-in. */
        fun kick(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "offnote-sync-once",
                ExistingWorkPolicy.APPEND,
                OneTimeWorkRequestBuilder<SyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    // A busy server (429) or failed pass waits longer each time.
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                    .build(),
            )
        }

        /** Steady state: every 15 minutes on connectivity (OS floor). */
        fun schedulePeriodic(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                "offnote-sync",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }
    }
}
