package com.savsir.skylayer.data.local

import android.content.Context
import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.savsir.skylayer.domain.model.AlertThresholds
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.PreviewDaylightMode
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.domain.model.ForecastModel
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.WindSpeedUnit
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.WeatherAlertEvaluator
import com.savsir.skylayer.domain.model.WeatherAlertType
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherLevels
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.IOException

/*
 * A damaged file (e.g. power loss during a write) would otherwise throw on every read. The engine
 * and the app both read this at start-up, so that would be a crash loop only clearing the app's data
 * ends; starting over with defaults keeps everything running.
 */
private val Context.skyLayerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "skylayer_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { error ->
        Log.w(TAG, "preferences file was corrupt; starting from defaults", error)
        emptyPreferences()
    }
)

private const val TAG = "SkyLayerPrefs"

class SkyLayerPreferences(private val context: Context) {

    /**
     * Read errors (I/O) fall back to defaults instead of reaching collectors, whose coroutines
     * have no exception handler and would take the whole process down.
     */
    private val safeData: Flow<Preferences> = context.skyLayerDataStore.data.catch { error ->
        if (error !is IOException) throw error
        Log.w(TAG, "could not read preferences; using defaults", error)
        emit(emptyPreferences())
    }

    /** A failed write (disk full, I/O error) is logged and returns false rather than crashing the caller. */
    private suspend fun safeEdit(transform: suspend (MutablePreferences) -> Unit): Boolean =
        try {
            context.skyLayerDataStore.edit(transform)
            true
        } catch (error: IOException) {
            Log.w(TAG, "could not save preferences", error)
            false
        }

    private object Keys {
        val WALLPAPER_PATH = stringPreferencesKey("wallpaper_path")
        val MASK_PATH = stringPreferencesKey("mask_path")
        val HAS_SUBJECT_MASK = booleanPreferencesKey("has_subject_mask")
        val DEPTH_ENABLED = booleanPreferencesKey("depth_enabled")
        val SOURCE_MODE = stringPreferencesKey("source_mode")
        val PREVIEW_EFFECT = stringPreferencesKey("preview_effect")
        val PREVIEW_DAYLIGHT_MODE = stringPreferencesKey("preview_daylight_mode")
        val INTENSITY = floatPreferencesKey("intensity")
        val BATTERY_SAVER_ADAPTIVE = booleanPreferencesKey("battery_saver_adaptive")
        val SEED_COLOR = intPreferencesKey("seed_color")
        val WALLPAPER_VERSION = longPreferencesKey("wallpaper_version")
        val WALLPAPER_SCALE = floatPreferencesKey("wallpaper_scale")
        val WALLPAPER_OFFSET_X = floatPreferencesKey("wallpaper_offset_x")
        val WALLPAPER_OFFSET_Y = floatPreferencesKey("wallpaper_offset_y")
        val SKY_BACKGROUND = booleanPreferencesKey("sky_background")

