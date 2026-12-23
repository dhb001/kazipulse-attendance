package com.kazipulse.attendance.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.kazipulse.attendance.KaziPulseApplication
import com.kazipulse.attendance.core.SyncState

/** Periodic background sync. Offline-first: pushes queued changes and pulls workspace updates. */
class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? KaziPulseApplication ?: return Result.success()
        val repo = app.repository
        val state = repo.ui.value
        if (!state.initialized || state.locked || state.currentUser == null) return Result.success()
        if (!state.workspaceSettings.autoSync) return Result.success()
        repo.syncNow(manual = false)
        return if (repo.ui.value.syncState == SyncState.OFFLINE) Result.retry() else Result.success()
    }

    companion object {
        const val NAME = "kazipulse-periodic-sync"
    }
}
