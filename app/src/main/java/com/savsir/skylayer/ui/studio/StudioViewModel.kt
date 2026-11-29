package com.savsir.skylayer.ui.studio

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.savsir.skylayer.R
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.PreviewDaylightMode
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.WindSpeedUnit
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.engine.lockscreen.ShizukuLockWallpaper
import com.savsir.skylayer.worker.WeatherSyncWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class StudioSheet {
    EFFECTS,
    DEPTH,
    LOCATION,
    SETTINGS,
    HOW_TO_USE
}

data class StudioTransientState(
    val isSegmenting: Boolean = false,
    val isRefreshingWeather: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val hasBackgroundLocationPermission: Boolean = false,
    val activeSheet: StudioSheet? = null,
    @param:StringRes val transientMessageRes: Int? = null,
    val cityQuery: String = "",
    val cityResults: List<CitySearchResult> = emptyList(),
    val isSearchingCities: Boolean = false,
    val hasSearchedCities: Boolean = false,
    val citySearchFailed: Boolean = false,
    val isLockShizukuEnabled: Boolean = false,
    /**
     * Time of day (minutes since midnight) the Studio preview is drawn at, from the day-flow
     * slider; null follows the clock. Only the preview: never stored, never on the wallpaper.
     */
    val previewTimeOfDayMinutes: Int? = null,
    val isOnline: Boolean = true
)

