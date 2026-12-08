package com.savsir.skylayer.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.ui.sheets.DepthBottomSheet
import com.savsir.skylayer.ui.sheets.EffectsBottomSheet
import com.savsir.skylayer.ui.sheets.HowToUseBottomSheet
import com.savsir.skylayer.ui.sheets.LocationBottomSheet
import com.savsir.skylayer.ui.sheets.PlacesBottomSheet
import com.savsir.skylayer.ui.settings.SettingsScreen
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The snapshot the Studio preview draws: [snapshot] at the day-flow slider's time of day, or as
 * is while the slider follows the clock.
 */
@Composable
fun rememberPreviewSnapshot(
    snapshot: SkyLayerSnapshot,
    previewTimeOfDayMinutes: Int?,
    utcOffsetSeconds: Int? = null
): SkyLayerSnapshot =
    remember(snapshot, previewTimeOfDayMinutes, utcOffsetSeconds) {
        if (previewTimeOfDayMinutes == null) {
            snapshot
        } else {
            val zone = utcOffsetSeconds?.let { ZoneOffset.ofTotalSeconds(it) } ?: ZoneId.systemDefault()
            val atMillis = LocalDate.now(zone)
                .atStartOfDay(zone)
                .plusMinutes(previewTimeOfDayMinutes.toLong())
                .toInstant()
                .toEpochMilli()
            snapshot.copy(clockOverrideMillis = atMillis)
        }
    }

/**
 * Bottom sheets and one-off messages, shared by the weather screen and the Studio so either can
 * open the location, settings or help sheets.
 */
