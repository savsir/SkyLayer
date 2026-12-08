package com.savsir.skylayer

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.glance.appwidget.updateAll
import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.data.location.LocationTracker
import com.savsir.skylayer.data.network.ConnectivityObserver
import com.savsir.skylayer.data.weather.OpenMeteoProvider
import com.savsir.skylayer.data.weather.OpenWeatherProvider
import com.savsir.skylayer.data.weather.WeatherRepository
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.engine.ThermalMonitor
import com.savsir.skylayer.engine.video.EffectClipStore
import com.savsir.skylayer.notification.WeatherAlertNotifier
import com.savsir.skylayer.segmentation.SubjectSegmenter
import com.savsir.skylayer.widget.WeatherWidget
import com.savsir.skylayer.worker.DailySummaryWorker
import com.savsir.skylayer.worker.WeatherSyncWorker
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class SkyLayerContainer(context: Application) {

    val preferences = SkyLayerPreferences(context)
    val wallpaperStorage = WallpaperStorage(context)
    val subjectSegmenter = SubjectSegmenter()
    val locationTracker = LocationTracker(context)
    val thermalMonitor = ThermalMonitor(context)
    val connectivityObserver = ConnectivityObserver(context)
    internal val effectClipStore by lazy { EffectClipStore(context) }
    val alertNotifier = WeatherAlertNotifier(context)

    private val jsonConfig = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val httpClient = HttpClient(Android) {
        // Without limits a request on a weak connection could hang the refresh indicator for minutes
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 15_000L
            requestTimeoutMillis = 20_000L
        }
        install(ContentNegotiation) {
            json(jsonConfig)
        }
    }

    private val openMeteoProvider = OpenMeteoProvider(httpClient)
    private val openWeatherProvider = OpenWeatherProvider(
        httpClient = httpClient,
        apiKeyProvider = { preferences.snapshotFlow.first().settings.openWeatherApiKey }
    )

    val weatherRepository = WeatherRepository(
        preferences = preferences,
        locationTracker = locationTracker,
        openMeteoProvider = openMeteoProvider,
        openWeatherProvider = openWeatherProvider
    )
}

class SkyLayerApp : Application() {

    lateinit var container: SkyLayerContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // The :bake process (ClipBakeService) needs none of this. It must not open the
        // preferences either: DataStore allows only one process per file.
        if (isBakeProcess()) return
        container = SkyLayerContainer(this)

        appScope.launch {
            val snapshot = container.preferences.snapshotFlow.first()
            applyAppLanguage(snapshot.settings.language)
            WeatherSyncWorker.schedule(this@SkyLayerApp, snapshot.settings.syncInterval)
            DailySummaryWorker.schedule(this@SkyLayerApp, snapshot.settings.dailySummaryMinutes, replace = false)
        }
        keepWidgetsCurrent()
    }

    internal fun onWidgetsDeleted(appWidgetIds: IntArray) {
        if (!::container.isInitialized || appWidgetIds.isEmpty()) return
        appScope.launch(Dispatchers.IO) {
            runCatching { container.preferences.removeWidgetPlaces(appWidgetIds) }
        }
    }

    /**
     * Redraws the weather widgets whenever a sync (from the app, the wallpaper or the worker, all in
     * this process) saves new weather or forecast, or the units change. The first value redraws them
     * at every process start: an app update resets them to the loading layout, and installing from
     * Android Studio force-stops the app, which drops the broadcasts WeatherWidgetReceiver would
     * redraw them on.
     */
    private fun keepWidgetsCurrent() {
        val preferences = container.preferences
        appScope.launch {
            val baseFlow = combine(
                preferences.snapshotFlow.map {
                    listOf(
                        it.weather,
                        it.settings.temperatureUnit,
                        it.settings.windSpeedUnit,
                        it.settings.language,
                        it.settings.syncInterval
                    )
                },
                preferences.forecastFlow,
                preferences.placeWeatherFlow
            ) { current, forecast, placeWeather ->
                listOf(current, forecast, placeWeather)
            }
            combine(
                baseFlow,
                preferences.widgetPlacesFlow,
                preferences.savedPlacesFlow
            ) { base, widgetPlaces, savedPlaces ->
                listOf(base, widgetPlaces, savedPlaces)
            }
                .distinctUntilChanged()
                .collectLatest {
                    try {
                        WeatherWidget().updateAll(this@SkyLayerApp)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("SkyLayerApp", "could not update the weather widgets", error)
                    }
                }
        }
    }

    /** Baking only runs on API 29+, so earlier versions never start that process. */
    private fun isBakeProcess(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && getProcessName().endsWith(":bake")

    companion object {
        fun applyAppLanguage(language: AppLanguage) {
            val currentTags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
            if (currentTags == language.tag) return
            val locales = if (language.tag.isEmpty()) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(language.tag)
            }
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }
}
