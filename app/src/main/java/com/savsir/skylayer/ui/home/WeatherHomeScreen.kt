package com.savsir.skylayer.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.DataFreshness
import com.savsir.skylayer.domain.model.Freshness
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.ui.studio.StudioSheet
import com.savsir.skylayer.ui.studio.StudioUiState
import com.savsir.skylayer.ui.studio.StudioViewModel
import com.savsir.skylayer.ui.format.UnitFormat
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.ZoneOffset

/** Hours in the hourly strip after the current one. */
private const val HOURS_AHEAD = 24

/** Days in the daily list, today included. */
private const val DAYS_SHOWN = 7

/**
 * The app's main screen: today's weather at the chosen place, the hours and week ahead and the
 * details, with the live wallpaper studio one tap away.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WeatherHomeScreen(
    uiState: StudioUiState,
    wallpaperStorage: WallpaperStorage,
    snackbarHostState: SnackbarHostState,
    viewModel: StudioViewModel,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit,
    onRequestLocationPermission: () -> Unit
) {
    val snapshot = uiState.snapshot
    val transient = uiState.transient
    val weather = snapshot.weather
    val forecast = uiState.forecast
    val unit = snapshot.settings.temperatureUnit

    // Moves "now" along while the screen stays open, so the current hour and day keep up
    val nowMillis by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000L)
            value = System.currentTimeMillis()
        }
    }

    val hasWeather = weather.updatedAtMillis > 0L
    val freshness = Freshness.of(
        updatedAtMillis = weather.updatedAtMillis,
        nowMillis = nowMillis,
        syncInterval = snapshot.settings.syncInterval,
        isOnline = transient.isOnline
    )
    val effect = weather.resolveEffectType(nowMillis)
    val zone: ZoneId = forecast?.let { ZoneOffset.ofTotalSeconds(it.utcOffsetSeconds) } ?: ZoneId.systemDefault()
    val formats = rememberFormats(zone)
    val currentHour = forecast?.hoursFrom(nowMillis, 1)?.firstOrNull()?.takeIf { it.timeMillis <= nowMillis }
    val today = forecast?.dayAt(nowMillis)

    val locationLabel = weather.locationName.takeIf { it.isNotBlank() }
        ?: snapshot.settings.manualCityName.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.studio_weather_unknown_location)
    val updatedLabel = when {
        !hasWeather -> null
        nowMillis - weather.updatedAtMillis < 60_000L -> stringResource(R.string.studio_weather_updated_just_now)
        else -> stringResource(R.string.studio_weather_updated_at, formats.time(weather.updatedAtMillis))
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pullState = rememberPullToRefreshState()

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { viewModel.openSheet(StudioSheet.LOCATION) }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = locationLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                subtitle = if (updatedLabel != null) {
                    {
                        Text(
                            text = updatedLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    null
                },
                actions = {
                    IconButton(onClick = { viewModel.openSheet(StudioSheet.SETTINGS) }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.studio_settings)
                        )
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.home_more_options)
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.studio_refresh_weather)) },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.refreshWeather()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_wallpaper_open)) },
                                leadingIcon = { Icon(Icons.Rounded.Wallpaper, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onOpenStudio()
                                }
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = transient.isRefreshingWeather,
            onRefresh = { viewModel.refreshWeather() },
            state = pullState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullState,
                    isRefreshing = transient.isRefreshingWeather,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // Inside the pull-to-refresh box, so a downward drag first expands the top
                    // bar and only then, with the bar fully open, starts a refresh
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AnimatedVisibility(
                    visible = !transient.hasLocationPermission &&
                        snapshot.settings.locationMode == LocationMode.GPS,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    PermissionCard(onRequestLocationPermission = onRequestLocationPermission)
                }

                // Only composed when it draws, so the column spacing does not leave a gap
                if (freshness == DataFreshness.STALE || freshness == DataFreshness.OFFLINE) {
                    FreshnessBanner(
                        freshness = freshness,
                        updatedAtMillis = weather.updatedAtMillis,
                        nowMillis = nowMillis
                    )
                }

                if (hasWeather) {
                    HeroCard(
                        effect = effect,
                        temperature = UnitFormat.temperature(weather.temperatureCelsius, unit),
                        highLow = today?.let {
                            stringResource(
                                R.string.widget_high_low,
                                UnitFormat.temperature(it.maxCelsius, unit),
                                UnitFormat.temperature(it.minCelsius, unit)
                            )
                        },
                        feelsLike = currentHour?.apparentTemperatureCelsius?.let {
                            stringResource(R.string.home_feels_like, UnitFormat.temperature(it, unit))
                        },
                        isStale = freshness != DataFreshness.FRESH
                    )
                } else {
                    NoWeatherCard(
                        isRefreshing = transient.isRefreshingWeather,
                        onChooseLocation = { viewModel.openSheet(StudioSheet.LOCATION) }
                    )
                }

                if (forecast != null) {
                    val hours = forecast.hoursFrom(nowMillis, HOURS_AHEAD + 1)
                    if (hours.isNotEmpty()) {
                        SectionTitle(stringResource(R.string.home_hourly_title))
                        HourlyStrip(
                            hours = hours,
                            nowMillis = nowMillis,
                            liveEffect = effect.takeIf { hasWeather },
                            liveTemperature = weather.temperatureCelsius.takeIf { hasWeather },
                            unit = unit,
                            formats = formats
                        )
                    }

                    val days = forecast.daysFrom(nowMillis, DAYS_SHOWN)
                    if (days.isNotEmpty()) {
                        SectionTitle(pluralDaysTitle(days.size))
                        DailyList(
                            days = days,
                            nowMillis = nowMillis,
                            liveEffect = effect.takeIf { hasWeather },
                            liveTemperature = weather.temperatureCelsius.takeIf { hasWeather },
                            unit = unit,
                            formats = formats
                        )
                    }
                } else if (hasWeather) {
                    Text(
                        text = stringResource(R.string.home_forecast_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                if (hasWeather) {
                    SectionTitle(stringResource(R.string.home_details_title))
                    DetailsGrid(
                        tiles = buildDetailTiles(
                            settings = snapshot.settings,
                            windKmh = weather.windSpeedKmh,
                            windDirection = weather.windDirectionDegrees,
                            humidity = currentHour?.relativeHumidityPercent,
                            uvIndex = currentHour?.uvIndex,
                            precipitationToday = today?.precipitationProbabilityMax,
                            precipitationSumToday = today?.precipitationSumMm,
                            pressureHpa = currentHour?.pressureHpa,
                            cloudCover = weather.cloudCoverPercent,
                            sunrise = weather.sunriseEpochMillis?.let { formats.time(it) },
                            sunset = weather.sunsetEpochMillis?.let { formats.time(it) }
                        )
                    )
                    forecast?.airQuality?.takeIf { it.europeanAqi != null }?.let { air ->
                        AirQualityCard(air = air)
                    }
                }

                SectionTitle(stringResource(R.string.home_wallpaper_title))
                WallpaperCard(
                    uiState = uiState,
                    wallpaperStorage = wallpaperStorage,
                    onOpenStudio = onOpenStudio,
                    onPickWallpaper = onPickWallpaper,
                    onApplyWallpaper = onApplyWallpaper
                )

                Text(
                    text = stringResource(
                        R.string.home_data_source,
                        stringResource(
                            when (weather.providerType) {
                                WeatherProviderType.OPEN_METEO -> R.string.settings_provider_open_meteo
                                WeatherProviderType.OPEN_WEATHER_MAP -> R.string.settings_provider_openweathermap
                            }
                        )
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 24.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun pluralDaysTitle(count: Int): String =
    LocalContext.current.resources.getQuantityString(R.plurals.home_daily_title, count, count)
