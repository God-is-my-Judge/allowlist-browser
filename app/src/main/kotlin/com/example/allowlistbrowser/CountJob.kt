package com.example.allowlistbrowser

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Counts the first 48 hours about once an hour, so little is lost if the phone restarts (see
 * [Waiting]). Android's own job scheduler, kept across restarts; it may run later than asked
 * when the phone is idle, which only makes the wait longer. Stops itself when the 48 hours are up.
 */
class CountJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        BrowserClock.initialize(this)
        if (Store(filesDir).tick(waitingClock()) == null) stop(this)
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 48

        /** Starts the hourly count while the first 48 hours are running; stops it after. */
        fun keepCounting(c: Context, running: Boolean) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (!running) { stop(c); return }
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(c, CountJob::class.java))
                    .setPeriodic(60 * 60 * 1000L)
                    .setPersisted(true)
                    .build()
            )
        }

        fun stop(c: Context) { c.getSystemService(JobScheduler::class.java)?.cancel(ID) }
    }
}
