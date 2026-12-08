package com.savsir.skylayer.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.domain.model.DailySummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Posts the morning summary of the day at the current location, then books the next morning.
 * One unique one-time work at a time, timed to the chosen minute on the phone's clock; WorkManager
 * keeps it across reboots and may run it a few minutes late.
 */
class DailySummaryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as SkyLayerApp).container
        container.preferences.snapshotFlow.first().settings.dailySummaryMinutes
            ?: return Result.success()

        val now = System.currentTimeMillis()
        val target = inputData.getLong(KEY_TARGET_MILLIS, now)
        if (now < target - EARLY_TOLERANCE_MS) {
            enqueueAt(applicationContext, target, ExistingWorkPolicy.APPEND_OR_REPLACE, now)
            return Result.success()
        }

        val zone = ZoneId.systemDefault()
        val todayIso = LocalDate.now(zone).toString()
        val lastDate = container.preferences.getLastDailySummaryDate()

        if (lastDate != todayIso) {
            try {
                val notifier = container.alertNotifier
                // Hours late (the phone slept through it): a morning summary at noon only gets in the way
                if (now - target <= DailySummary.LATE_LIMIT_MS && notifier.canNotifySummary()) {
                    // A fresh forecast if the network allows; the stored one otherwise
                    container.weatherRepository.refreshWeather()
                    val snapshot = container.preferences.snapshotFlow.first()
                    val forecast = container.preferences.forecastFlow.first()
                    if (forecast != null && now - forecast.updatedAtMillis <= DailySummary.STALE_FORECAST_MS) {
                        DailySummary.of(forecast, now)?.let { summary ->
                            notifier.showDailySummary(
                                summary = summary,
                                placeName = snapshot.weather.locationName,
                                settings = snapshot.settings,
                                utcOffsetSeconds = forecast.utcOffsetSeconds
                            )
                            container.preferences.setLastDailySummaryDate(todayIso)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "could not post the daily summary", error)
            }
        }

        // Next morning, by the setting as it is now
        val current = container.preferences.snapshotFlow.first().settings.dailySummaryMinutes
        if (current != null) {
            val nextTarget = DailySummary.nextRunMillis(maxOf(now, target) + 60_000L, zone, current)
            enqueueAt(applicationContext, nextTarget, ExistingWorkPolicy.APPEND_OR_REPLACE, now)
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "DailySummaryWorker"
        private const val WORK_NAME = "skylayer_daily_summary"
        private const val KEY_TARGET_MILLIS = "target_millis"
        private const val EARLY_TOLERANCE_MS = 5 * 60_000L

        /**
         * Books the next summary at [minutesOfDay], or cancels it when null. [replace] is for a
         * changed setting; at start-up an already booked run is kept, so a late one is not lost.
         */
        fun schedule(context: Context, minutesOfDay: Int?, replace: Boolean) {
            val workManager = WorkManager.getInstance(context)
            if (minutesOfDay == null) {
                workManager.cancelUniqueWork(WORK_NAME)
                return
            }
            enqueue(context, minutesOfDay, if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP)
        }

        private fun enqueue(context: Context, minutesOfDay: Int, policy: ExistingWorkPolicy) {
            val now = System.currentTimeMillis()
            val target = DailySummary.nextRunMillis(now, ZoneId.systemDefault(), minutesOfDay)
            enqueueAt(context, target, policy, now)
        }

        private fun enqueueAt(
            context: Context,
            targetMillis: Long,
            policy: ExistingWorkPolicy,
            nowMillis: Long
        ) {
            val delayMillis = (targetMillis - nowMillis).coerceAtLeast(0L)
            val request = OneTimeWorkRequestBuilder<DailySummaryWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_TARGET_MILLIS to targetMillis))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, policy, request)
        }
    }
}
