package com.savsir.skylayer

import android.app.Application
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.data.location.LocationTracker
import com.savsir.skylayer.data.weather.OpenMeteoProvider
import com.savsir.skylayer.data.weather.OpenWeatherProvider
import com.savsir.skylayer.data.weather.WeatherRepository
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.engine.ThermalMonitor
import com.savsir.skylayer.engine.video.EffectClipStore
import com.savsir.skylayer.segmentation.SubjectSegmenter
import com.savsir.skylayer.worker.WeatherSyncWorker
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class SkyLayerContainer(context: Application) {

    val preferences = SkyLayerPreferences(context)
    val wallpaperStorage = WallpaperStorage(context)
    val subjectSegmenter = SubjectSegmenter()
    val locationTracker = LocationTracker(context)
    val thermalMonitor = ThermalMonitor(context)
    internal val effectClipStore by lazy { EffectClipStore(context) }

    private val jsonConfig = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient = HttpClient(Android) {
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
