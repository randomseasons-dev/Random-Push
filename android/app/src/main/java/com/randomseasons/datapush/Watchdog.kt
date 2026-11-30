package com.randomseasons.datapush

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Brings PushService back when the system (or an OEM battery manager like Honor/MagicOS)
 * killed it: a periodic job every ~15 min (survives reboots) plus a short alarm when the
 * app is swiped away. Starting an already running service does nothing, so both just call start.
 */
class Watchdog : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        PushService.start(this)
        return false
    }

    override fun onStopJob(params: JobParameters?) = true

    companion object {
        private const val JOB_ID = 4711
        const val ACTION_RESTART = "com.randomseasons.datapush.RESTART"

        fun schedule(ctx: Context) {
            try {
                val js = ctx.getSystemService(JobScheduler::class.java) ?: return
                if (js.getPendingJob(JOB_ID) != null) return
                js.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(ctx, Watchdog::class.java))
                        .setPeriodic(15 * 60 * 1000L)
                        .setPersisted(true)
                        .build()
                )
            } catch (_: Exception) {}
        }

        /** Restart a few seconds after the task was removed from recents. */
        fun restartSoon(ctx: Context) {
            try {
                val am = ctx.getSystemService(AlarmManager::class.java) ?: return
                val pi = PendingIntent.getBroadcast(
                    ctx, 1, Intent(ctx, BootReceiver::class.java).setAction(ACTION_RESTART),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 3000, pi)
            } catch (_: Exception) {}
        }
    }
}
