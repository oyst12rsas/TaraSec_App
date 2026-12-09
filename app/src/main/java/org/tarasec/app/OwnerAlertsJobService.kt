package org.tarasec.app

import android.app.job.JobParameters
import android.app.job.JobService
import kotlin.concurrent.thread

/** Runs the 15-minute owner alert check scheduled by [OwnerAlerts.schedule]. */
class OwnerAlertsJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "owner-alerts") {
            try {
                OwnerAlerts.checkAll(applicationContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
