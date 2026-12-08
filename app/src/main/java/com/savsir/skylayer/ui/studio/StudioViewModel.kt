package com.savsir.skylayer.ui.studio

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.savsir.skylayer.R
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.data.local.StoredWallpaperResult
import com.savsir.skylayer.domain.model.AlertThresholds
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces
import com.savsir.skylayer.domain.model.PreviewDaylightMode
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.WindSpeedUnit
import com.savsir.skylayer.domain.model.WeatherAlertType
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.ForecastModel
import com.savsir.skylayer.domain.model.ModelComparison
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import com.savsir.skylayer.engine.lockscreen.ShizukuLockWallpaper
import com.savsir.skylayer.segmentation.SegmentationOutcome
import com.savsir.skylayer.worker.DailySummaryWorker
import com.savsir.skylayer.worker.WeatherSyncWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class StudioSheet {
    EFFECTS,
    DEPTH,
    LOCATION,
    SETTINGS,
    HOW_TO_USE,
    PLACES,

    /** The places sheet opened from the add button, its city search focused. */
    ADD_PLACE
}

data class StudioTransientState(
    val isSegmenting: Boolean = false,
    val isRefreshingWeather: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val hasBackgroundLocationPermission: Boolean = false,
    val activeSheet: StudioSheet? = null,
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
    val isOnline: Boolean = true,
    /** Saved places whose weather is being fetched right now. */
    val refreshingPlaceIds: Set<String> = emptySet(),
    /** Whether alert notifications would reach the user (permission, app and channel switches). */
    val canNotify: Boolean = true,
    /** Whether the daily summary would reach the user (permission, app and channel switches). */
    val canNotifySummary: Boolean = true
)