@Composable
fun SkyLayerSheetHost(
    uiState: StudioUiState,
    snackbarHostState: SnackbarHostState,
    viewModel: StudioViewModel,
    onPickWallpaper: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundLocationPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    val resources = LocalResources.current
    val snapshot = uiState.snapshot
    val transient = uiState.transient
    val utcOffsetSeconds = uiState.forecast?.utcOffsetSeconds
    val previewSnapshot = rememberPreviewSnapshot(
        snapshot = snapshot,
        previewTimeOfDayMinutes = transient.previewTimeOfDayMinutes,
        utcOffsetSeconds = utcOffsetSeconds
    )

    LaunchedEffect(transient.transientMessageRes) {
        val msgRes = transient.transientMessageRes ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(resources.getString(msgRes))
        viewModel.clearMessage()
    }

    when (transient.activeSheet) {
        StudioSheet.EFFECTS -> {
            EffectsBottomSheet(
                config = snapshot.config,
                resolvedPreviewEffect = previewSnapshot.studioPreviewEffectType,
                previewTimeOfDayMinutes = transient.previewTimeOfDayMinutes,
                onPreviewTimeOfDayChanged = { viewModel.setPreviewTimeOfDay(it) },
                onDismiss = { viewModel.closeSheet() },
                onSourceModeChanged = { viewModel.setSourceMode(it) },
                onPreviewEffectSelected = { viewModel.setPreviewEffect(it) },
                onPreviewDaylightModeChanged = { viewModel.setPreviewDaylightMode(it) },
                onIntensityChanged = { viewModel.updateIntensity(it) },
                utcOffsetSeconds = utcOffsetSeconds
            )
        }
        StudioSheet.DEPTH -> {
            DepthBottomSheet(
                config = snapshot.config,
                onDismiss = { viewModel.closeSheet() },
                onDepthEnabledChanged = { viewModel.setDepthEnabled(it) },
                onPickWallpaper = onPickWallpaper
            )
        }
        StudioSheet.LOCATION -> {
            LocationBottomSheet(
                settings = snapshot.settings,
                weather = snapshot.weather,
                query = transient.cityQuery,
                results = transient.cityResults,
                isSearching = transient.isSearchingCities,
                hasSearched = transient.hasSearchedCities,
                searchFailed = transient.citySearchFailed,
                hasLocationPermission = transient.hasLocationPermission,
                hasBackgroundLocationPermission = transient.hasBackgroundLocationPermission,
                onDismiss = { viewModel.closeSheet() },
                onUseGps = { viewModel.setLocationModeGps() },
                onUseManualCity = { viewModel.setLocationModeManual() },
                onRequestLocationPermission = onRequestLocationPermission,
                onRequestBackgroundLocationPermission = onRequestBackgroundLocationPermission,
                onQueryChange = { q, lang -> viewModel.onCityQueryChanged(q, lang) },
                onSelectCity = { viewModel.selectManualCity(it) }
            )
        }
        // Full-screen page, drawn below
        StudioSheet.SETTINGS -> Unit
        StudioSheet.HOW_TO_USE -> {
            HowToUseBottomSheet(
                onDismiss = { viewModel.closeSheet() }
            )
        }
        StudioSheet.PLACES, StudioSheet.ADD_PLACE -> {
            PlacesBottomSheet(
                focusSearch = transient.activeSheet == StudioSheet.ADD_PLACE,
                currentLocationName = snapshot.weather.locationName.takeIf { it.isNotBlank() }
                    ?: snapshot.settings.manualCityName.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.studio_weather_unknown_location),
                currentWeather = snapshot.weather,
                places = uiState.savedPlaces,
                placeWeather = uiState.placeWeather,
                settings = snapshot.settings,
                query = transient.cityQuery,
                results = transient.cityResults,
                isSearching = transient.isSearchingCities,
                hasSearched = transient.hasSearchedCities,
                searchFailed = transient.citySearchFailed,
                onDismiss = { viewModel.closeSheet() },
                onOpenCurrentLocation = { viewModel.openSheet(StudioSheet.LOCATION) },
                onSelectPage = { viewModel.selectPlacePage(it) },
                onMovePlace = { id, delta -> viewModel.movePlaceById(id, delta) },
                onRemovePlace = { viewModel.removePlace(it) },
                onQueryChange = { q, lang -> viewModel.onCityQueryChanged(q, lang) },
                onAddPlace = { viewModel.addPlace(it) }
            )
        }
        null -> Unit
    }

    AnimatedVisibility(
        visible = transient.activeSheet == StudioSheet.SETTINGS,
        enter = slideInHorizontally { it / 4 } + fadeIn(),
        exit = slideOutHorizontally { it / 4 } + fadeOut()
    ) {
        SettingsScreen(
            settings = snapshot.settings,
            config = snapshot.config,
            snackbarHostState = snackbarHostState,
            onBack = { viewModel.closeSheet() },
            onLanguageChanged = { viewModel.setLanguage(it) },
            onProviderChanged = { viewModel.setProvider(it) },
            onSaveApiKey = { viewModel.saveOpenWeatherApiKey(it) },
            onForecastModelChanged = { viewModel.setForecastModel(it) },
            onCompareForecastModels = { viewModel.compareForecastModels() },
            onSyncIntervalChanged = { viewModel.setSyncInterval(it) },
            onTemperatureUnitChanged = { viewModel.setTemperatureUnit(it) },
            onWindSpeedUnitChanged = { viewModel.setWindSpeedUnit(it) },
            onPressureUnitChanged = { viewModel.setPressureUnit(it) },
            onPrecipitationUnitChanged = { viewModel.setPrecipitationUnit(it) },
            onEffectDurationChanged = { viewModel.setEffectDuration(it) },
            onReplayOnHomeReturnChanged = { viewModel.setReplayOnHomeReturn(it) },
            onBatterySaverChanged = { viewModel.setBatterySaverAdaptive(it) },
            canNotify = transient.canNotify,
            onAlertEnabledChanged = { type, enabled -> viewModel.setAlertEnabled(type, enabled) },
            canNotifySummary = transient.canNotifySummary,
            onDailySummaryChanged = { viewModel.setDailySummaryMinutes(it) },
            onQuietHoursChanged = { enabled, start, end -> viewModel.setQuietHours(enabled, start, end) },
            onAlertThresholdsChanged = { viewModel.setAlertThresholds(it) },
            onSendTestAlert = { viewModel.sendTestAlert() },
            onRequestNotificationPermission = onRequestNotificationPermission,
            onOpenAppSettings = onOpenAppSettings
        )
    }
}