        val WEATHER_EFFECT = stringPreferencesKey("weather_effect")
        val WEATHER_TEMP_C = doublePreferencesKey("weather_temp_c")
        val WEATHER_WIND_KMH = doublePreferencesKey("weather_wind_kmh")
        val WEATHER_CLOUD_COVER = intPreferencesKey("weather_cloud_cover")
        val WEATHER_IS_DAYLIGHT = booleanPreferencesKey("weather_is_daylight")
        val WEATHER_SUNRISE_MS = longPreferencesKey("weather_sunrise_ms")
        val WEATHER_SUNSET_MS = longPreferencesKey("weather_sunset_ms")
        val WEATHER_LOCATION_NAME = stringPreferencesKey("weather_location_name")
        val WEATHER_LAT = doublePreferencesKey("weather_lat")
        val WEATHER_LON = doublePreferencesKey("weather_lon")
        val WEATHER_UPDATED_AT = longPreferencesKey("weather_updated_at")
        val WEATHER_PROVIDER_USED = stringPreferencesKey("weather_provider_used")
        val WEATHER_WIND_DIRECTION = doublePreferencesKey("weather_wind_direction")
        val WEATHER_PRECIP_LEVEL = intPreferencesKey("weather_precip_level")
        val WEATHER_WIND_LEVEL = intPreferencesKey("weather_wind_level")
        val WEATHER_WIND_BLOWS_RIGHT = booleanPreferencesKey("weather_wind_blows_right")
        val WEATHER_CLOUD_LEVEL = intPreferencesKey("weather_cloud_level")
        val WEATHER_RAIN_ENDED_AT = longPreferencesKey("weather_rain_ended_at")
        val WEATHER_FROST_LEVEL = intPreferencesKey("weather_frost_level")
        val WEATHER_DUST_UG = doublePreferencesKey("weather_dust_ug")
        val WEATHER_DUST_LEVEL = intPreferencesKey("weather_dust_level")
        val WEATHER_HEAT_LEVEL = intPreferencesKey("weather_heat_level")
        val WEATHER_FEELS_LIKE_C = doublePreferencesKey("weather_feels_like_c")
        val WEATHER_HUMIDITY = intPreferencesKey("weather_humidity")
        val WEATHER_PRESSURE_HPA = doublePreferencesKey("weather_pressure_hpa")
        val WEATHER_WIND_GUSTS_KMH = doublePreferencesKey("weather_wind_gusts_kmh")
        val WEATHER_DEW_POINT_C = doublePreferencesKey("weather_dew_point_c")
        val WEATHER_VISIBILITY_M = doublePreferencesKey("weather_visibility_m")
        /** [WeatherForecast] as JSON, for the home screen widgets. */
        val WEATHER_FORECAST_JSON = stringPreferencesKey("weather_forecast_json")
        /** [SavedPlace] list as JSON, in page order. */
        val SAVED_PLACES_JSON = stringPreferencesKey("saved_places_json")
        /** [PlaceWeather] by [SavedPlace.id] as JSON; read by saved place pages and widgets bound to a place. */
        val PLACE_WEATHER_JSON = stringPreferencesKey("place_weather_json")
        /** Per-widget [SavedPlace.id] bindings by appWidgetId, as JSON. */
        val WIDGET_PLACES_JSON = stringPreferencesKey("widget_places_json")

        val LANGUAGE = stringPreferencesKey("language")
        val PROVIDER_TYPE = stringPreferencesKey("provider_type")
        val FORECAST_MODEL = stringPreferencesKey("forecast_model")
        val OWM_API_KEY = stringPreferencesKey("owm_api_key")
        val LOCATION_MODE = stringPreferencesKey("location_mode")
        val MANUAL_CITY_NAME = stringPreferencesKey("manual_city_name")
        val MANUAL_LAT = doublePreferencesKey("manual_lat")
        val MANUAL_LON = doublePreferencesKey("manual_lon")
        val SYNC_INTERVAL_MINUTES = longPreferencesKey("sync_interval_minutes")
        val TEMPERATURE_UNIT = stringPreferencesKey("temperature_unit")
        val WIND_SPEED_UNIT = stringPreferencesKey("wind_speed_unit")
        val PRESSURE_UNIT = stringPreferencesKey("pressure_unit")
        val PRECIPITATION_UNIT = stringPreferencesKey("precipitation_unit")
        val EFFECT_DURATION_SECONDS = intPreferencesKey("effect_duration_seconds")
        val REPLAY_ON_HOME_RETURN = booleanPreferencesKey("replay_on_home_return")
        val ENABLED_ALERTS = stringSetPreferencesKey("enabled_alerts")
        /** Minutes since midnight of the daily summary; missing when it is off. */
        val DAILY_SUMMARY_MINUTES = intPreferencesKey("daily_summary_minutes")
        val LAST_DAILY_SUMMARY_DATE = stringPreferencesKey("last_daily_summary_date")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START_MINUTES = intPreferencesKey("quiet_start_minutes")
        val QUIET_END_MINUTES = intPreferencesKey("quiet_end_minutes")
        val ALERT_THRESHOLDS_JSON = stringPreferencesKey("alert_thresholds_json")
        /** When each [WeatherAlertType] was last sent, as a JSON map of type name to epoch millis. */
        val ALERT_LAST_SENT_JSON = stringPreferencesKey("alert_last_sent_json")
        val WAS_LIVE_WALLPAPER_ACTIVE = booleanPreferencesKey("was_live_wallpaper_active")
        val LAST_KNOWN_UPDATE_TIME = longPreferencesKey("last_known_update_time")
        // Kept as a string key from the first version (stored "LOCK"); present = feature on
        val LOCK_SHIZUKU_TARGET = stringPreferencesKey("lock_shizuku_target")
        val LOCK_SHIZUKU_BOOT_COUNT = intPreferencesKey("lock_shizuku_boot_count")
    }

