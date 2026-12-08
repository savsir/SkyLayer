package com.savsir.skylayer.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.DailyForecast
import com.savsir.skylayer.domain.model.HourlyForecast
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.format.UnitFormat
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

internal enum class HourlyMetric {
    TEMPERATURE,
    PRECIPITATION,
    WIND,
    UV
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp)
    )
}

@Composable
internal fun HourlyStrip(
    hours: List<HourlyForecast>,
    nowMillis: Long,
    liveEffect: WeatherEffectType?,
    liveTemperature: Double?,
    settings: UserSettings,
    formats: HomeFormats
) {
    val context = LocalContext.current
    val uvLevels = stringArrayResource(R.array.home_uv_levels)
    var selectedMetric by rememberSaveable { mutableStateOf(HourlyMetric.TEMPERATURE) }

    val effectiveTemps = remember(hours, nowMillis, liveTemperature) {
        hours.map { hour ->
            val isNow = nowMillis >= hour.timeMillis && nowMillis < hour.timeMillis + WeatherForecast.HOUR_MS
            if (isNow && liveTemperature != null) liveTemperature else hour.temperatureCelsius
        }
    }
    val minTemp = effectiveTemps.minOrNull() ?: 0.0
    val maxTemp = effectiveTemps.maxOrNull() ?: 1.0

    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = HourlyMetric.TEMPERATURE) {
                    FilterChip(
                        selected = selectedMetric == HourlyMetric.TEMPERATURE,
                        onClick = { selectedMetric = HourlyMetric.TEMPERATURE },
                        label = { Text(stringResource(R.string.home_hourly_metric_temp)) }
                    )
                }
                item(key = HourlyMetric.PRECIPITATION) {
                    FilterChip(
                        selected = selectedMetric == HourlyMetric.PRECIPITATION,
                        onClick = { selectedMetric = HourlyMetric.PRECIPITATION },
                        label = { Text(stringResource(R.string.home_hourly_metric_precip)) }
                    )
                }
                item(key = HourlyMetric.WIND) {
                    FilterChip(
                        selected = selectedMetric == HourlyMetric.WIND,
                        onClick = { selectedMetric = HourlyMetric.WIND },
                        label = { Text(stringResource(R.string.home_hourly_metric_wind)) }
                    )
                }
                item(key = HourlyMetric.UV) {
                    FilterChip(
                        selected = selectedMetric == HourlyMetric.UV,
                        onClick = { selectedMetric = HourlyMetric.UV },
                        label = { Text(stringResource(R.string.home_hourly_metric_uv)) }
                    )
                }
            }

            LazyRow(
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(HourItemSpacing)
            ) {
                itemsIndexed(hours, key = { _, hour -> hour.timeMillis }) { index, hour ->
                    val isNow = nowMillis >= hour.timeMillis && nowMillis < hour.timeMillis + WeatherForecast.HOUR_MS
                    val prevTemp = effectiveTemps.getOrNull(index - 1)
                    val thisTemp = effectiveTemps[index]
                    val nextTemp = effectiveTemps.getOrNull(index + 1)

                    HourItem(
                        label = if (isNow) stringResource(R.string.widget_now) else formats.time(hour.timeMillis),
                        // The current hour shows the live reading, like the rest of the screen
                        effect = if (isNow && liveEffect != null) liveEffect else hour.effectType,
                        metric = selectedMetric,
                        temperature = UnitFormat.temperature(thisTemp, settings.temperatureUnit),
                        precipitationChance = hour.precipitationProbability,
                        precipitationAmount = hour.precipitationMm?.let {
                            UnitFormat.precipitation(context, it, settings.precipitationUnit)
                        },
                        windSpeed = hour.windSpeedKmh?.let {
                            UnitFormat.windSpeed(context, it, settings.windSpeedUnit)
                        },
                        uvIndex = hour.uvIndex,
                        uvLevels = uvLevels,
                        prevTemp = prevTemp,
                        thisTemp = thisTemp,
                        nextTemp = nextTemp,
                        minTemp = minTemp,
                        maxTemp = maxTemp,
                        isNow = isNow
                    )
                }
            }
        }
    }
}

private val HourItemSpacing = 4.dp

