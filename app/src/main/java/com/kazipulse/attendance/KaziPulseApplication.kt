package com.kazipulse.attendance

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.sync.SyncWorker
import java.util.concurrent.TimeUnit

class KaziPulseApplication : Application() {
    lateinit var repository: AppRepository
        private set

    private var startedActivities = 0
    private var backgroundSince = 0L

    override fun onCreate() {
        super.onCreate()
        repository = AppRepository(this)
        repository.init()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivities == 0 && backgroundSince > 0L) {
                    val away = SystemClock.elapsedRealtime() - backgroundSince
                    if (away >= AUTO_LOCK_MS) repository.lock()
                }
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) backgroundSince = SystemClock.elapsedRealtime()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        schedulePeriodicSync()
    }

    private fun schedulePeriodicSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            SyncWorker.NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    companion object {
        /** Coming back after more than two minutes in the background requires the PIN again. */
        const val AUTO_LOCK_MS = 2 * 60 * 1000L
    }
}
