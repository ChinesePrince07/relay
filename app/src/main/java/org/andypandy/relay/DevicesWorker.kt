package org.andypandy.relay

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Queues `My devices` pushes, with the same constraints and backoff as email. */
object DevicePusher {
    fun enqueue(context: Context, id: Long, attempt: Int) {
        val request = OneTimeWorkRequestBuilder<DevicesWorker>()
            .setInputData(Mailer.input(id, attempt))
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            // ponytail: Mailer's tags, so one busyIds() covers queued emails and pushes.
            .addTag(Mailer.TAG)
            .addTag(Mailer.idTag(id))
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("devices-$id", ExistingWorkPolicy.REPLACE, request)
    }
}

/**
 * Pushes one log entry to my other devices. Same retry rules as email: 5 tries with backoff;
 * a rejected sign-in fails at once; `no other devices` ends quietly as a muted note.
 */
class DevicesWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val id = Mailer.idOf(inputData)
        val attempt = Mailer.attemptOf(inputData)
        ActivityLog.load(app)
        val entry = ActivityLog.find(id) ?: return Result.success()
        val delivery = entry.deliveries.firstOrNull { it.line == DEVICES_LINE }
        val current = delivery != null && delivery.attempt == attempt
        if (!current || delivery.status != Status.SENDING) {
            return Result.success()
        }
        val deviceId = SettingsStore.get(app).devices.deviceId
        return try {
            withContext(Dispatchers.IO) { DeviceAccount.push(pushBodyFor(entry, deviceId)) }
            ActivityLog.update(app, id) { withDevicesResult(it, attempt, null) }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = e as? SendFailure ?: SendFailure(errorText(e), permanent = false)
            val lastTry = runAttemptCount + 1 >= EMAIL_MAX_ATTEMPTS
            if (!failure.permanent && !lastTry) {
                return Result.retry()
            }
            ActivityLog.update(app, id) { withDevicesResult(it, attempt, failure) }
            if (failure is NoDevices) {
                return Result.success()
            }
            Alerts.failed(app, id)
            Result.failure()
        }
    }
}
