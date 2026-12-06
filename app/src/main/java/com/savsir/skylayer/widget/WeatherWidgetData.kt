package com.savsir.skylayer.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.DataFreshness
import com.savsir.skylayer.domain.model.Freshness
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.ui.format.UnitFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Everything the widget shows, already formatted, so the layouts only place text and icons. */
internal data class WeatherWidgetData(
    val hasWeather: Boolean,
    val effect: WeatherEffectType,
    val temperature: String,
    val condition: String,
    val place: String,
    /** Today's highest chance of rain or snow at the place, e.g. "%100"; null without a forecast. */
    val precipitationToday: String?,
    val highLow: String?,
    val wind: String,
    val hours: List<WeatherWidgetHour>,
    val days: List<WeatherWidgetDay>,
    val placeId: String? = null,
    val isStale: Boolean = false
) {
    val conditionAndPlace: String
        get() = place.takeIf { it.isNotBlank() }?.let { condition + " · " + it } ?: condition

    companion object {
        /** The most hours any layout shows (the widest card). */
        const val MAX_HOURS = 6

        /** The most days any layout shows: a week, in the tallest card. */
        const val MAX_DAYS = 7

        fun from(
            context: Context,
            snapshot: SkyLayerSnapshot,
            forecast: WeatherForecast?,
            nowMillis: Long = System.currentTimeMillis()
        ): WeatherWidgetData = from(
            context = context,
            weather = snapshot.weather,
            forecast = forecast,
            settings = snapshot.settings,
            nowMillis = nowMillis
        )

        fun from(
            context: Context,
            weather: WeatherState,
            forecast: WeatherForecast?,
            settings: UserSettings,
            placeId: String? = null,
            placeNameOverride: String? = null,
            nowMillis: Long = System.currentTimeMillis()
        ): WeatherWidgetData {
            val unit = settings.temperatureUnit
            val effect = weather.resolveEffectType(nowMillis)
            val hasWeather = weather.updatedAtMillis > 0L
            val isStale = hasWeather &&
                Freshness.of(weather.updatedAtMillis, nowMillis, settings.syncInterval, isOnline = true) != DataFreshness.FRESH
            val place = placeNameOverride?.takeIf { it.isNotBlank() } ?: weather.locationName
            val today = forecast?.dayAt(nowMillis)

            val hours = forecast?.let { fc ->
                val zone = ZoneOffset.ofTotalSeconds(fc.utcOffsetSeconds)
                val formatter = DateTimeFormatter
                    .ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h a")
                    .withLocale(context.resources.configuration.locales[0])
                    .withZone(zone)
                // The hour already under way is the reading at the top, so the list starts at the next one
                fc.hoursFrom(nowMillis, MAX_HOURS + 1)
                    .filter { it.timeMillis > nowMillis }
                    .take(MAX_HOURS)
                    .map { hour ->
                        WeatherWidgetHour(
                            label = formatter.format(Instant.ofEpochMilli(hour.timeMillis)),
                            effect = hour.effectType,
                            temperature = UnitFormat.temperature(hour.temperatureCelsius, unit),
                            precipitation = hour.precipitationProbability?.let { precipitationText(context, it) }
                        )
                    }
            }.orEmpty()

            val days = forecast?.let { fc ->
                val formatter = DateTimeFormatter
                    .ofPattern("EEE")
                    .withLocale(context.resources.configuration.locales[0])
                    .withZone(ZoneOffset.ofTotalSeconds(fc.utcOffsetSeconds))
                fc.daysFrom(nowMillis, MAX_DAYS).map { day ->
                    val isToday = nowMillis >= day.startMillis
                    WeatherWidgetDay(
                        label = if (isToday) context.getString(R.string.widget_today)
                        else formatter.format(Instant.ofEpochMilli(day.startMillis)),
                        effect = day.effectType ?: if (isToday) effect else WeatherEffectType.CLOUDY,
                        high = UnitFormat.temperature(day.maxCelsius, unit),
                        low = UnitFormat.temperature(day.minCelsius, unit),
                        precipitation = day.precipitationProbabilityMax?.let { precipitationText(context, it) }
                    )
                }
            }.orEmpty()

            return WeatherWidgetData(
                hasWeather = hasWeather,
                effect = effect,
                temperature = if (hasWeather) UnitFormat.temperature(weather.temperatureCelsius, unit) else "--°",
                condition = context.getString(effect.labelRes),
                place = place,
                precipitationToday = today?.precipitationProbabilityMax?.let { precipitationText(context, it) },
                highLow = today?.let {
                    context.getString(
                        R.string.widget_high_low,
                        UnitFormat.temperature(it.maxCelsius, unit),
                        UnitFormat.temperature(it.minCelsius, unit)
                    )
                },
                wind = UnitFormat.windSpeed(context, weather.windSpeedKmh, settings.windSpeedUnit),
                hours = hours,
                days = days,
                placeId = placeId,
                isStale = isStale
            )
        }

        private fun precipitationText(context: Context, percent: Int): String =
            context.getString(R.string.widget_precip_chance, percent)
    }
}

internal data class WeatherWidgetHour(
    val label: String,
    val effect: WeatherEffectType,
    val temperature: String,
    val precipitation: String?
)

internal data class WeatherWidgetDay(
    val label: String,
    val effect: WeatherEffectType,
    val high: String,
    val low: String,
    /** The day's highest chance of rain or snow, e.g. "%80"; null when not given. */
    val precipitation: String?
)

@DrawableRes
internal fun WeatherEffectType.widgetIconRes(): Int = when (this) {
    WeatherEffectType.CLEAR_DAY -> R.drawable.ic_widget_clear_day
    WeatherEffectType.CLEAR_NIGHT -> R.drawable.ic_widget_clear_night
    WeatherEffectType.PARTLY_CLOUDY -> R.drawable.ic_widget_partly_cloudy
    WeatherEffectType.CLOUDY -> R.drawable.ic_widget_cloudy
    WeatherEffectType.FOG -> R.drawable.ic_widget_fog
    WeatherEffectType.DRIZZLE -> R.drawable.ic_widget_drizzle
    WeatherEffectType.RAIN -> R.drawable.ic_widget_rain
    WeatherEffectType.HEAVY_RAIN -> R.drawable.ic_widget_heavy_rain
    WeatherEffectType.THUNDERSTORM -> R.drawable.ic_widget_thunderstorm
    WeatherEffectType.SNOW -> R.drawable.ic_widget_snow
    WeatherEffectType.SLEET -> R.drawable.ic_widget_sleet
    WeatherEffectType.HAIL -> R.drawable.ic_widget_hail
}

/** Expressive container shape behind the weather icon: a sun burst, a round moon, a cookie otherwise. */
@DrawableRes
internal fun WeatherEffectType.widgetBadgeShapeRes(): Int = when (this) {
    WeatherEffectType.CLEAR_DAY -> R.drawable.widget_shape_sunny
    WeatherEffectType.CLEAR_NIGHT -> R.drawable.widget_shape_pill
    else -> R.drawable.widget_shape_cookie9
}
