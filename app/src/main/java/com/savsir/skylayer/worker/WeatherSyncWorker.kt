package com.savsir.skylayer.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.savsir.skylayer.AppEnvironment
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.widget.WeatherWidget
import java.io.IOException
import java.util.concurrent.TimeUnit

class WeatherSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Nobody sees the weather while SkyLayer is neither the wallpaper nor a widget: skip the
        // network and location request. Opening the app refreshes on its own, and so does the next
        // run once applied.
        if (!AppEnvironment.isSkyLayerWallpaperActive(applicationContext) &&
            !WeatherWidget.isPlaced(applicationContext)
        ) {
            return Result.success()
        }

        val container = (applicationContext as SkyLayerApp).container
        return container.weatherRepository.refreshWeather().fold(
            onSuccess = { Result.success() },
            onFailure = { error ->
                // Only network trouble is worth an early retry. Without a location (no permission,
                // no city) retrying cannot help; the next periodic run tries again anyway.
                if (error is IOException) Result.retry() else Result.failure()
            }
        )
    }

    companion object {
        private const val WORK_NAME = "skylayer_periodic_weather_sync"
        private const val REFRESH_NOW_WORK_NAME = "skylayer_weather_refresh_now"

        /** One sync as soon as there is a network, e.g. for a widget that was just placed. */
        fun refreshNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<WeatherSyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                REFRESH_NOW_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun schedule(context: Context, interval: SyncInterval) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<WeatherSyncWorker>(
                interval.minutes,
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
