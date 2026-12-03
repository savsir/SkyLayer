package com.savsir.skylayer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.DataFreshness
import com.savsir.skylayer.domain.model.SkyPalette
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.ui.format.UnitFormat
import java.time.ZoneId
import java.time.ZoneOffset

/** Hours in the hourly strip after the current one. */
private const val HOURS_AHEAD = 24

/** Days in the daily list, today included. */
private const val DAYS_SHOWN = 7

/**
 * One home page: the weather at one place, the hours and week ahead and the details, with its own
 * scroll and pull-to-refresh. [header] and [footer] hold what only the current location's page
 * shows (the permission card, the wallpaper card and the data source).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WeatherPage(
    weather: WeatherState,
    forecast: WeatherForecast?,
    settings: UserSettings,
    freshness: DataFreshness,
    nowMillis: Long,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onChooseLocation: () -> Unit,
    nestedScrollConnection: NestedScrollConnection,
    header: @Composable ColumnScope.() -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {}
) {
    val unit = settings.temperatureUnit
    val hasWeather = weather.updatedAtMillis > 0L
    val effect = weather.resolveEffectType(nowMillis)
    val zone: ZoneId = forecast?.let { ZoneOffset.ofTotalSeconds(it.utcOffsetSeconds) } ?: ZoneId.systemDefault()
    val formats = rememberFormats(zone)
    val currentHour = forecast?.hoursFrom(nowMillis, 1)?.firstOrNull()?.takeIf { it.timeMillis <= nowMillis }
    val today = forecast?.dayAt(nowMillis)

    val pullState = rememberPullToRefreshState()

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = Modifier.fillMaxSize(),
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Inside the pull-to-refresh box, so a downward drag first expands the top
                // bar and only then, with the bar fully open, starts a refresh
                .nestedScroll(nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            header()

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
                    // From this place's own sunrise and sunset, so each page has its own sky
                    sky = SkyPalette.of(weather.skyMomentAt(nowMillis), effect),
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
                    isRefreshing = isRefreshing,
                    onChooseLocation = onChooseLocation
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
                        settings = settings,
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

            footer()
        }
    }
}

@Composable
private fun pluralDaysTitle(count: Int): String =
    LocalContext.current.resources.getQuantityString(R.plurals.home_daily_title, count, count)