    val snapshotFlow: Flow<SkyLayerSnapshot> = safeData.map { prefs ->
        SkyLayerSnapshot(
            config = WallpaperConfig(
                wallpaperPath = prefs[Keys.WALLPAPER_PATH],
                maskPath = prefs[Keys.MASK_PATH],
                hasSubjectMask = prefs[Keys.HAS_SUBJECT_MASK] ?: false,
                depthEnabled = prefs[Keys.DEPTH_ENABLED] ?: true,
                sourceMode = enumOrDefault(prefs[Keys.SOURCE_MODE], EffectSourceMode.LIVE),
                previewEffectType = enumOrDefault(prefs[Keys.PREVIEW_EFFECT], WeatherEffectType.RAIN),
                previewDaylightMode = enumOrDefault(prefs[Keys.PREVIEW_DAYLIGHT_MODE], PreviewDaylightMode.AUTO),
                intensity = prefs[Keys.INTENSITY] ?: 0.72f,
                batterySaverAdaptive = prefs[Keys.BATTERY_SAVER_ADAPTIVE] ?: true,
                seedColorInt = prefs[Keys.SEED_COLOR],
                wallpaperVersion = prefs[Keys.WALLPAPER_VERSION] ?: 0L,
                wallpaperScale = prefs[Keys.WALLPAPER_SCALE] ?: 1f,
                wallpaperOffsetX = prefs[Keys.WALLPAPER_OFFSET_X] ?: 0f,
                wallpaperOffsetY = prefs[Keys.WALLPAPER_OFFSET_Y] ?: 0f,
                skyBackground = prefs[Keys.SKY_BACKGROUND] ?: false
            ),
            weather = WeatherState(
                effectType = enumOrDefault(prefs[Keys.WEATHER_EFFECT], WeatherEffectType.CLEAR_DAY),
                temperatureCelsius = prefs[Keys.WEATHER_TEMP_C] ?: 21.0,
                windSpeedKmh = prefs[Keys.WEATHER_WIND_KMH] ?: 8.0,
                cloudCoverPercent = prefs[Keys.WEATHER_CLOUD_COVER] ?: 10,
                isDaylight = prefs[Keys.WEATHER_IS_DAYLIGHT] ?: true,
                sunriseEpochMillis = prefs[Keys.WEATHER_SUNRISE_MS],
                sunsetEpochMillis = prefs[Keys.WEATHER_SUNSET_MS],
                locationName = prefs[Keys.WEATHER_LOCATION_NAME] ?: "",
                latitude = prefs[Keys.WEATHER_LAT],
                longitude = prefs[Keys.WEATHER_LON],
                updatedAtMillis = prefs[Keys.WEATHER_UPDATED_AT] ?: 0L,
                providerType = enumOrDefault(prefs[Keys.WEATHER_PROVIDER_USED], WeatherProviderType.OPEN_METEO),
                windDirectionDegrees = prefs[Keys.WEATHER_WIND_DIRECTION],
                precipitationLevel = prefs[Keys.WEATHER_PRECIP_LEVEL] ?: WeatherLevels.PRECIP_MODERATE,
                windLevel = prefs[Keys.WEATHER_WIND_LEVEL],
                windBlowsRight = prefs[Keys.WEATHER_WIND_BLOWS_RIGHT],
                cloudLevel = prefs[Keys.WEATHER_CLOUD_LEVEL],
                rainEndedAtMillis = prefs[Keys.WEATHER_RAIN_ENDED_AT],
                frostLevel = prefs[Keys.WEATHER_FROST_LEVEL],
                dustMicrograms = prefs[Keys.WEATHER_DUST_UG],
                dustLevel = prefs[Keys.WEATHER_DUST_LEVEL],
                heatLevel = prefs[Keys.WEATHER_HEAT_LEVEL],
                apparentTemperatureCelsius = prefs[Keys.WEATHER_FEELS_LIKE_C],
                relativeHumidityPercent = prefs[Keys.WEATHER_HUMIDITY],
                pressureHpa = prefs[Keys.WEATHER_PRESSURE_HPA],
                windGustsKmh = prefs[Keys.WEATHER_WIND_GUSTS_KMH],
                dewPointCelsius = prefs[Keys.WEATHER_DEW_POINT_C],
                visibilityMeters = prefs[Keys.WEATHER_VISIBILITY_M]
            ),
            settings = readUserSettings(prefs)
        )
    }.distinctUntilChanged()

