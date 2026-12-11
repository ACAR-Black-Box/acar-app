package io.github.acar_black_box.app.upload

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.acar_black_box.app.recorder.RecordingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Sending outside a Recording: one unique background work, run as soon as a network is connected,
 * whatever it costs (mobile data and roaming included), even after the app is closed or the phone
 * restarted. During a Recording the recording service sends instead, and hands over at its end.
 */
object UploadWork {
    private const val NAME = "upload"

    /** While a Recording runs the service sends; a work stays planned should the process die. */
    private val RECORDING_CHECK: Duration = Duration.ofMinutes(1)

    /**
     * After each Segment written during a Recording: makes sure a work is planned. Left as it is
     * when one already is; the delay keeps it from running at every Segment.
     */
    fun keepPlanned(context: Context) = enqueue(context, ExistingWorkPolicy.KEEP, RECORDING_CHECK)

    /** At launch and at the end of a Recording: sends now, in place of any work planned or running. */
    fun startNow(context: Context) = enqueue(context, ExistingWorkPolicy.REPLACE, Duration.ZERO)

    /** From a run that ends with more to send: another starts after it, once [delay] has passed. */
    internal fun followUp(context: Context, delay: Duration) =
        enqueue(context, ExistingWorkPolicy.APPEND_OR_REPLACE, delay)

    private fun enqueue(context: Context, policy: ExistingWorkPolicy, delay: Duration) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setInitialDelay(delay)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
    }

    internal fun recordingCheck(context: Context) = followUp(context, RECORDING_CHECK)
}

/**
 * One run of [UploadWork]. It asks to run in the foreground with the sending notification; when
 * Android refuses (no start from the background since Android 12, at most 6 hours of data sync a
 * day since Android 15), it goes on as ordinary work, which Android stops after about 10 minutes:
 * it stops itself before, and plans the next run.
 */
class UploadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        if (RecordingService.isRecording) {
            // The recording service sends, and starts this work again once the Recording ends.
            UploadWork.recordingCheck(applicationContext)
            return Result.success()
        }
        val uploader = SegmentUploader.of(applicationContext)
        val started = TimeSource.Monotonic.markNow()
        val outcome = try {
            uploader.refresh()
            coroutineScope {
                val notification = launch { showProgress(uploader) }
                try {
                    uploader.send(keepGoing = { !RecordingService.isRecording && started.elapsedNow() < RUN_LIMIT })
                } finally {
                    notification.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only the class: a message may hold the server's address.
            Log.w(TAG, "Sending failed: ${e.javaClass.simpleName}")
            return Result.retry()
        }
        return when (outcome) {
            UploadOutcome.Done, UploadOutcome.Revoked -> Result.success()
            UploadOutcome.Paused -> {
                if (RecordingService.isRecording) {
                    UploadWork.recordingCheck(applicationContext)
                } else {
                    UploadWork.followUp(applicationContext, Duration.ZERO)
                }
                Result.success()
            }
            // The server said how long to wait: WorkManager's own backoff would only add to it.
            is UploadOutcome.ServerWaiting -> {
                UploadWork.followUp(applicationContext, Duration.between(Instant.now(), outcome.retryAt).coerceAtLeast(Duration.ZERO))
                Result.success()
            }
            // Connected, yet the server cannot be reached: again later, less and less often.
            UploadOutcome.Offline -> Result.retry()
        }
    }

    /** Runs in the foreground, if Android allows it, with what is left to send kept up to date. */
    private suspend fun showProgress(uploader: SegmentUploader) {
        var foreground = true
        uploader.status.collect { status ->
            if (!foreground || status.waiting == 0) return@collect
            foreground = try {
                setForeground(foregroundInfo(status.waiting))
                true
            } catch (e: IllegalStateException) {
                // Not allowed from the background: sending goes on all the same, without a notification.
                Log.i(TAG, "Not in the foreground: ${e.javaClass.simpleName}")
                false
            }
        }
    }

    private fun foregroundInfo(waiting: Int): ForegroundInfo {
        val notification = UploadNotification.create(applicationContext, waiting)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(UploadNotification.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(UploadNotification.ID, notification)
        }
    }

    private companion object {
        const val TAG = "UploadWorker"

        /** Android stops ordinary work after about 10 minutes. */
        val RUN_LIMIT = 9.minutes
    }
}
