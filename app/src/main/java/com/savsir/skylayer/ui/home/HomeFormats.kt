package com.savsir.skylayer.ui.home

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
    val locale: Locale = LocalConfiguration.current.locales[0]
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