    /** The last forecast for the widgets, or null before the first one (or if it cannot be read). */
    val forecastFlow: Flow<WeatherForecast?> = safeData
        .map { prefs -> prefs[Keys.WEATHER_FORECAST_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw?.let { runCatching { forecastJson.decodeFromString(WeatherForecast.serializer(), it) }.getOrNull() }
        }

    suspend fun saveForecast(forecast: WeatherForecast) {
        safeEdit { prefs ->
            prefs[Keys.WEATHER_FORECAST_JSON] = forecastJson.encodeToString(WeatherForecast.serializer(), forecast)
        }
    }

    /** The places kept beside the current location; empty when none (or if they cannot be read). */
    val savedPlacesFlow: Flow<List<SavedPlace>> = safeData
        .map { prefs -> prefs[Keys.SAVED_PLACES_JSON] }
        .distinctUntilChanged()
        .map { raw -> decodePlaces(raw) }

    /** The last weather of each saved place by [SavedPlace.id]; empty if it cannot be read. */
    val placeWeatherFlow: Flow<Map<String, PlaceWeather>> = safeData
        .map { prefs -> prefs[Keys.PLACE_WEATHER_JSON] }
        .distinctUntilChanged()
        .map { raw -> decodePlaceWeather(raw) }

    /** Per-widget [SavedPlace.id] bindings by appWidgetId; missing ids follow current location. */
    val widgetPlacesFlow: Flow<Map<Int, String>> = safeData
        .map { prefs -> prefs[Keys.WIDGET_PLACES_JSON] }
        .distinctUntilChanged()
        .map { raw -> decodeWidgetPlaces(raw) }

    suspend fun setWidgetPlace(appWidgetId: Int, placeId: String?) {
        safeEdit { prefs ->
            val current = decodeWidgetPlaces(prefs[Keys.WIDGET_PLACES_JSON]).toMutableMap()
            if (placeId == null) {
                current.remove(appWidgetId)
            } else {
                current[appWidgetId] = placeId
            }
            prefs[Keys.WIDGET_PLACES_JSON] = forecastJson.encodeToString(widgetPlacesSerializer, current)
        }
    }

    suspend fun removeWidgetPlaces(appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        safeEdit { prefs ->
            val current = decodeWidgetPlaces(prefs[Keys.WIDGET_PLACES_JSON]).toMutableMap()
            var changed = false
            for (id in appWidgetIds) {
                if (current.remove(id) != null) changed = true
            }
            if (changed) {
                prefs[Keys.WIDGET_PLACES_JSON] = forecastJson.encodeToString(widgetPlacesSerializer, current)
            }
        }
    }

    /** Changes the saved places and, in the same write, drops the weather and widget bindings of removed ones. */
    suspend fun updateSavedPlaces(transform: (List<SavedPlace>) -> List<SavedPlace>) {
        safeEdit { prefs ->
            val updated = transform(decodePlaces(prefs[Keys.SAVED_PLACES_JSON]))
            prefs[Keys.SAVED_PLACES_JSON] = forecastJson.encodeToString(placesSerializer, updated)
            val cache = SavedPlaces.pruneCache(decodePlaceWeather(prefs[Keys.PLACE_WEATHER_JSON]), updated)
            prefs[Keys.PLACE_WEATHER_JSON] = forecastJson.encodeToString(placeWeatherSerializer, cache)
            val validIds = updated.mapTo(HashSet()) { it.id }
            val widgetPlaces = decodeWidgetPlaces(prefs[Keys.WIDGET_PLACES_JSON])
            if (widgetPlaces.values.any { it !in validIds }) {
                val prunedWidgets = widgetPlaces.filterValues { it in validIds }
                prefs[Keys.WIDGET_PLACES_JSON] = forecastJson.encodeToString(widgetPlacesSerializer, prunedWidgets)
            }
        }
    }

    /**
     * Stores the weather of one saved place. Dropped when the place was removed while its weather
     * was being fetched, so the cache never outlives the list.
     */
    suspend fun savePlaceWeather(id: String, value: PlaceWeather) {
        safeEdit { prefs ->
            val places = decodePlaces(prefs[Keys.SAVED_PLACES_JSON])
            if (places.none { it.id == id }) return@safeEdit
            val cache = decodePlaceWeather(prefs[Keys.PLACE_WEATHER_JSON]) + (id to value)
            prefs[Keys.PLACE_WEATHER_JSON] = forecastJson.encodeToString(placeWeatherSerializer, cache)
        }
    }

    suspend fun updateWallpaperAssets(
        wallpaperPath: String,
        maskPath: String?,
        hasSubjectMask: Boolean,
        seedColorInt: Int?
    ): Boolean = safeEdit { prefs ->
        prefs[Keys.WALLPAPER_PATH] = wallpaperPath
        if (maskPath != null) {
            prefs[Keys.MASK_PATH] = maskPath
        } else {
            prefs.remove(Keys.MASK_PATH)
        }
        prefs[Keys.HAS_SUBJECT_MASK] = hasSubjectMask
        if (seedColorInt != null) {
            prefs[Keys.SEED_COLOR] = seedColorInt
        } else {
            prefs.remove(Keys.SEED_COLOR)
        }
        prefs[Keys.WALLPAPER_VERSION] = maxOf(
            System.currentTimeMillis(),
            (prefs[Keys.WALLPAPER_VERSION] ?: 0L) + 1L
        )
        prefs[Keys.WALLPAPER_SCALE] = 1f
        prefs[Keys.WALLPAPER_OFFSET_X] = 0f
        prefs[Keys.WALLPAPER_OFFSET_Y] = 0f
        // Picking a photo means wanting to see it
        prefs[Keys.SKY_BACKGROUND] = false
    }

    suspend fun updateConfig(transform: (WallpaperConfig) -> WallpaperConfig) {
        safeEdit { prefs ->
            val current = WallpaperConfig(
                wallpaperPath = prefs[Keys.WALLPAPER_PATH],
                maskPath = prefs[Keys.MASK_PATH],
                hasSubjectMask = prefs[Keys.HAS_SUBJECT_MASK] ?: false,
                depthEnabled = prefs[Keys.DEPTH_ENABLED] ?: true,
                sourceMode = enumOrDefault(prefs[Keys.SOURCE_MODE], EffectSourceMode.LIVE),
                previewEffectType = enumOrDefault(prefs[Keys.PREVIEW_EFFECT], WeatherEffectType.RAIN),
                previewDaylightMode = enumOrDefault(prefs[Keys.PREVIEW_DAYLIGHT_MODE], PreviewDaylightMode.AUTO),
                intensity = prefs[Keys.INTENSITY] ?: 0.72f,
                batterySaverAdaptive = prefs[Keys.BATTERY_SAVER_ADAPTIVE] ?: true,
                seedColorInt = prefs[Keys.SEED_COLOR],
                wallpaperVersion = prefs[Keys.WALLPAPER_VERSION] ?: 0L,
                wallpaperScale = prefs[Keys.WALLPAPER_SCALE] ?: 1f,
                wallpaperOffsetX = prefs[Keys.WALLPAPER_OFFSET_X] ?: 0f,
                wallpaperOffsetY = prefs[Keys.WALLPAPER_OFFSET_Y] ?: 0f,
                skyBackground = prefs[Keys.SKY_BACKGROUND] ?: false
            )
            val updated = transform(current)
            prefs[Keys.DEPTH_ENABLED] = updated.depthEnabled
            prefs[Keys.SOURCE_MODE] = updated.sourceMode.name
            prefs[Keys.PREVIEW_EFFECT] = updated.previewEffectType.name
            prefs[Keys.PREVIEW_DAYLIGHT_MODE] = updated.previewDaylightMode.name
            prefs[Keys.INTENSITY] = updated.intensity.coerceIn(0f, 1f)
            prefs[Keys.BATTERY_SAVER_ADAPTIVE] = updated.batterySaverAdaptive
            prefs[Keys.WALLPAPER_SCALE] = updated.wallpaperScale.coerceIn(1f, 3.5f)
            prefs[Keys.WALLPAPER_OFFSET_X] = updated.wallpaperOffsetX
            prefs[Keys.WALLPAPER_OFFSET_Y] = updated.wallpaperOffsetY
            prefs[Keys.SKY_BACKGROUND] = updated.skyBackground
        }
    }

    private fun MutablePreferences.writeWeatherState(weather: WeatherState) {
        this[Keys.WEATHER_EFFECT] = weather.effectType.name
        this[Keys.WEATHER_TEMP_C] = weather.temperatureCelsius
        this[Keys.WEATHER_WIND_KMH] = weather.windSpeedKmh
        this[Keys.WEATHER_CLOUD_COVER] = weather.cloudCoverPercent
        this[Keys.WEATHER_IS_DAYLIGHT] = weather.isDaylight
        putOrRemove(Keys.WEATHER_SUNRISE_MS, weather.sunriseEpochMillis)
        putOrRemove(Keys.WEATHER_SUNSET_MS, weather.sunsetEpochMillis)
        this[Keys.WEATHER_LOCATION_NAME] = weather.locationName
        putOrRemove(Keys.WEATHER_LAT, weather.latitude)
        putOrRemove(Keys.WEATHER_LON, weather.longitude)
        this[Keys.WEATHER_UPDATED_AT] = weather.updatedAtMillis
        this[Keys.WEATHER_PROVIDER_USED] = weather.providerType.name
        this[Keys.WEATHER_PRECIP_LEVEL] = weather.precipitationLevel
        putOrRemove(Keys.WEATHER_WIND_DIRECTION, weather.windDirectionDegrees)
        putOrRemove(Keys.WEATHER_WIND_LEVEL, weather.windLevel)
        putOrRemove(Keys.WEATHER_WIND_BLOWS_RIGHT, weather.windBlowsRight)
        putOrRemove(Keys.WEATHER_CLOUD_LEVEL, weather.cloudLevel)
        putOrRemove(Keys.WEATHER_RAIN_ENDED_AT, weather.rainEndedAtMillis)
        putOrRemove(Keys.WEATHER_FROST_LEVEL, weather.frostLevel)
        putOrRemove(Keys.WEATHER_DUST_UG, weather.dustMicrograms)
        putOrRemove(Keys.WEATHER_DUST_LEVEL, weather.dustLevel)
        putOrRemove(Keys.WEATHER_HEAT_LEVEL, weather.heatLevel)
        putOrRemove(Keys.WEATHER_FEELS_LIKE_C, weather.apparentTemperatureCelsius)
        putOrRemove(Keys.WEATHER_HUMIDITY, weather.relativeHumidityPercent)
        putOrRemove(Keys.WEATHER_PRESSURE_HPA, weather.pressureHpa)
        putOrRemove(Keys.WEATHER_WIND_GUSTS_KMH, weather.windGustsKmh)
        putOrRemove(Keys.WEATHER_DEW_POINT_C, weather.dewPointCelsius)
        putOrRemove(Keys.WEATHER_VISIBILITY_M, weather.visibilityMeters)
    }

    suspend fun saveWeatherState(weather: WeatherState) {
        safeEdit { prefs ->
            prefs.writeWeatherState(weather)
        }
    }

    suspend fun saveWeatherAndForecast(
        weather: WeatherState,
        forecast: WeatherForecast?,
        clearForecast: Boolean = false
    ) {
        safeEdit { prefs ->
            prefs.writeWeatherState(weather)
            when {
                forecast != null ->
                    prefs[Keys.WEATHER_FORECAST_JSON] =
                        forecastJson.encodeToString(WeatherForecast.serializer(), forecast)
                clearForecast ->
                    prefs.remove(Keys.WEATHER_FORECAST_JSON)
            }
        }
    }

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings) {
        safeEdit { prefs ->
            val current = readUserSettings(prefs)
            val updated = transform(current)
            prefs[Keys.LANGUAGE] = updated.language.name
            prefs[Keys.PROVIDER_TYPE] = updated.providerType.name
            prefs[Keys.FORECAST_MODEL] = updated.forecastModel.name
            prefs[Keys.OWM_API_KEY] = updated.openWeatherApiKey
            prefs[Keys.LOCATION_MODE] = updated.locationMode.name
            prefs[Keys.MANUAL_CITY_NAME] = updated.manualCityName
            if (updated.manualLatitude != null) {
                prefs[Keys.MANUAL_LAT] = updated.manualLatitude
            } else {
                prefs.remove(Keys.MANUAL_LAT)
            }
            if (updated.manualLongitude != null) {
                prefs[Keys.MANUAL_LON] = updated.manualLongitude
            } else {
                prefs.remove(Keys.MANUAL_LON)
            }
            prefs[Keys.SYNC_INTERVAL_MINUTES] = updated.syncInterval.minutes
            prefs[Keys.TEMPERATURE_UNIT] = updated.temperatureUnit.name
            prefs[Keys.WIND_SPEED_UNIT] = updated.windSpeedUnit.name
            prefs[Keys.PRESSURE_UNIT] = updated.pressureUnit.name
            prefs[Keys.PRECIPITATION_UNIT] = updated.precipitationUnit.name
            prefs[Keys.EFFECT_DURATION_SECONDS] = updated.effectDuration.seconds
            prefs[Keys.REPLAY_ON_HOME_RETURN] = updated.replayOnHomeReturn
            prefs[Keys.ENABLED_ALERTS] = updated.enabledAlerts.mapTo(HashSet()) { it.name }
            val summaryMinutes = updated.dailySummaryMinutes?.coerceIn(0, 24 * 60 - 1)
            if (summaryMinutes != null) {
                prefs[Keys.DAILY_SUMMARY_MINUTES] = summaryMinutes
            } else {
                prefs.remove(Keys.DAILY_SUMMARY_MINUTES)
            }
            prefs[Keys.QUIET_HOURS_ENABLED] = updated.quietHoursEnabled
            prefs[Keys.QUIET_START_MINUTES] = updated.quietStartMinutes.coerceIn(0, 24 * 60 - 1)
            prefs[Keys.QUIET_END_MINUTES] = updated.quietEndMinutes.coerceIn(0, 24 * 60 - 1)
            prefs[Keys.ALERT_THRESHOLDS_JSON] =
                forecastJson.encodeToString(AlertThresholds.serializer(), updated.alertThresholds)
        }
    }

