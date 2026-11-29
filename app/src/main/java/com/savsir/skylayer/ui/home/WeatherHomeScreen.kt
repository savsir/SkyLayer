package com.savsir.skylayer.ui.home

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.savsir.skylayer.R
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.DailyForecast
import com.savsir.skylayer.domain.model.HourlyForecast
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.ui.components.WeatherPreviewSurface
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.studio.STALE_AFTER_MISSED_SYNCS
import com.savsir.skylayer.ui.studio.StudioSheet
import com.savsir.skylayer.ui.studio.StudioUiState
import com.savsir.skylayer.ui.studio.StudioViewModel
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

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
    val isStale = hasWeather &&
        nowMillis - weather.updatedAtMillis >
        snapshot.settings.syncInterval.minutes * STALE_AFTER_MISSED_SYNCS * 60_000L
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

                if (hasWeather) {
                    HeroCard(
                        effect = effect,
                        temperature = formatTemperature(weather.temperatureCelsius, unit),
                        highLow = today?.let {
                            stringResource(
                                R.string.widget_high_low,
                                formatTemperature(it.maxCelsius, unit),
                                formatTemperature(it.minCelsius, unit)
                            )
                        },
                        feelsLike = currentHour?.apparentTemperatureCelsius?.let {
                            stringResource(R.string.home_feels_like, formatTemperature(it, unit))
                        },
                        isStale = isStale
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
                            windKmh = weather.windSpeedKmh,
                            windDirection = weather.windDirectionDegrees,
                            humidity = currentHour?.relativeHumidityPercent,
                            uvIndex = currentHour?.uvIndex,
                            precipitationToday = today?.precipitationProbabilityMax,
                            cloudCover = weather.cloudCoverPercent,
                            sunrise = weather.sunriseEpochMillis?.let { formats.time(it) },
                            sunset = weather.sunsetEpochMillis?.let { formats.time(it) },
                            dust = weather.dustMicrograms
                        )
                    )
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

// region Formatting

private class HomeFormats(
    private val timeFormatter: DateTimeFormatter,
    private val dayFormatter: DateTimeFormatter
) {
    fun time(millis: Long): String = timeFormatter.format(Instant.ofEpochMilli(millis))
    fun weekday(millis: Long): String =
        dayFormatter.format(Instant.ofEpochMilli(millis)).replaceFirstChar { it.titlecase() }
}

@Composable
private fun rememberFormats(zone: ZoneId): HomeFormats {
    val context = LocalContext.current
    val locale: Locale = context.resources.configuration.locales[0]
    val is24h = DateFormat.is24HourFormat(context)
    return remember(zone, locale, is24h) {
        HomeFormats(
            timeFormatter = DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a")
                .withLocale(locale)
                .withZone(zone),
            dayFormatter = DateTimeFormatter.ofPattern("EEEE").withLocale(locale).withZone(zone)
        )
    }
}

private fun formatTemperature(celsius: Double, unit: TemperatureUnit): String {
    val value = when (unit) {
        TemperatureUnit.CELSIUS -> celsius
        TemperatureUnit.FAHRENHEIT -> celsius * 9.0 / 5.0 + 32.0
    }
    return "${value.roundToInt()}°"
}

// endregion

// region Hero

