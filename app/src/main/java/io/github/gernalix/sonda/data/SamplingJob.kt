package io.github.gernalix.sonda.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.gernalix.sonda.SondaApp
import io.github.gernalix.sonda.core.MINUTE
import kotlinx.coroutines.*

/** A deferrable job. No foreground service, exact alarm, wake lock or permanent polling loop. */
class SamplingJob : JobService() {
    private val work = mutableMapOf<Int, Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartJob(params: JobParameters): Boolean {
        work[params.jobId] = scope.launch {
            val repo = (application as SondaApp).repository
            val retry = try {
                withContext(Dispatchers.IO) { repo.background(params.jobId == FINISH) }
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                params.jobId == FINISH
            }
            work.remove(params.jobId)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work.remove(params.jobId)?.cancel()
        return params.jobId == FINISH
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val PERIODIC = 21221
        private const val FINISH = 21222

        private fun scheduler(context: Context) = checkNotNull(context.getSystemService(JobScheduler::class.java))

        fun schedule(context: Context, minutes: Int?) {
            val scheduler = scheduler(context)
            if (minutes == null) {
                scheduler.cancel(PERIODIC)
                return
            }
            require(minutes in listOf(15, 30, 60))
            val current = scheduler.getPendingJob(PERIODIC)
            if (current?.intervalMillis == minutes * MINUTE) return
            val job = JobInfo.Builder(PERIODIC, ComponentName(context, SamplingJob::class.java))
                .setPeriodic(minutes * MINUTE).setPersisted(true).build()
            check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "Android non ha accettato il monitoraggio." }
        }

        fun finishAfter(context: Context, ms: Long?) {
            val scheduler = scheduler(context)
            if (ms == null) {
                scheduler.cancel(FINISH)
                return
            }
            val job = JobInfo.Builder(FINISH, ComponentName(context, SamplingJob::class.java))
                .setMinimumLatency(ms).setOverrideDeadline(ms + 5 * MINUTE).setPersisted(true).build()
            check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "Impossibile programmare il termine della prova." }
        }
    }
}