    suspend fun getLastDailySummaryDate(): String? =
        safeData.first()[Keys.LAST_DAILY_SUMMARY_DATE]

    suspend fun setLastDailySummaryDate(isoDate: String) {
        safeEdit { prefs ->
            prefs[Keys.LAST_DAILY_SUMMARY_DATE] = isoDate
        }
    }

    /** When each alert type was last sent; types never sent (or no longer known) are missing. */
    suspend fun getAlertLastSent(): Map<WeatherAlertType, Long> =
        decodeAlertLastSent(safeData.first()[Keys.ALERT_LAST_SENT_JSON])
            .mapNotNull { (name, millis) -> alertTypeOrNull(name)?.let { it to millis } }
            .toMap()

    suspend fun markAlertsSent(types: Collection<WeatherAlertType>, atMillis: Long) {
        if (types.isEmpty()) return
        safeEdit { prefs ->
            val sent = decodeAlertLastSent(prefs[Keys.ALERT_LAST_SENT_JSON]).toMutableMap()
            types.forEach { sent[it.name] = atMillis }
            prefs[Keys.ALERT_LAST_SENT_JSON] = forecastJson.encodeToString(alertLastSentSerializer, sent)
        }
    }

    suspend fun getWallpaperRestoreState(): Pair<Boolean, Long> {
        val prefs = safeData.first()
        val wasActive = prefs[Keys.WAS_LIVE_WALLPAPER_ACTIVE] ?: false
        val lastUpdateTime = prefs[Keys.LAST_KNOWN_UPDATE_TIME] ?: 0L
        return wasActive to lastUpdateTime
    }

