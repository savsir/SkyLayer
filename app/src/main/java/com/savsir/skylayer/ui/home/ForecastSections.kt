package com.savsir.skylayer.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.DailyForecast
import com.savsir.skylayer.domain.model.HourlyForecast
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.format.UnitFormat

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
                    temperature = UnitFormat.temperature(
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
internal fun HourItem(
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

@Composable
internal fun DailyList(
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
internal fun DayRow(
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