/** Expressive container shape behind the weather icon, matching the widget's badge idea. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WeatherEffectType.badgeShape(): Shape = when (this) {
    WeatherEffectType.CLEAR_DAY -> MaterialShapes.Sunny
    WeatherEffectType.CLEAR_NIGHT -> MaterialShapes.Circle
    WeatherEffectType.PARTLY_CLOUDY -> MaterialShapes.Cookie9Sided
    WeatherEffectType.CLOUDY, WeatherEffectType.FOG -> MaterialShapes.Puffy
    WeatherEffectType.DRIZZLE, WeatherEffectType.RAIN, WeatherEffectType.HEAVY_RAIN -> MaterialShapes.Cookie12Sided
    WeatherEffectType.THUNDERSTORM, WeatherEffectType.HAIL -> MaterialShapes.SoftBurst
    WeatherEffectType.SNOW, WeatherEffectType.SLEET -> MaterialShapes.Flower
}.toShape()

private data class HeroColors(val container: Color, val content: Color, val badge: Color, val onBadge: Color)

@Composable
private fun WeatherEffectType.heroColors(): HeroColors {
    val c = MaterialTheme.colorScheme
    return when (this) {
        WeatherEffectType.CLEAR_DAY, WeatherEffectType.PARTLY_CLOUDY ->
            HeroColors(c.primaryContainer, c.onPrimaryContainer, c.primary, c.onPrimary)
        WeatherEffectType.CLEAR_NIGHT ->
            HeroColors(c.tertiaryContainer, c.onTertiaryContainer, c.tertiary, c.onTertiary)
        else ->
            HeroColors(c.secondaryContainer, c.onSecondaryContainer, c.secondary, c.onSecondary)
    }
}

@Composable
private fun HeroCard(
    effect: WeatherEffectType,
    temperature: String,
    highLow: String?,
    feelsLike: String?,
    isStale: Boolean
) {
    val colors = effect.heroColors()
    Surface(
        shape = RoundedCornerShape(40.dp),
        color = colors.container,
        contentColor = colors.content,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = temperature,
                    style = TextStyle(
                        fontSize = 104.sp,
                        lineHeight = 104.sp,
                        fontWeight = FontWeight.Normal,
                        letterSpacing = (-4).sp
                    ),
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .size(112.dp)
                        .clip(effect.badgeShape()),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(color = colors.badge, modifier = Modifier.fillMaxSize()) {}
                    Icon(
                        imageVector = effect.iconVector(),
                        contentDescription = null,
                        tint = colors.onBadge,
                        modifier = Modifier.size(56.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(effect.labelRes),
                style = MaterialTheme.typography.headlineSmall
            )
            val secondLine = listOfNotNull(highLow, feelsLike).joinToString("  ·  ")
            if (secondLine.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = secondLine,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.content.copy(alpha = 0.8f)
                )
            }
            if (isStale) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ) {
                    Text(
                        text = stringResource(R.string.home_weather_outdated),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoWeatherCard(isRefreshing: Boolean, onChooseLocation: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(40.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isRefreshing) {
                LoadingIndicator(modifier = Modifier.size(72.dp))
                Text(
                    text = stringResource(R.string.studio_weather_loading),
                    style = MaterialTheme.typography.titleMedium
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(MaterialShapes.Cookie9Sided.toShape()),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxSize()) {}
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(40.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.home_no_weather_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = stringResource(R.string.home_no_weather_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Button(onClick = onChooseLocation) {
                    Icon(Icons.Rounded.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.home_choose_location))
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(onRequestLocationPermission: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.LocationOn, contentDescription = null)
            Text(
                text = stringResource(R.string.studio_location_permission_needed),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = onRequestLocationPermission) {
                Text(stringResource(R.string.studio_grant_permission))
            }
        }
    }
}

// endregion

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp)
    )
}

// region Hourly

@Composable
private fun HourlyStrip(
    hours: List<HourlyForecast>,
    nowMillis: Long,
    liveEffect: WeatherEffectType?,
    liveTemperature: Double?,
    unit: TemperatureUnit,
    formats: HomeFormats
) {
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(hours, key = { it.timeMillis }) { hour ->
                val isNow = hour.timeMillis <= nowMillis
                HourItem(
                    label = if (isNow) stringResource(R.string.widget_now) else formats.time(hour.timeMillis),
                    // The current hour shows the live reading, like the rest of the screen
                    effect = if (isNow && liveEffect != null) liveEffect else hour.effectType,
                    temperature = formatTemperature(
                        if (isNow && liveTemperature != null) liveTemperature else hour.temperatureCelsius,
                        unit
                    ),
                    precipitation = hour.precipitationProbability?.takeIf { it > 0 },
                    isNow = isNow
                )
            }
        }
    }
}

@Composable
private fun HourItem(
    label: String,
    effect: WeatherEffectType,
    temperature: String,
    precipitation: Int?,
    isNow: Boolean
) {
    val container = if (isNow) MaterialTheme.colorScheme.primary else Color.Transparent
    val content = if (isNow) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = container,
        contentColor = content
    ) {
        Column(
            modifier = Modifier
                .width(60.dp)
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(text = label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            Icon(
                imageVector = effect.iconVector(),
                contentDescription = stringResource(effect.labelRes),
                modifier = Modifier.size(26.dp)
            )
            Text(text = temperature, style = MaterialTheme.typography.titleMedium)
            Text(
                // Keeps every item the same height whether or not it has a chance of rain
                text = precipitation?.let { stringResource(R.string.widget_precip_chance, it) } ?: " ",
                style = MaterialTheme.typography.labelSmall,
                color = if (isNow) content else MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

// endregion

// region Daily

/** Segmented list shape: large outer corners on the group, small ones between items. */
private fun segmentShape(index: Int, count: Int): Shape {
    val outer = 28.dp
    val inner = 6.dp
    return RoundedCornerShape(
        topStart = if (index == 0) outer else inner,
        topEnd = if (index == 0) outer else inner,
        bottomStart = if (index == count - 1) outer else inner,
        bottomEnd = if (index == count - 1) outer else inner
    )
}

