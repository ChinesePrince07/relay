package org.andypandy.relay

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val EMAIL_MAX_ATTEMPTS = 5

/**
 * Queues and tracks email deliveries. Receivers only enqueue; the worker opens sockets.
 * [busyIds] also covers `My devices` pushes, which use the same tags.
 */
object Mailer {
    const val TAG = "email"
    private const val KEY_ID = "id"
    private const val KEY_ATTEMPT = "attempt"
    private const val KEY_DEST = "dest"

    /** One job per address, so one failing address never holds up the others. */
    fun enqueue(context: Context, id: Long, key: String, attempt: Int) {
        val data = Data.Builder().putAll(input(id, attempt)).putString(KEY_DEST, key).build()
        val request = OneTimeWorkRequestBuilder<EmailWorker>()
            .setInputData(data)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(idTag(id))
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("email-$id-$key", ExistingWorkPolicy.REPLACE, request)
    }

    /** Ids of entries whose email work is still enqueued or running. */
    fun busyIds(infos: List<WorkInfo>): Set<Long> {
        return infos.filter { !it.state.isFinished }
            .flatMap { it.tags }
            .filter { it.startsWith("$TAG:") }
            .mapNotNull { it.substringAfter(':').toLongOrNull() }
            .toSet()
    }

    suspend fun busyIds(context: Context): Set<Long> {
        return withContext(Dispatchers.IO) {
            val infos = WorkManager.getInstance(context).getWorkInfosByTag(TAG).get()
            busyIds(infos)
        }
    }

    fun input(id: Long, attempt: Int): Data = workDataOf(KEY_ID to id, KEY_ATTEMPT to attempt)

    fun idOf(data: Data): Long = data.getLong(KEY_ID, -1L)

    fun attemptOf(data: Data): Int = data.getInt(KEY_ATTEMPT, 1)

    /** Work queued before destination ids was for the one old address. */
    fun keyOf(data: Data): String = data.getString(KEY_DEST) ?: deliveryKey("", EMAIL_LINE)

    fun idTag(id: Long): String = "$TAG:$id"
}

/**
 * Sends one log entry to one address through the saved transport. 5 tries with backoff; permanent
 * failures (sign-in needed, token rejected, login rejected) fail at once.
 */
class EmailWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val id = Mailer.idOf(inputData)
        val attempt = Mailer.attemptOf(inputData)
        val key = Mailer.keyOf(inputData)
        ActivityLog.load(app)
        val entry = ActivityLog.find(id) ?: return Result.success()
        val delivery = entry.deliveries.firstOrNull { it.key == key }
        val current = delivery != null && delivery.attempt == attempt
        if (!current || delivery.status != Status.SENDING) {
            return Result.success()
        }
        val email = SettingsStore.get(app).email
        val sealed = when (email.method) {
            EmailMethod.SMTP -> SettingsStore.sealedPassword(app)
            EmailMethod.RELAY -> SettingsStore.sealedToken(app)
            else -> null
        }
        val secret = sealed?.let { runCatching { Secrets.open(it) }.getOrNull() }
        return try {
            withContext(Dispatchers.IO) {
                val transport = selectTransport(email, secret, EmailSetup.Transports(app))
                val body = emailBody(entry, ZoneId.systemDefault())
                transport.send(delivery.number, emailSubject(entry), body)
            }
            ActivityLog.update(app, id) { withEmailResult(it, key, attempt, ok = true) }
            Result.success()
        } catch (e: Exception) {
            val lastTry = runAttemptCount + 1 >= EMAIL_MAX_ATTEMPTS
            if (isPermanent(e) || lastTry) {
                finish(id, key, attempt, errorText(e))
            } else {
                Result.retry()
            }
        }
    }

    private suspend fun finish(id: Long, key: String, attempt: Int, error: String): Result {
        ActivityLog.update(applicationContext, id) {
            withEmailResult(it, key, attempt, false, error)
        }
        Alerts.failed(applicationContext, id)
        return Result.failure()
    }
}
