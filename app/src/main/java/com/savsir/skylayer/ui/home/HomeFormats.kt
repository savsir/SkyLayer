package com.savsir.skylayer.ui.home

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.savsir.skylayer.domain.model.TemperatureUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal class HomeFormats(
    private val timeFormatter: DateTimeFormatter,
    private val dayFormatter: DateTimeFormatter
) {
    fun time(millis: Long): String = timeFormatter.format(Instant.ofEpochMilli(millis))
    fun weekday(millis: Long): String =
        dayFormatter.format(Instant.ofEpochMilli(millis)).replaceFirstChar { it.titlecase() }
}

@Composable
internal fun rememberFormats(zone: ZoneId): HomeFormats {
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

internal fun formatTemperature(celsius: Double, unit: TemperatureUnit): String {
    val value = when (unit) {
        TemperatureUnit.CELSIUS -> celsius
        TemperatureUnit.FAHRENHEIT -> celsius * 9.0 / 5.0 + 32.0
    }
    return "${value.roundToInt()}°"
}