@Composable
internal fun HourItem(
    label: String,
    effect: WeatherEffectType,
    metric: HourlyMetric,
    temperature: String,
    precipitationChance: Int?,
    precipitationAmount: String?,
    windSpeed: String?,
    uvIndex: Double?,
    uvLevels: Array<String>,
    prevTemp: Double?,
    thisTemp: Double,
    nextTemp: Double?,
    minTemp: Double,
    maxTemp: Double,
    isNow: Boolean
) {
    val container = if (isNow) MaterialTheme.colorScheme.primary else Color.Transparent
    val content = if (isNow) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    // Opaque (pre-blended) so the overlapping round caps where neighbouring segments meet
    // don't paint twice and show up as lighter spots
    val sparklineColor = if (isNow) {
        content.copy(alpha = 0.8f).compositeOver(container)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
    }
    val sparklineDotColor = if (isNow) content else MaterialTheme.colorScheme.primary
    val path = remember { Path() }

    // A plain background instead of Surface: Surface clips its content, which would cut the
    // temperature line off at the item's edge and leave gaps between neighbouring hours.
    Box(
        modifier = Modifier.background(container, RoundedCornerShape(percent = 50))
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            Column(
                modifier = Modifier
                    .width(66.dp)
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = effect.iconVector(),
                    contentDescription = stringResource(effect.labelRes),
                    modifier = Modifier.size(26.dp)
                )
                when (metric) {
                    HourlyMetric.TEMPERATURE -> {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(18.dp)
                        ) {
                            val padY = 4.dp.toPx()
                            val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                            val span = maxTemp - minTemp
                            fun yFor(temp: Double): Float {
                                val norm = if (span < 0.01) 0.5f else ((temp - minTemp) / span).toFloat().coerceIn(0f, 1f)
                                return padY + (1f - norm) * usableH
                            }
                            val cx = size.width / 2f
                            val yThis = yFor(thisTemp)
                            val strokePx = 2.dp.toPx()
                            // Reach into half of the gap between items so neighbouring segments meet
                            val leftX = -HourItemSpacing.toPx() / 2f
                            val rightX = size.width + HourItemSpacing.toPx() / 2f

                            path.reset()
                            when {
                                prevTemp != null && nextTemp != null -> {
                                    val yLeft = (yFor(prevTemp) + yThis) / 2f
                                    val yRight = (yThis + yFor(nextTemp)) / 2f
                                    path.moveTo(leftX, yLeft)
                                    path.quadraticTo(cx, yThis, rightX, yRight)
                                }
                                prevTemp == null && nextTemp != null -> {
                                    val yRight = (yThis + yFor(nextTemp)) / 2f
                                    path.moveTo(cx, yThis)
                                    path.lineTo(rightX, yRight)
                                }
                                prevTemp != null && nextTemp == null -> {
                                    val yLeft = (yFor(prevTemp) + yThis) / 2f
                                    path.moveTo(leftX, yLeft)
                                    path.lineTo(cx, yThis)
                                }
                            }
                            if (!path.isEmpty) {
                                drawPath(
                                    path = path,
                                    color = sparklineColor,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )
                            }
                            drawCircle(
                                color = sparklineDotColor,
                                radius = 2.75.dp.toPx(),
                                center = Offset(cx, yThis)
                            )
                        }
                        Text(
                            text = temperature,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            // Keeps every item the same height whether or not it has a chance of rain
                            text = precipitationChance?.let { stringResource(R.string.widget_precip_chance, it) } ?: " ",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isNow) content else MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    HourlyMetric.PRECIPITATION -> {
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = precipitationChance?.let { stringResource(R.string.widget_precip_chance, it) } ?: "–",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (isNow) content else MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = precipitationAmount ?: "–",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isNow) content else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    HourlyMetric.WIND -> {
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = windSpeed ?: "–",
                            style = MaterialTheme.typography.titleMedium,
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = 10.sp,
                                maxFontSize = MaterialTheme.typography.titleMedium.fontSize
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = " ",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }

                    HourlyMetric.UV -> {
                        Spacer(modifier = Modifier.height(18.dp))
                        val uvColor = when {
                            isNow -> content
                            uvIndex == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> when (uvLevelIndex(uvIndex)) {
                                0 -> MaterialTheme.colorScheme.onSurfaceVariant
                                1 -> MaterialTheme.colorScheme.primary
                                2 -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.error
                            }
                        }
                        Text(
                            text = uvIndex?.let { it.roundToInt().toString() } ?: "–",
                            style = MaterialTheme.typography.titleMedium,
                            color = uvColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = uvIndex?.let {
                                uvLevels[uvLevelIndex(it).coerceAtMost(uvLevels.lastIndex)]
                            } ?: " ",
                            style = MaterialTheme.typography.labelSmall,
                            color = uvColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Segmented list shape: large outer corners on the group, small ones between items. */
internal fun segmentShape(index: Int, count: Int): Shape {
    val outer = 28.dp
    val inner = 6.dp
    return RoundedCornerShape(
        topStart = if (index == 0) outer else inner,
        topEnd = if (index == 0) outer else inner,
        bottomStart = if (index == count - 1) outer else inner,
        bottomEnd = if (index == count - 1) outer else inner
    )
}

private fun dayRelation(dayStartMillis: Long, nowMillis: Long, zone: ZoneId): Pair<Boolean, Boolean> {
    val todayDate = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val dayDate = Instant.ofEpochMilli(dayStartMillis).atZone(zone).toLocalDate()
    return (dayDate == todayDate) to (dayDate == todayDate.plusDays(1))
}

@Composable
internal fun DailyList(
    days: List<DailyForecast>,
    nowMillis: Long,
    zone: ZoneId,
    liveEffect: WeatherEffectType?,
    liveTemperature: Double?,
    unit: TemperatureUnit,
    formats: HomeFormats,
    onDayClick: (DailyForecast) -> Unit = {}
) {
    val weekMin = days.minOf { it.minCelsius }
    val weekMax = days.maxOf { it.maxCelsius }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        days.forEachIndexed { index, day ->
            val (isToday, isTomorrow) = dayRelation(day.startMillis, nowMillis, zone)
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
                shape = segmentShape(index, days.size),
                onClick = { onDayClick(day) }
            )
        }
    }
}

@Composable
internal fun DayRow(
    label: String,
    effect: WeatherEffectType,
    precipitation: Int?,
    day: DailyForecast,
    weekMin: Double,
    weekMax: Double,
    currentCelsius: Double?,
    unit: TemperatureUnit,
    shape: Shape,
    onClick: () -> Unit = {}
) {
    Surface(
        onClick = onClick,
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
                text = UnitFormat.temperature(day.minCelsius, unit),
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
                text = UnitFormat.temperature(day.maxCelsius, unit),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.width(40.dp)
            )
        }
    }
}

/** The day's low-to-high span on the week's scale, with a dot for the current temperature. */
@Composable
internal fun TemperatureRangeBar(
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayDetailBottomSheet(
    day: DailyForecast,
    dayHours: List<HourlyForecast>,
    settings: UserSettings,
    formats: HomeFormats,
    nowMillis: Long,
    zone: ZoneId,
    liveEffect: WeatherEffectType? = null,
    liveTemperature: Double? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val uvLevels = stringArrayResource(R.array.home_uv_levels)
    val effect = day.effectType ?: WeatherEffectType.CLOUDY
    val (isToday, isTomorrow) = dayRelation(day.startMillis, nowMillis, zone)
    val dayLabel = when {
        isToday -> stringResource(R.string.widget_today)
        isTomorrow -> stringResource(R.string.home_tomorrow)
        else -> formats.weekday(day.startMillis)
    }
    val highLow = stringResource(
        R.string.widget_high_low,
        UnitFormat.temperature(day.maxCelsius, settings.temperatureUnit),
        UnitFormat.temperature(day.minCelsius, settings.temperatureUnit)
    )

    val summaryTiles = buildList {
        day.sunriseMillis?.let {
            add(DetailTile(Icons.Rounded.WbSunny, stringResource(R.string.home_sunrise), formats.time(it)))
        }
        day.sunsetMillis?.let {
            add(DetailTile(Icons.Rounded.WbTwilight, stringResource(R.string.home_sunset), formats.time(it)))
        }
        val precipSum = day.precipitationSumMm
        val precipProb = day.precipitationProbabilityMax
        if (precipSum != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.Umbrella,
                    label = stringResource(R.string.home_day_detail_precip_total),
                    value = UnitFormat.precipitation(context, precipSum, settings.precipitationUnit),
                    supporting = precipProb?.let { stringResource(R.string.widget_precip_chance, it) }
                )
            )
        } else if (precipProb != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.Umbrella,
                    label = stringResource(R.string.home_precip_today),
                    value = stringResource(R.string.widget_precip_chance, precipProb)
                )
            )
        }
        day.precipitationHours?.let { hours ->
            add(
                DetailTile(
                    icon = Icons.Rounded.Schedule,
                    label = stringResource(R.string.home_day_detail_precip_hours),
                    value = stringResource(R.string.home_day_detail_precip_hours_value, hours)
                )
            )
        }
        day.uvIndexMax?.let { uv ->
            add(
                DetailTile(
                    icon = Icons.Rounded.WbSunny,
                    label = stringResource(R.string.home_day_detail_uv_max),
                    value = uv.roundToInt().toString(),
                    supporting = uvLevels[uvLevelIndex(uv).coerceAtMost(uvLevels.lastIndex)]
                )
            )
        }
        day.windSpeedMaxKmh?.let { windMax ->
            add(
                DetailTile(
                    icon = Icons.Rounded.Air,
                    label = stringResource(R.string.home_day_detail_wind_max),
                    value = UnitFormat.windSpeed(context, windMax, settings.windSpeedUnit)
                )
            )
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, effect.badgeShape()),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = effect.iconVector(),
                        contentDescription = stringResource(effect.labelRes),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = dayLabel,
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "${stringResource(effect.labelRes)}  ·  $highLow",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (summaryTiles.isNotEmpty()) {
                DetailsGrid(tiles = summaryTiles)
            }

            if (dayHours.isNotEmpty()) {
                SectionTitle(stringResource(R.string.home_day_detail_hourly))
                HourlyStrip(
                    hours = dayHours,
                    nowMillis = nowMillis,
                    liveEffect = liveEffect.takeIf { isToday },
                    liveTemperature = liveTemperature.takeIf { isToday },
                    settings = settings,
                    formats = formats
                )
            }
        }
    }
}