@Composable
private fun DailyList(
    days: List<DailyForecast>,
    nowMillis: Long,
    liveEffect: WeatherEffectType?,
    liveTemperature: Double?,
    unit: TemperatureUnit,
    formats: HomeFormats
) {
    val weekMin = days.minOf { it.minCelsius }
    val weekMax = days.maxOf { it.maxCelsius }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        days.forEachIndexed { index, day ->
            val isToday = nowMillis >= day.startMillis
            // The list starts with today, so the second day is tomorrow when the first is today
            val isTomorrow = index == 1 && nowMillis >= days[0].startMillis
            DayRow(
                label = when {
                    isToday -> stringResource(R.string.widget_today)
                    isTomorrow -> stringResource(R.string.home_tomorrow)
                    else -> formats.weekday(day.startMillis)
                },
                effect = day.effectType ?: if (isToday && liveEffect != null) liveEffect else WeatherEffectType.CLOUDY,
                precipitation = day.precipitationProbabilityMax?.takeIf { it > 0 },
                day = day,
                weekMin = weekMin,
                weekMax = weekMax,
                currentCelsius = if (isToday) liveTemperature else null,
                unit = unit,
                shape = segmentShape(index, days.size)
            )
        }
    }
}

@Composable
private fun DayRow(
    label: String,
    effect: WeatherEffectType,
    precipitation: Int?,
    day: DailyForecast,
    weekMin: Double,
    weekMax: Double,
    currentCelsius: Double?,
    unit: TemperatureUnit,
    shape: Shape
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1.2f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Column(
                modifier = Modifier.width(48.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = effect.iconVector(),
                    contentDescription = stringResource(effect.labelRes),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                if (precipitation != null) {
                    Text(
                        text = stringResource(R.string.widget_precip_chance, precipitation),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatTemperature(day.minCelsius, unit),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(40.dp),
                textAlign = TextAlign.End
            )
            TemperatureRangeBar(
                min = day.minCelsius,
                max = day.maxCelsius,
                weekMin = weekMin,
                weekMax = weekMax,
                current = currentCelsius,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
                    .height(8.dp)
            )
            Text(
                text = formatTemperature(day.maxCelsius, unit),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.width(40.dp)
            )
        }
    }
}

/** The day's low-to-high span on the week's scale, with a dot for the current temperature. */
@Composable
private fun TemperatureRangeBar(
    min: Double,
    max: Double,
    weekMin: Double,
    weekMax: Double,
    current: Double?,
    modifier: Modifier = Modifier
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val cool = MaterialTheme.colorScheme.tertiary
    val warm = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.onSurface
    val dotRing = MaterialTheme.colorScheme.surfaceContainer
    Canvas(modifier = modifier) {
        val stroke = size.height
        val left = stroke / 2f
        val right = size.width - stroke / 2f
        val span = (weekMax - weekMin).coerceAtLeast(1.0)
        fun x(celsius: Double): Float =
            left + ((celsius - weekMin) / span).toFloat().coerceIn(0f, 1f) * (right - left)
        val cy = size.height / 2f
        drawLine(track, Offset(left, cy), Offset(right, cy), strokeWidth = stroke, cap = StrokeCap.Round)
        val start = x(min)
        val end = x(max)
        drawLine(
            brush = Brush.horizontalGradient(listOf(cool, warm), startX = start, endX = end.coerceAtLeast(start + 1f)),
            start = Offset(start, cy),
            end = Offset(end, cy),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        if (current != null) {
            val cx = x(current)
            drawCircle(dotRing, radius = stroke * 0.85f, center = Offset(cx, cy))
            drawCircle(dot, radius = stroke * 0.55f, center = Offset(cx, cy))
        }
    }
}

// endregion

// region Details

private data class DetailTile(
    val icon: ImageVector,
    val label: String,
    val value: String,
    val supporting: String? = null,
    /** Turns the icon, for the wind arrow. */
    val iconRotation: Float = 0f
)

@Composable
private fun buildDetailTiles(
    windKmh: Double,
    windDirection: Double?,
    humidity: Int?,
    uvIndex: Double?,
    precipitationToday: Int?,
    cloudCover: Int,
    sunrise: String?,
    sunset: String?,
    dust: Double?
): List<DetailTile> {
    val directions = stringArrayResource(R.array.home_wind_directions)
    val uvLevels = stringArrayResource(R.array.home_uv_levels)
    return buildList {
        add(
            DetailTile(
                icon = if (windDirection != null) Icons.Rounded.Navigation else Icons.Rounded.Air,
                label = stringResource(R.string.home_wind),
                value = stringResource(R.string.widget_wind_kmh, windKmh.roundToInt()),
                supporting = windDirection?.let { directions[compassIndex(it, directions.size)] },
                // The arrow points where the wind blows to, opposite to where it comes from
                iconRotation = windDirection?.let { (it.toFloat() + 180f) % 360f } ?: 0f
            )
        )
        if (humidity != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.WaterDrop,
                    label = stringResource(R.string.home_humidity),
                    value = stringResource(R.string.widget_precip_chance, humidity)
                )
            )
        }
        if (uvIndex != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.WbSunny,
                    label = stringResource(R.string.home_uv_index),
                    value = uvIndex.roundToInt().toString(),
                    supporting = uvLevels[uvLevelIndex(uvIndex).coerceAtMost(uvLevels.size - 1)]
                )
            )
        }
        if (precipitationToday != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.Umbrella,
                    label = stringResource(R.string.home_precip_today),
                    value = stringResource(R.string.widget_precip_chance, precipitationToday)
                )
            )
        }
        add(
            DetailTile(
                icon = Icons.Rounded.Cloud,
                label = stringResource(R.string.home_cloud_cover),
                value = stringResource(R.string.widget_precip_chance, cloudCover.coerceIn(0, 100))
            )
        )
        if (sunrise != null) {
            add(DetailTile(Icons.Rounded.WbSunny, stringResource(R.string.home_sunrise), sunrise))
        }
        if (sunset != null) {
            add(DetailTile(Icons.Rounded.WbTwilight, stringResource(R.string.home_sunset), sunset))
        }
        if (dust != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.Grain,
                    label = stringResource(R.string.home_dust),
                    value = stringResource(R.string.home_dust_value, dust.roundToInt())
                )
            )
        }
    }
}