data class StudioUiState(
    val snapshot: SkyLayerSnapshot = SkyLayerSnapshot(),
    val transient: StudioTransientState = StudioTransientState(),
    /** Hours and days ahead for the weather screen; null before the first forecast. */
    val forecast: WeatherForecast? = null
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SkyLayerApp
    private val container = app.container

    private val transientState = MutableStateFlow(
        StudioTransientState(
            hasLocationPermission = container.locationTracker.hasLocationPermission(),
            hasBackgroundLocationPermission = container.locationTracker.hasBackgroundLocationPermission()
        )
    )

    private var citySearchJob: Job? = null
    private var refreshJob: Job? = null

    val uiState: StateFlow<StudioUiState> = combine(
        container.preferences.snapshotFlow,
        transientState,
        container.preferences.forecastFlow
    ) { snapshot, transient, forecast ->
        StudioUiState(snapshot = snapshot, transient = transient, forecast = forecast)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StudioUiState(transient = transientState.value)
    )

    init {
        viewModelScope.launch {
            container.connectivityObserver.isOnline.collect { online ->
                transientState.update { it.copy(isOnline = online) }
            }
        }
        viewModelScope.launch {
            val settings = container.preferences.snapshotFlow.first().settings
            val canUseGps = settings.locationMode == LocationMode.GPS &&
                container.locationTracker.hasLocationPermission()
            val hasManualCity = settings.locationMode == LocationMode.MANUAL_CITY &&
                settings.manualLatitude != null && settings.manualLongitude != null
            if (canUseGps || hasManualCity) {
                refreshWeather()
            }
        }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        refreshPermissionState()
        if (granted) {
            setLocationModeGps()
        }
    }

    /**
     * Re-reads the location permissions. Called on every resume as well, because the background
     * permission is granted on the system settings page (API 30+) or revoked there at any time.
     */
    fun refreshPermissionState() {
        val tracker = container.locationTracker
        transientState.update {
            it.copy(
                hasLocationPermission = tracker.hasLocationPermission(),
                hasBackgroundLocationPermission = tracker.hasBackgroundLocationPermission()
            )
        }
    }

    fun onWallpaperPicked(uri: Uri) {
        viewModelScope.launch {
            transientState.update { it.copy(isSegmenting = true, transientMessageRes = null) }
            val storage = container.wallpaperStorage
            runCatching {
                val imported = storage.importWallpaperFromUri(uri)
                val segmentation = container.subjectSegmenter.extractSubjectMask(imported.bitmap)
                val maskPath = if (segmentation.hasSubject && segmentation.maskBitmap != null) {
                    storage.saveSubjectMask(segmentation.maskBitmap)
                } else {
                    null
                }
                imported.bitmap.recycle()
                segmentation.maskBitmap?.recycle()

                // The new image and mask become visible together, in one preferences write
                container.preferences.updateWallpaperAssets(
                    wallpaperPath = imported.wallpaperPath,
                    maskPath = maskPath,
                    hasSubjectMask = maskPath != null,
                    seedColorInt = imported.seedColorInt
                )
                maskPath != null
            }.also {
                // Success: drops the previous wallpaper. Failure: drops the half-written import.
                val config = container.preferences.snapshotFlow.first().config
                runCatching { storage.deleteUnusedFiles(setOf(config.wallpaperPath, config.maskPath)) }
            }.onSuccess { hasSubject ->
                transientState.update {
                    it.copy(
                        isSegmenting = false,
                        transientMessageRes = if (hasSubject) {
                            R.string.studio_depth_ready
                        } else {
                            R.string.studio_depth_no_subject
                        }
                    )
                }
            }.onFailure {
                transientState.update {
                    it.copy(
                        isSegmenting = false,
                        transientMessageRes = R.string.studio_wallpaper_picker_error
                    )
                }
            }
        }
    }

    /**
     * Latest request wins: a refresh started while another runs (e.g. right after a provider or
     * city change) cancels the older one, so a stale result cannot end the spinner of the newer
     * one or overwrite its data.
     */
    fun refreshWeather() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            transientState.update { it.copy(isRefreshingWeather = true) }
            val result = container.weatherRepository.refreshWeather()
            ensureActive()
            result
                .onSuccess { refresh ->
                    transientState.update {
                        it.copy(
                            isRefreshingWeather = false,
                            transientMessageRes = if (refresh.apiKeyRejected) {
                                R.string.studio_owm_key_rejected
                            } else {
                                it.transientMessageRes
                            }
                        )
                    }
                }
                .onFailure {
                    transientState.update {
                        it.copy(
                            isRefreshingWeather = false,
                            transientMessageRes = if (container.connectivityObserver.isOnlineNow()) {
                                R.string.studio_weather_error
                            } else {
                                R.string.home_offline_refresh_failed
                            }
                        )
                    }
                }
        }
    }

    /**
     * Binds SkyLayer to the lock screen through Shizuku (see [ShizukuLockWallpaper]). The caller is
     * responsible for Shizuku install/permission; this only runs when it is already granted.
     */
    fun applyLockScreenViaShizuku() {
        viewModelScope.launch {
            transientState.update { it.copy(transientMessageRes = R.string.studio_lock_shizuku_applying) }
            val result = withContext(Dispatchers.IO) { ShizukuLockWallpaper.apply(app) }
            if (result is ShizukuLockWallpaper.Result.Success) {
                ShizukuLockWallpaper.markApplied(app, container.preferences)
            }
            val msg = when (result) {
                ShizukuLockWallpaper.Result.Success -> R.string.studio_lock_shizuku_done
                ShizukuLockWallpaper.Result.ShizukuUnavailable -> R.string.studio_lock_shizuku_unavailable
                ShizukuLockWallpaper.Result.PermissionDenied -> R.string.studio_lock_shizuku_denied
                is ShizukuLockWallpaper.Result.Failed -> R.string.studio_lock_shizuku_error
            }
            transientState.update {
                it.copy(
                    transientMessageRes = msg,
                    isLockShizukuEnabled = it.isLockShizukuEnabled ||
                        result is ShizukuLockWallpaper.Result.Success
                )
            }
        }
    }

    /** Turns the Shizuku lock-screen wallpaper off and lets the lock screen follow the home screen. */
    fun removeLockScreenViaShizuku() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ShizukuLockWallpaper.remove(app, container.preferences) }
            transientState.update {
                it.copy(isLockShizukuEnabled = false, transientMessageRes = R.string.studio_lock_shizuku_removed)
            }
        }
    }

    /**
     * Called on every resume: re-binds the lock wallpaper after a reboot, or switches the feature
     * off when the user replaced it (see [ShizukuLockWallpaper.reassertIfNeeded]).
     */
    fun reassertLockScreen() {
        viewModelScope.launch {
            val enabled = withContext(Dispatchers.IO) {
                ShizukuLockWallpaper.reassertIfNeeded(app, container.preferences)
            }
            transientState.update { it.copy(isLockShizukuEnabled = enabled) }
        }
    }

    fun openSheet(sheet: StudioSheet) {
        transientState.update { it.copy(activeSheet = sheet) }
    }

    fun setPreviewTimeOfDay(minutes: Int?) {
        transientState.update { it.copy(previewTimeOfDayMinutes = minutes?.coerceIn(0, MINUTES_PER_DAY - 1)) }
    }

    fun closeSheet() {
        transientState.update { it.copy(activeSheet = null) }
    }

    fun clearMessage() {
        transientState.update { it.copy(transientMessageRes = null) }
    }

    fun setDepthEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.updateConfig { it.copy(depthEnabled = enabled) }
        }
    }

    fun setSourceMode(mode: EffectSourceMode) {
        viewModelScope.launch {
            container.preferences.updateConfig { it.copy(sourceMode = mode) }
        }
    }

    fun setPreviewEffect(effectType: WeatherEffectType) {
        viewModelScope.launch {
            container.preferences.updateConfig { cfg ->
                val updatedDaylightMode = when (effectType) {
                    WeatherEffectType.CLEAR_DAY -> PreviewDaylightMode.DAY
                    WeatherEffectType.CLEAR_NIGHT -> PreviewDaylightMode.NIGHT
                    else -> cfg.previewDaylightMode
                }
                cfg.copy(
                    sourceMode = EffectSourceMode.PREVIEW,
                    previewEffectType = effectType,
                    previewDaylightMode = updatedDaylightMode
                )
            }
        }
    }

    fun setPreviewDaylightMode(mode: PreviewDaylightMode) {
        viewModelScope.launch {
            container.preferences.updateConfig { cfg ->
                cfg.copy(
                    sourceMode = EffectSourceMode.PREVIEW,
                    previewDaylightMode = mode
                )
            }
        }
    }

    fun updateIntensity(value: Float) {
        viewModelScope.launch {
            container.preferences.updateConfig { it.copy(intensity = value) }
        }
    }

    fun updateWallpaperTransform(scale: Float, offsetX: Float, offsetY: Float) {
        viewModelScope.launch {
            container.preferences.updateConfig {
                it.copy(
                    wallpaperScale = scale.coerceIn(1f, 3.5f),
                    wallpaperOffsetX = offsetX,
                    wallpaperOffsetY = offsetY
                )
            }
        }
    }

    fun resetTuning() {
        viewModelScope.launch {
            container.preferences.updateConfig {
                it.copy(
                    sourceMode = EffectSourceMode.LIVE,
                    previewDaylightMode = PreviewDaylightMode.AUTO,
                    depthEnabled = true,
                    intensity = 0.72f
                )
            }
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(language = language) }
            SkyLayerApp.applyAppLanguage(language)
        }
    }

    fun setProvider(provider: WeatherProviderType) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(providerType = provider) }
            refreshWeather()
        }
    }

    fun saveOpenWeatherApiKey(apiKey: String) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(openWeatherApiKey = apiKey.trim()) }
            transientState.update { it.copy(transientMessageRes = R.string.settings_api_key_saved) }
            refreshWeather()
        }
    }

    fun setSyncInterval(interval: SyncInterval) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(syncInterval = interval) }
            WeatherSyncWorker.schedule(app, interval)
        }
    }

    fun setTemperatureUnit(unit: TemperatureUnit) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(temperatureUnit = unit) }
        }
    }

    fun setWindSpeedUnit(unit: WindSpeedUnit) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(windSpeedUnit = unit) }
        }
    }

    fun setPressureUnit(unit: PressureUnit) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(pressureUnit = unit) }
        }
    }

    fun setPrecipitationUnit(unit: PrecipitationUnit) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(precipitationUnit = unit) }
        }
    }

    fun setBatterySaverAdaptive(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.updateConfig { it.copy(batterySaverAdaptive = enabled) }
        }
    }

    fun setEffectDuration(duration: EffectDuration) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(effectDuration = duration) }
        }
    }

    fun setReplayOnHomeReturn(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(replayOnHomeReturn = enabled) }
        }
    }

    fun setLocationModeGps() {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(locationMode = LocationMode.GPS) }
            refreshWeather()
        }
    }

    fun setLocationModeManual() {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(locationMode = LocationMode.MANUAL_CITY) }
            refreshWeather()
        }
    }

    fun onCityQueryChanged(query: String, languageTag: String) {
        transientState.update { it.copy(cityQuery = query, citySearchFailed = false) }
        citySearchJob?.cancel()
        if (query.trim().length < 2) {
            transientState.update {
                it.copy(
                    cityResults = emptyList(),
                    isSearchingCities = false,
                    hasSearchedCities = false
                )
            }
            return
        }
        citySearchJob = viewModelScope.launch {
            delay(350L)
            transientState.update { it.copy(isSearchingCities = true, citySearchFailed = false) }
            container.weatherRepository.searchCities(query, languageTag)
                .onSuccess { results ->
                    transientState.update {
                        it.copy(
                            cityResults = results,
                            isSearchingCities = false,
                            hasSearchedCities = true
                        )
                    }
                }
                .onFailure {
                    transientState.update {
                        it.copy(
                            cityResults = emptyList(),
                            isSearchingCities = false,
                            hasSearchedCities = true,
                            citySearchFailed = true
                        )
                    }
                }
        }
    }

    fun selectManualCity(city: CitySearchResult) {
        viewModelScope.launch {
            val displayName = if (city.country.isNotBlank()) {
                "${city.name}, ${city.country}"
            } else {
                city.name
            }
            container.preferences.updateSettings {
                it.copy(
                    locationMode = LocationMode.MANUAL_CITY,
                    manualCityName = displayName,
                    manualLatitude = city.latitude,
                    manualLongitude = city.longitude
                )
            }
            transientState.update { it.copy(activeSheet = null) }
            refreshWeather()
        }
    }
}

/** Range of the Studio's day-flow slider. */
const val MINUTES_PER_DAY = 24 * 60
