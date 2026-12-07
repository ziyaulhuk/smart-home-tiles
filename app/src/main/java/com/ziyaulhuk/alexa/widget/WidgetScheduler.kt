package com.ziyaulhuk.alexa.widget

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

private const val KEY_ENDPOINT_ID = "endpointId"
private const val KEY_TURN_ON = "turnOn"

private val online = Constraints.Builder()
    .setRequiredNetworkType(NetworkType.CONNECTED)
    .build()

/**
 * Widget work is queued instead of blocking the launcher. Glance action
 * callbacks are short-lived, so the command and the read-back run in a worker.
 */
object WidgetScheduler {

    private const val PERIODIC_REFRESH = "alexa-widget-periodic-refresh"
    private const val ONE_SHOT_REFRESH = "alexa-widget-refresh"
    private const val POWER_COMMAND = "alexa-widget-power"

    /** 15 minutes is WorkManager's minimum periodic interval. */
    fun ensureScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES)
            .setConstraints(online)
            .build()
        runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_REFRESH,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }

    fun enqueueRefreshNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
            .setConstraints(online)
            .build()
        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_SHOT_REFRESH,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    fun enqueuePowerCommand(context: Context, endpointId: String, turnOn: Boolean) {
        val power = OneTimeWorkRequestBuilder<WidgetPowerWorker>()
            .setConstraints(online)
            .setInputData(
                Data.Builder()
                    .putString(KEY_ENDPOINT_ID, endpointId)
                    .putBoolean(KEY_TURN_ON, turnOn)
                    .build(),
            )
            .build()
        // Safety-net redraw, well clear of the command. The worker's single
        // confirmed-state push is normally the first push after a quiet
        // period and renders promptly; this covers the cases where One UI
        // still drops it (e.g. two rapid taps).
        val redraw = OneTimeWorkRequestBuilder<WidgetRedrawWorker>()
            .setInitialDelay(10, TimeUnit.SECONDS)
            .build()
        runCatching {
            WorkManager.getInstance(context)
                .beginUniqueWork("$POWER_COMMAND-$endpointId", ExistingWorkPolicy.REPLACE, power)
                .then(redraw)
                .enqueue()
        }
    }

    fun cancelAll(context: Context) {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_REFRESH)
            WorkManager.getInstance(context).cancelUniqueWork(ONE_SHOT_REFRESH)
        }
    }
}

class WidgetRefreshWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val repository = WidgetRepository(applicationContext)
        if (runAttemptCount > 2) {
            // Network failures are already reflected in the widget footer.
            return Result.success()
        }
        return runCatching {
            Log.d(TAG, "Refresh worker started")
            repository.refreshFromAmazon()
            Log.d(TAG, "Refresh worker finished")
            Result.success()
        }.getOrElse {
            Log.w(TAG, "Refresh worker failed", it)
            repository.notifySessionChanged()
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}

class WidgetRedrawWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        Log.d(TAG, "Redraw worker started")
        WidgetRepository(applicationContext).notifySessionChanged()
        Log.d(TAG, "Redraw worker finished")
        return Result.success()
    }
}

class WidgetPowerWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val endpointId = inputData.getString(KEY_ENDPOINT_ID) ?: return Result.failure()
        val turnOn = inputData.getBoolean(KEY_TURN_ON, true)
        val repository = WidgetRepository(applicationContext)
        return runCatching {
            Log.d(TAG, "Power worker start endpoint=$endpointId turnOn=$turnOn")
            repository.setPower(endpointId, turnOn)
            // One extra redraw after the final confirmed state is persisted. This
            // covers launchers that drop an update sent during the command burst.
            repository.notifySessionChanged()
            Log.d(TAG, "Power worker finished endpoint=$endpointId turnOn=$turnOn")
            Result.success()
        }.getOrElse {
            Log.w(TAG, "Power worker failed endpoint=$endpointId", it)
            repository.notifySessionChanged()
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}

private const val TAG = "AlexaWidget"