private fun compassIndex(degrees: Double, count: Int): Int {
    val sector = 360.0 / count
    return (((degrees % 360.0 + 360.0) % 360.0 + sector / 2) / sector).toInt() % count
}

/** WHO bands: low 0–2, moderate 3–5, high 6–7, very high 8–10, extreme 11+. */
private fun uvLevelIndex(uv: Double): Int = when (uv.roundToInt()) {
    in Int.MIN_VALUE..2 -> 0
    in 3..5 -> 1
    in 6..7 -> 2
    in 8..10 -> 3
    else -> 4
}

@Composable
private fun DetailsGrid(tiles: List<DetailTile>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { row ->
            // Both tiles of a row as tall as the taller one
            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { tile ->
                    DetailTileView(
                        tile = tile,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DetailTileView(tile: DetailTile, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .heightIn(min = 120.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxSize()) {}
                    Icon(
                        imageVector = tile.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(tile.iconRotation)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = tile.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.weight(1f, fill = false))
            Text(
                text = tile.value,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1
            )
            tile.supporting?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// endregion

// region Wallpaper

@Composable
private fun WallpaperCard(
    uiState: StudioUiState,
    wallpaperStorage: WallpaperStorage,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit
) {
    val hasWallpaper = uiState.snapshot.config.wallpaperPath != null
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(26.dp))
            ) {
                WeatherPreviewSurface(
                    snapshot = uiState.snapshot,
                    wallpaperStorage = wallpaperStorage,
                    modifier = Modifier.fillMaxSize(),
                    isThrottled = uiState.transient.activeSheet != null
                )
                // Covers the preview: a tap opens the Studio and the pinch-zoom stays there
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onOpenStudio)
                )
            }
            WallpaperCardText(
                hasWallpaper = hasWallpaper,
                onOpenStudio = onOpenStudio,
                onPickWallpaper = onPickWallpaper,
                onApplyWallpaper = onApplyWallpaper
            )
        }
    }
}

@Composable
private fun WallpaperCardText(
    hasWallpaper: Boolean,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit
) {
    Column(
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.home_wallpaper_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenStudio, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.home_wallpaper_open), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            FilledTonalButton(
                onClick = if (hasWallpaper) onApplyWallpaper else onPickWallpaper,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(
                        if (hasWallpaper) R.string.studio_apply_wallpaper else R.string.studio_empty_cta
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// endregion
