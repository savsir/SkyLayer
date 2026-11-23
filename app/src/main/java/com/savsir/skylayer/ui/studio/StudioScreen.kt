package com.savsir.skylayer.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.ui.components.WeatherPreviewSurface
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.sheets.DepthBottomSheet
import com.savsir.skylayer.ui.sheets.EffectsBottomSheet
import com.savsir.skylayer.ui.sheets.HowToUseBottomSheet
import com.savsir.skylayer.ui.sheets.LocationBottomSheet
import com.savsir.skylayer.ui.sheets.SettingsBottomSheet
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StudioScreen(
    uiState: StudioUiState,
    wallpaperStorage: WallpaperStorage,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundLocationPermission: () -> Unit,
    onApplyLockScreen: () -> Unit,
    viewModel: StudioViewModel
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val snapshot = uiState.snapshot
    val transient = uiState.transient
    // The day-flow slider moves only the preview's clock: light phase, day/night and moon
    val previewSnapshot = remember(snapshot, transient.previewTimeOfDayMinutes) {
        val minutes = transient.previewTimeOfDayMinutes
        if (minutes == null) {
            snapshot
        } else {
            val atMillis = LocalDate.now()
                .atStartOfDay(ZoneId.systemDefault())
                .plusMinutes(minutes.toLong())
                .toInstant()
                .toEpochMilli()
            snapshot.copy(clockOverrideMillis = atMillis)
        }
    }

    LaunchedEffect(transient.transientMessageRes) {
        val msgRes = transient.transientMessageRes ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(context.getString(msgRes))
        viewModel.clearMessage()
    }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed CSS-style Canvas live preview with pinch-zoom & pan
        WeatherPreviewSurface(
            snapshot = previewSnapshot,
            wallpaperStorage = wallpaperStorage,
            modifier = Modifier.fillMaxSize(),
            isThrottled = transient.activeSheet != null,
            onTransformCommitted = { scale, offX, offY ->
                viewModel.updateWallpaperTransform(scale, offX, offY)
            }
        )

        // Top Expressive Weather Pill & optional GPS permission prompt
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            WeatherStatusPill(
                snapshot = snapshot,
                isRefreshing = transient.isRefreshingWeather,
                onClickPill = { viewModel.openSheet(StudioSheet.LOCATION) },
                onClickModeBadge = { viewModel.openSheet(StudioSheet.EFFECTS) },
                onRefresh = { viewModel.refreshWeather() }
            )

            AnimatedVisibility(
                visible = !transient.hasLocationPermission &&
                    snapshot.settings.locationMode == LocationMode.GPS,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut()
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    tonalElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.studio_location_permission_needed),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = onRequestLocationPermission) {
                            Text(text = stringResource(R.string.studio_grant_permission))
                        }
                    }
                }
            }
        }

        // Empty canvas prompt OR depth segmentation progress
        AnimatedVisibility(
            visible = snapshot.config.wallpaperPath == null && !transient.isSegmenting,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 28.dp)
        ) {
            Card(
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.studio_empty_title),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.studio_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = onPickWallpaper) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                        Text(text = stringResource(R.string.studio_empty_cta))
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = transient.isSegmenting,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LoadingIndicator(modifier = Modifier.size(26.dp))
                    Text(
                        text = stringResource(R.string.studio_processing_depth),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }

        // Bottom Expressive Controls: Snackbar + SplitButtonLayout + HorizontalFloatingToolbar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SnackbarHost(hostState = snackbarHostState)

            var splitMenuExpanded by remember { mutableStateOf(false) }

            Box {
                SplitButtonLayout(
                    leadingButton = {
                        SplitButtonDefaults.LeadingButton(onClick = onApplyWallpaper) {
                            Icon(
                                imageVector = Icons.Rounded.Wallpaper,
                                contentDescription = null,
                                modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize)
                            )
                            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                            Text(text = stringResource(R.string.studio_apply_wallpaper))
                        }
                    },
                    trailingButton = {
                        SplitButtonDefaults.TrailingButton(
                            checked = splitMenuExpanded,
                            onCheckedChange = { splitMenuExpanded = it }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.studio_apply_more_options)
                            )
                        }
                    }
                )

                DropdownMenu(
                    expanded = splitMenuExpanded,
                    onDismissRequest = { splitMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.studio_lock_shizuku_apply)) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Rounded.ScreenLockPortrait, contentDescription = null)
                        },
                        onClick = {
                            splitMenuExpanded = false
                            onApplyLockScreen()
                        }
                    )
                    if (transient.isLockShizukuEnabled) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.studio_lock_shizuku_remove)) },
                            leadingIcon = {
                                Icon(imageVector = Icons.Rounded.LockOpen, contentDescription = null)
                            },
                            onClick = {
                                splitMenuExpanded = false
                                viewModel.removeLockScreenViaShizuku()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.studio_refresh_weather)) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null)
                        },
                        onClick = {
                            splitMenuExpanded = false
                            viewModel.refreshWeather()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.studio_reset_defaults)) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Rounded.RestartAlt, contentDescription = null)
                        },
                        onClick = {
                            splitMenuExpanded = false
                            viewModel.resetTuning()
                        }
                    )
                    if (snapshot.config.wallpaperPath != null) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.studio_reset_wallpaper_transform)) },
                            leadingIcon = {
                                Icon(imageVector = Icons.Rounded.Wallpaper, contentDescription = null)
                            },
                            onClick = {
                                splitMenuExpanded = false
                                viewModel.updateWallpaperTransform(1f, 0f, 0f)
                            }
                        )
                    }
                }
            }

            val depthActive = snapshot.config.depthEnabled && snapshot.config.hasSubjectMask

            HorizontalFloatingToolbar(
                expanded = true,
                content = {
                    IconButton(onClick = onPickWallpaper) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = stringResource(R.string.studio_pick_wallpaper)
                        )
                    }
                    IconButton(
                        onClick = { viewModel.openSheet(StudioSheet.DEPTH) },
                        colors = if (depthActive) {
                            IconButtonDefaults.filledTonalIconButtonColors()
                        } else {
                            IconButtonDefaults.iconButtonColors()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = stringResource(R.string.studio_depth_toggle)
                        )
                    }
                    IconButton(onClick = { viewModel.openSheet(StudioSheet.SETTINGS) }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.studio_settings)
                        )
                    }
                    IconButton(onClick = { viewModel.openSheet(StudioSheet.HOW_TO_USE) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = stringResource(R.string.studio_how_to_use)
                        )
                    }
                }
            )
        }
        }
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
                onIntensityChanged = { viewModel.updateIntensity(it) }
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
        StudioSheet.SETTINGS -> {
            SettingsBottomSheet(
                settings = snapshot.settings,
                config = snapshot.config,
                onDismiss = { viewModel.closeSheet() },
                onLanguageChanged = { viewModel.setLanguage(it) },
                onProviderChanged = { viewModel.setProvider(it) },
                onSaveApiKey = { viewModel.saveOpenWeatherApiKey(it) },
                onSyncIntervalChanged = { viewModel.setSyncInterval(it) },
                onTemperatureUnitChanged = { viewModel.setTemperatureUnit(it) },
                onEffectDurationChanged = { viewModel.setEffectDuration(it) },
                onReplayOnHomeReturnChanged = { viewModel.setReplayOnHomeReturn(it) },
                onBatterySaverChanged = { viewModel.setBatterySaverAdaptive(it) }
            )
        }
        StudioSheet.HOW_TO_USE -> {
            HowToUseBottomSheet(
                onDismiss = { viewModel.closeSheet() }
            )
        }
        null -> Unit
    }
}

