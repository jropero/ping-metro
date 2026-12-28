package uk.co.ekult.ping

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

private const val JOB_ID = 1
/** The shortest Android allows. */
private const val EVERY_MS = 15 * 60_000L

/**
 * Starts sending again if the alarms stopped. Each alarm is set by the one before, so a single lost one
 * ends them all (g55, 2026-12-28); Android itself repeats this job, also after a reboot.
 */
class BackupJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        PingService.resume(this, "the backup job")
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            // Setting it again would start its 15 minutes again, and it would never run.
            if (jobs.getPendingJob(JOB_ID) != null) return
            val result = jobs.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, BackupJob::class.java))
                    .setPeriodic(EVERY_MS)
                    .setPersisted(true)
                    .build(),
            )
            if (result != JobScheduler.RESULT_SUCCESS) Diary.note("could not set the backup job")
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }
}