    suspend fun saveWallpaperRestoreState(wasActive: Boolean, lastUpdateTime: Long) {
        safeEdit { prefs ->
            prefs[Keys.WAS_LIVE_WALLPAPER_ACTIVE] = wasActive
            prefs[Keys.LAST_KNOWN_UPDATE_TIME] = lastUpdateTime
        }
    }

    suspend fun markLiveWallpaperActive() {
        safeEdit { prefs ->
            prefs[Keys.WAS_LIVE_WALLPAPER_ACTIVE] = true
        }
    }

    /** Whether the user turned on the Shizuku lock-screen wallpaper (ShizukuLockWallpaper). */
    suspend fun isLockShizukuEnabled(): Boolean =
        safeData.first()[Keys.LOCK_SHIZUKU_TARGET] != null

    suspend fun setLockShizukuEnabled(enabled: Boolean) {
        safeEdit { prefs ->
            if (enabled) prefs[Keys.LOCK_SHIZUKU_TARGET] = "LOCK"
            else prefs.remove(Keys.LOCK_SHIZUKU_TARGET)
        }
    }

    /** Settings.Global.BOOT_COUNT at the last successful lock-screen bind, or null. */
    suspend fun getLockShizukuBootCount(): Int? =
        safeData.first()[Keys.LOCK_SHIZUKU_BOOT_COUNT]