/** Weather older than this many sync intervals is marked as outdated in the pill. */
private const val STALE_AFTER_MISSED_SYNCS = 3

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WeatherStatusPill(
    snapshot: com.savsir.skylayer.domain.model.SkyLayerSnapshot,
    isRefreshing: Boolean,
    onClickPill: () -> Unit,
    onClickModeBadge: () -> Unit,
    onRefresh: () -> Unit
) {
    val activeEffect = snapshot.studioPreviewEffectType
    val weather = snapshot.weather
    val tempC = weather.temperatureCelsius
    // Never fetched: the stored values are only placeholders, so do not present them as weather
    val hasWeatherData = weather.updatedAtMillis > 0L
    // Several missed syncs in a row (offline, no location): say the data is old
    val isStale = hasWeatherData &&
        System.currentTimeMillis() - weather.updatedAtMillis >
        snapshot.settings.syncInterval.minutes * STALE_AFTER_MISSED_SYNCS * 60_000L
    val tempText = when {
        !hasWeatherData -> stringResource(R.string.studio_temperature_unknown)
        snapshot.settings.temperatureUnit == TemperatureUnit.CELSIUS ->
            stringResource(R.string.studio_temperature_celsius, tempC.roundToInt())
        else -> {
            val tempF = (tempC * 9.0 / 5.0 + 32.0).roundToInt()
            stringResource(R.string.studio_temperature_fahrenheit, tempF)
        }
    }
    val effectLabel = stringResource(activeEffect.labelRes)
    val conditionText = if (isStale) {
        stringResource(R.string.studio_weather_stale_format, effectLabel)
    } else {
        effectLabel
    }

    val locationLabel = weather.locationName.takeIf { it.isNotBlank() }
        ?: snapshot.settings.manualCityName.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.studio_weather_unknown_location)

    val modeBadge = if (snapshot.config.sourceMode == EffectSourceMode.LIVE) {
        stringResource(R.string.studio_live_badge)
    } else {
        stringResource(R.string.studio_preview_badge)
    }

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 6.dp,
        modifier = Modifier.clickable(onClick = onClickPill)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = activeEffect.iconVector(),
                contentDescription = stringResource(activeEffect.labelRes),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = locationLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tempText,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (hasWeatherData && !isStale) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = conditionText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = CircleShape,
                        color = if (snapshot.config.sourceMode == EffectSourceMode.LIVE) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                        modifier = Modifier.clickable(onClick = onClickModeBadge)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            if (snapshot.config.sourceMode == EffectSourceMode.LIVE) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(11.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Text(
                                text = modeBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (snapshot.config.sourceMode == EffectSourceMode.LIVE) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                }
                            )
                        }
                    }
                }
            }
            if (isRefreshing) {
                LoadingIndicator(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .size(24.dp)
                )
            } else {
                IconButton(
                    onClick = onRefresh,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.studio_refresh_weather),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
