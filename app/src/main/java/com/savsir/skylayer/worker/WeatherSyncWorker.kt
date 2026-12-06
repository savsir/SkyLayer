package com.savsir.skylayer.worker

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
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
import com.savsir.skylayer.SkyLayerContainer
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.domain.model.WeatherAlertEvaluator
import com.savsir.skylayer.widget.WeatherWidget
import com.savsir.skylayer.widget.WeatherWidgetReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.concurrent.TimeUnit

class WeatherSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as SkyLayerApp).container
        val settings = container.preferences.snapshotFlow.first().settings
        val notifier = container.alertNotifier

        val hasWidget = WeatherWidget.isPlaced(applicationContext)

        // Nobody sees the weather while SkyLayer is neither the wallpaper nor a widget and no alert
        // could be sent: skip the network and location request. Opening the app refreshes on its
        // own, and so does the next run once applied.
        if (!AppEnvironment.isSkyLayerWallpaperActive(applicationContext) &&
            !hasWidget &&
            !(settings.enabledAlerts.isNotEmpty() && notifier.canNotify())
        ) {
            return Result.success()
        }

        val currentResult = container.weatherRepository.refreshWeather()
        currentResult.onSuccess {
            sendAlerts(container)
        }
        if (hasWidget) {
            refreshWidgetPlaces(container)
        }
        return currentResult.fold(
            onSuccess = { Result.success() },
            onFailure = { error ->
                // Only network trouble is worth an early retry. Without a location (no permission,
                // no city) retrying cannot help; the next periodic run tries again anyway.
                if (error is IOException) Result.retry() else Result.failure()
            }
        )
    }

    /** Refreshes each distinct saved place bound to an active home screen widget, and prunes stale bindings. */
    private suspend fun refreshWidgetPlaces(container: SkyLayerContainer) {
        val activeWidgetIds = AppWidgetManager.getInstance(applicationContext)
            .getAppWidgetIds(ComponentName(applicationContext, WeatherWidgetReceiver::class.java))
            .toHashSet()
        val widgetPlaces = container.preferences.widgetPlacesFlow.first()
        val staleIds = widgetPlaces.keys.filter { it !in activeWidgetIds }.toIntArray()
        if (staleIds.isNotEmpty()) {
            container.preferences.removeWidgetPlaces(staleIds)
        }
        if (activeWidgetIds.isEmpty()) return
        val boundPlaceIds = widgetPlaces
            .filterKeys { it in activeWidgetIds }
            .values
            .toSet()
        if (boundPlaceIds.isEmpty()) return
        val savedPlaces = container.preferences.savedPlacesFlow.first()
        val placesToRefresh = savedPlaces
            .filter { it.id in boundPlaceIds }
            .distinctBy { it.id }
        for (place in placesToRefresh) {
            runCatching {
                container.weatherRepository.refreshPlace(place)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "could not refresh widget place ${place.id}", error)
            }
        }
    }

    /**
     * Alerts for the current location, only from this background sync (never from a refresh in the
     * app). A failure here is logged and never fails the sync.
     */
    private suspend fun sendAlerts(container: SkyLayerContainer) {
        try {
            val notifier = container.alertNotifier
            val snapshot = container.preferences.snapshotFlow.first()
            val settings = snapshot.settings
            if (settings.enabledAlerts.isEmpty() || !notifier.canNotify()) return
            val forecast = container.preferences.forecastFlow.first() ?: return
            val now = System.currentTimeMillis()
            val alerts = WeatherAlertEvaluator.evaluate(
                weather = snapshot.weather,
                forecast = forecast,
                enabled = settings.enabledAlerts,
                lastSent = container.preferences.getAlertLastSent(),
                nowMillis = now,
                quietHoursEnabled = settings.quietHoursEnabled,
                quietStartMinutes = settings.quietStartMinutes,
                quietEndMinutes = settings.quietEndMinutes,
                thresholds = settings.alertThresholds
            )
            if (alerts.isEmpty()) return
            notifier.show(alerts, settings, forecast.utcOffsetSeconds)
            container.preferences.markAlertsSent(alerts.map { it.type }, now)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "could not check weather alerts", error)
        }
    }

    companion object {
        private const val TAG = "WeatherSyncWorker"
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