    suspend fun setLockShizukuBootCount(bootCount: Int?) {
        safeEdit { prefs ->
            if (bootCount == null) prefs.remove(Keys.LOCK_SHIZUKU_BOOT_COUNT)
            else prefs[Keys.LOCK_SHIZUKU_BOOT_COUNT] = bootCount
        }
    }

    private val forecastJson = Json { ignoreUnknownKeys = true }

    private val placesSerializer = ListSerializer(SavedPlace.serializer())
    private val placeWeatherSerializer = MapSerializer(String.serializer(), PlaceWeather.serializer())
    private val widgetPlacesSerializer = MapSerializer(Int.serializer(), String.serializer())

    private val alertLastSentSerializer = MapSerializer(String.serializer(), Long.serializer())

    private fun readUserSettings(prefs: Preferences): UserSettings = UserSettings(
        language = enumOrDefault(prefs[Keys.LANGUAGE], AppLanguage.SYSTEM),
        providerType = enumOrDefault(prefs[Keys.PROVIDER_TYPE], WeatherProviderType.OPEN_METEO),
        forecastModel = enumOrDefault(prefs[Keys.FORECAST_MODEL], ForecastModel.BEST_MATCH),
        openWeatherApiKey = prefs[Keys.OWM_API_KEY] ?: "",
        locationMode = enumOrDefault(prefs[Keys.LOCATION_MODE], LocationMode.GPS),
        manualCityName = prefs[Keys.MANUAL_CITY_NAME] ?: "",
        manualLatitude = prefs[Keys.MANUAL_LAT],
        manualLongitude = prefs[Keys.MANUAL_LON],
        syncInterval = SyncInterval.entries.firstOrNull {
            it.minutes == prefs[Keys.SYNC_INTERVAL_MINUTES]
        } ?: SyncInterval.ONE_HOUR,
        temperatureUnit = enumOrDefault(prefs[Keys.TEMPERATURE_UNIT], TemperatureUnit.CELSIUS),
        windSpeedUnit = enumOrDefault(prefs[Keys.WIND_SPEED_UNIT], WindSpeedUnit.KMH),
        pressureUnit = enumOrDefault(prefs[Keys.PRESSURE_UNIT], PressureUnit.HPA),
        precipitationUnit = enumOrDefault(prefs[Keys.PRECIPITATION_UNIT], PrecipitationUnit.MM),
        effectDuration = EffectDuration.fromSeconds(prefs[Keys.EFFECT_DURATION_SECONDS]),
        replayOnHomeReturn = prefs[Keys.REPLAY_ON_HOME_RETURN] ?: false,
        enabledAlerts = decodeAlertTypes(prefs[Keys.ENABLED_ALERTS]),
        dailySummaryMinutes = prefs[Keys.DAILY_SUMMARY_MINUTES]?.takeIf { it in 0 until 24 * 60 },
        quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: true,
        quietStartMinutes = prefs[Keys.QUIET_START_MINUTES]?.takeIf { it in 0 until 24 * 60 }
            ?: (WeatherAlertEvaluator.QUIET_START_HOUR * 60),
        quietEndMinutes = prefs[Keys.QUIET_END_MINUTES]?.takeIf { it in 0 until 24 * 60 }
            ?: (WeatherAlertEvaluator.QUIET_END_HOUR * 60),
        alertThresholds = decodeAlertThresholds(prefs[Keys.ALERT_THRESHOLDS_JSON])
    )