data class StudioUiState(
    val snapshot: SkyLayerSnapshot = SkyLayerSnapshot(),
    val transient: StudioTransientState = StudioTransientState(),
    /** Hours and days ahead for the weather screen; null before the first forecast. */
    val forecast: WeatherForecast? = null,
    /** Places shown as extra home pages after the current location, in page order. */
    val savedPlaces: List<SavedPlace> = emptyList(),
    /** Last weather of each saved place by [SavedPlace.id]; never the wallpaper's weather. */
    val placeWeather: Map<String, PlaceWeather> = emptyMap()
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SkyLayerApp
    private val container = app.container

    private val transientState = MutableStateFlow(
        StudioTransientState(
            hasLocationPermission = container.locationTracker.hasLocationPermission(),
            hasBackgroundLocationPermission = container.locationTracker.hasBackgroundLocationPermission(),
            canNotify = container.alertNotifier.canNotify(),
            canNotifySummary = container.alertNotifier.canNotifySummary()
        )
    )

    private var citySearchJob: Job? = null
    private var refreshJob: Job? = null
    private var wallpaperPickJob: Job? = null
    private var pendingWallpaperUri: Uri? = null
    private val placeRefreshJobs = mutableMapOf<String, Job>()

    private val _messages = Channel<Int>(Channel.BUFFERED)
    val messages: Flow<Int> = _messages.receiveAsFlow()

    private fun postMessage(@StringRes resId: Int) {
        _messages.trySend(resId)
    }

    private val pendingPageRequest = MutableStateFlow<Int?>(null)

    /** Pending home pager page to scroll to (0 is the current location), cleared once scrolled. */
    val pageRequests: StateFlow<Int?> = pendingPageRequest.asStateFlow()

    val uiState: StateFlow<StudioUiState> = combine(
        container.preferences.snapshotFlow,
        transientState,
        container.preferences.forecastFlow,
        container.preferences.savedPlacesFlow,
        container.preferences.placeWeatherFlow
    ) { snapshot, transient, forecast, places, placeWeather ->
        StudioUiState(
            snapshot = snapshot,
            transient = transient,
            forecast = forecast,
            savedPlaces = places,
            placeWeather = placeWeather
        )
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
     * Re-reads the location permissions and whether notifications are allowed. Called on every
     * resume as well, because the background permission is granted on the system settings page
     * (API 30+) or revoked there at any time, and notifications can be turned off there too.
     */
    fun refreshPermissionState() {
        val tracker = container.locationTracker
        transientState.update {
            it.copy(
                hasLocationPermission = tracker.hasLocationPermission(),
                hasBackgroundLocationPermission = tracker.hasBackgroundLocationPermission(),
                canNotify = container.alertNotifier.canNotify(),
                canNotifySummary = container.alertNotifier.canNotifySummary()
            )
        }
    }

    fun onWallpaperPicked(uri: Uri) {
        if (wallpaperPickJob?.isActive == true) {
            pendingWallpaperUri = uri
            return
        }
        pendingWallpaperUri = null
        wallpaperPickJob = viewModelScope.launch {
            transientState.update { it.copy(isSegmenting = true) }
            val storage = container.wallpaperStorage
            try {
                var nextUri: Uri? = uri
                while (nextUri != null) {
                    val activeUri = nextUri
                    pendingWallpaperUri = null
                    var imported: StoredWallpaperResult? = null
                    var segmentation: SegmentationOutcome? = null
                    var mlKitInFlight = false
                    try {
                        imported = storage.importWallpaperFromUri(activeUri)
                        if (pendingWallpaperUri != null) {
                            nextUri = pendingWallpaperUri
                            continue
                        }
                        mlKitInFlight = true
                        segmentation = container.subjectSegmenter.extractSubjectMask(imported.bitmap)
                        mlKitInFlight = false
                        if (pendingWallpaperUri != null) {
                            nextUri = pendingWallpaperUri
                            continue
                        }
                        val maskPath = if (segmentation.hasSubject && segmentation.maskBitmap != null) {
                            storage.saveSubjectMask(segmentation.maskBitmap)
                        } else {
                            null
                        }
                        // The new image and mask become visible together, in one preferences write
                        val saved = container.preferences.updateWallpaperAssets(
                            wallpaperPath = imported.wallpaperPath,
                            maskPath = maskPath,
                            hasSubjectMask = maskPath != null,
                            seedColorInt = imported.seedColorInt
                        )
                        if (!saved) throw IOException("Could not save wallpaper preferences")
                        postMessage(
                            if (maskPath != null) R.string.studio_depth_ready
                            else R.string.studio_depth_no_subject
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (pendingWallpaperUri == null) {
                            postMessage(R.string.studio_wallpaper_picker_error)
                        }
                    } finally {
                        // Do not recycle while ML Kit may still read the bitmap after coroutine cancellation
                        if (!mlKitInFlight) {
                            imported?.bitmap?.recycle()
                        }
                        segmentation?.maskBitmap?.recycle()
                    }
                    if (pendingWallpaperUri == null) {
                        val config = withContext(NonCancellable) {
                            runCatching { container.preferences.snapshotFlow.first().config }.getOrNull()
                        }
                        if (config != null) {
                            withContext(NonCancellable) {
                                runCatching { storage.deleteUnusedFiles(setOf(config.wallpaperPath, config.maskPath)) }
                            }
                        }
                    }
                    nextUri = pendingWallpaperUri
                }
            } finally {
                if (coroutineContext[Job] == wallpaperPickJob) {
                    transientState.update { it.copy(isSegmenting = false) }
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
                    transientState.update { it.copy(isRefreshingWeather = false) }
                    if (refresh.apiKeyRejected) {
                        postMessage(R.string.studio_owm_key_rejected)
                    }
                }
                .onFailure {
                    transientState.update { it.copy(isRefreshingWeather = false) }
                    postMessage(
                        if (container.connectivityObserver.isOnlineNow()) {
                            R.string.studio_weather_error
                        } else {
                            R.string.home_offline_refresh_failed
                        }
                    )
                }
        }
    }

    /**
     * Binds SkyLayer to the lock screen through Shizuku (see [ShizukuLockWallpaper]). The caller is
     * responsible for Shizuku install/permission; this only runs when it is already granted.
     */
    fun applyLockScreenViaShizuku() {
        viewModelScope.launch {
            postMessage(R.string.studio_lock_shizuku_applying)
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
            postMessage(msg)
            transientState.update {
                it.copy(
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
            transientState.update { it.copy(isLockShizukuEnabled = false) }
            postMessage(R.string.studio_lock_shizuku_removed)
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
        val startsSearch = sheet == StudioSheet.LOCATION || sheet == StudioSheet.PLACES ||
            sheet == StudioSheet.ADD_PLACE
        // Both sheets share the city search; each opens with an empty one, not the other's results
        if (startsSearch) citySearchJob?.cancel()
        transientState.update {
            if (startsSearch) {
                it.copy(
                    activeSheet = sheet,
                    cityQuery = "",
                    cityResults = emptyList(),
                    isSearchingCities = false,
                    hasSearchedCities = false,
                    citySearchFailed = false
                )
            } else {
                it.copy(activeSheet = sheet)
            }
        }
    }

    fun setPreviewTimeOfDay(minutes: Int?) {
        transientState.update { it.copy(previewTimeOfDayMinutes = minutes?.coerceIn(0, MINUTES_PER_DAY - 1)) }
    }

    fun closeSheet() {
        transientState.update { it.copy(activeSheet = null) }
    }

    fun setDepthEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.updateConfig { it.copy(depthEnabled = enabled) }
        }
    }

    /** Draws the sky of the hour instead of the photo; the photo stays stored for switching back. */
    fun setSkyBackground(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.updateConfig { it.copy(skyBackground = enabled) }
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
                    wallpaperScale = scale.coerceIn(
                        CssWeatherOverlayRenderer.MIN_WALLPAPER_SCALE,
                        CssWeatherOverlayRenderer.MAX_WALLPAPER_SCALE
                    ),
                    wallpaperOffsetX = offsetX,
                    wallpaperOffsetY = offsetY
                )
            }
        }
    }

    fun resetTuning() {
        transientState.update { it.copy(previewTimeOfDayMinutes = null) }
        viewModelScope.launch {
            container.preferences.updateConfig {
                it.copy(
                    sourceMode = EffectSourceMode.LIVE,
                    previewDaylightMode = PreviewDaylightMode.AUTO,
                    depthEnabled = true,
                    intensity = WallpaperConfig().intensity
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

    /** Switches the Open-Meteo model, then refetches the current weather and the saved places with it. */
    fun setForecastModel(model: ForecastModel) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(forecastModel = model) }
            refreshWeather()
            container.preferences.savedPlacesFlow.first().forEach { refreshPlace(it.id, force = true) }
        }
    }

    /** Every model's reading for the current spot, for the settings' comparison. */
    suspend fun compareForecastModels(): Result<ModelComparison> =
        container.weatherRepository.compareModels()

    fun saveOpenWeatherApiKey(apiKey: String) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(openWeatherApiKey = apiKey.trim()) }
            postMessage(R.string.settings_api_key_saved)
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

    fun setAlertEnabled(type: WeatherAlertType, enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.updateSettings {
                it.copy(enabledAlerts = if (enabled) it.enabledAlerts + type else it.enabledAlerts - type)
            }
        }
    }

    /** Turns the morning summary on at [minutesOfDay] (minutes since midnight), or off with null. */
    fun setDailySummaryMinutes(minutesOfDay: Int?) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(dailySummaryMinutes = minutesOfDay) }
            DailySummaryWorker.schedule(app, minutesOfDay, replace = true)
        }
    }

    fun setQuietHours(enabled: Boolean, startMinutes: Int, endMinutes: Int) {
        viewModelScope.launch {
            container.preferences.updateSettings {
                it.copy(
                    quietHoursEnabled = enabled,
                    quietStartMinutes = startMinutes,
                    quietEndMinutes = endMinutes
                )
            }
        }
    }

    fun setAlertThresholds(thresholds: AlertThresholds) {
        viewModelScope.launch {
            container.preferences.updateSettings { it.copy(alertThresholds = thresholds) }
        }
    }

    fun sendTestAlert() {
        viewModelScope.launch {
            val settings = container.preferences.snapshotFlow.first().settings
            if (container.alertNotifier.showTestNotification(settings)) {
                postMessage(R.string.settings_alerts_test_sent)
            }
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
            val displayName = city.displayName()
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

    /** Saves a city from the places sheet's search and fetches its weather; the sheet stays open. */
    fun addPlace(result: CitySearchResult) {
        val place = SavedPlaces.fromSearch(result)
        citySearchJob?.cancel()
        viewModelScope.launch {
            container.preferences.updateSavedPlaces { SavedPlaces.add(it, place) }
            transientState.update {
                it.copy(
                    cityQuery = "",
                    cityResults = emptyList(),
                    isSearchingCities = false,
                    hasSearchedCities = false,
                    citySearchFailed = false
                )
            }
            postMessage(R.string.places_added)
            refreshPlace(place.id)
        }
    }

    fun movePlaceById(id: String, delta: Int) {
        viewModelScope.launch {
            container.preferences.updateSavedPlaces { SavedPlaces.moveById(it, id, delta) }
        }
    }

    fun removePlace(id: String) {
        placeRefreshJobs.remove(id)?.cancel()
        transientState.update { it.copy(refreshingPlaceIds = it.refreshingPlaceIds - id) }
        viewModelScope.launch {
            container.preferences.updateSavedPlaces { SavedPlaces.remove(it, id) }
        }
    }

    /** Closes the places sheet and asks the home pager to show [page]. */
    fun selectPlacePage(page: Int) {
        closeSheet()
        pendingPageRequest.value = page
    }

    fun consumePageRequest() {
        pendingPageRequest.value = null
    }

    fun selectPlaceById(placeId: String?) {
        viewModelScope.launch {
            if (placeId == null) {
                pendingPageRequest.value = 0
            } else {
                val index = container.preferences.savedPlacesFlow.first()
                    .indexOfFirst { it.id == placeId }
                if (index >= 0) {
                    pendingPageRequest.value = index + 1
                }
            }
        }
    }

    /**
     * Fetches a saved place's weather into the places cache; the wallpaper and the widgets keep
     * following the current location. A refresh already running for the place is left to finish.
     */
    fun refreshPlace(id: String, force: Boolean = false) {
        if (!force && placeRefreshJobs[id]?.isActive == true) return
        placeRefreshJobs[id]?.cancel()
        placeRefreshJobs[id] = viewModelScope.launch {
            val place = container.preferences.savedPlacesFlow.first().firstOrNull { it.id == id }
                ?: return@launch
            transientState.update { it.copy(refreshingPlaceIds = it.refreshingPlaceIds + id) }
            try {
                val result = container.weatherRepository.refreshPlace(place)
                ensureActive()
                if (result.isFailure) {
                    postMessage(
                        if (container.connectivityObserver.isOnlineNow()) {
                            R.string.studio_weather_error
                        } else {
                            R.string.home_offline_refresh_failed
                        }
                    )
                }
            } finally {
                if (coroutineContext[Job] == placeRefreshJobs[id]) {
                    transientState.update { it.copy(refreshingPlaceIds = it.refreshingPlaceIds - id) }
                }
            }
        }
    }

    /** Refreshes a saved place when online and its weather is missing or older than half an hour. */
    fun refreshPlaceIfOld(id: String) {
        viewModelScope.launch {
            val cached = container.preferences.placeWeatherFlow.first()[id]
            val isOld = cached == null ||
                System.currentTimeMillis() - cached.weather.updatedAtMillis > PLACE_MAX_AGE_MS
            if (isOld && container.connectivityObserver.isOnlineNow()) {
                refreshPlace(id)
            }
        }
    }
}

/** A saved place's weather older than this is fetched again when its page is shown. */
private const val PLACE_MAX_AGE_MS = 30 * 60_000L

/** Range of the Studio's day-flow slider. */
const val MINUTES_PER_DAY = 24 * 60
