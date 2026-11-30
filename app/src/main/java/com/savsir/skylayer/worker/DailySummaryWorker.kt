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
        val minutes = container.preferences.snapshotFlow.first().settings.dailySummaryMinutes
            ?: return Result.success()

        try {
            val now = System.currentTimeMillis()
            val target = inputData.getLong(KEY_TARGET_MILLIS, now)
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
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "could not post the daily summary", error)
        }

        // Next morning, by the setting as it is now
        val current = container.preferences.snapshotFlow.first().settings.dailySummaryMinutes
        if (current != null) enqueue(applicationContext, current, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        private const val TAG = "DailySummaryWorker"
        private const val WORK_NAME = "skylayer_daily_summary"
        private const val KEY_TARGET_MILLIS = "target_millis"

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
            val request = OneTimeWorkRequestBuilder<DailySummaryWorker>()
                .setInitialDelay(target - now, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_TARGET_MILLIS to target))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, policy, request)
        }
    }
}