    private fun decodeAlertThresholds(raw: String?): AlertThresholds =
        raw?.let { runCatching { forecastJson.decodeFromString(AlertThresholds.serializer(), it) }.getOrNull() }
            ?: AlertThresholds()

    private fun decodeWidgetPlaces(raw: String?): Map<Int, String> =
        raw?.let { runCatching { forecastJson.decodeFromString(widgetPlacesSerializer, it) }.getOrNull() }.orEmpty()

    private fun decodeAlertLastSent(raw: String?): Map<String, Long> =
        raw?.let { runCatching { forecastJson.decodeFromString(alertLastSentSerializer, it) }.getOrNull() }.orEmpty()

    /** Stored alert names; names of types that no longer exist are dropped. */
    private fun decodeAlertTypes(raw: Set<String>?): Set<WeatherAlertType> =
        raw.orEmpty().mapNotNullTo(LinkedHashSet()) { alertTypeOrNull(it) }

    private fun alertTypeOrNull(name: String): WeatherAlertType? =
        WeatherAlertType.entries.firstOrNull { it.name == name }

    private fun decodePlaces(raw: String?): List<SavedPlace> =
        raw?.let { runCatching { forecastJson.decodeFromString(placesSerializer, it) }.getOrNull() }.orEmpty()

    private fun decodePlaceWeather(raw: String?): Map<String, PlaceWeather> =
        raw?.let { runCatching { forecastJson.decodeFromString(placeWeatherSerializer, it) }.getOrNull() }.orEmpty()

    private fun <T : Any> MutablePreferences.putOrRemove(key: Preferences.Key<T>, value: T?) {
        if (value != null) this[key] = value else remove(key)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
        if (raw == null) return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }
}
