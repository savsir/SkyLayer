package com.savsir.skylayer.ui.home

import android.icu.text.RelativeDateTimeFormatter
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.DataFreshness

/** A row telling the weather on screen is old or offline; draws nothing for fresh or missing data. */
@Composable
internal fun FreshnessBanner(
    freshness: DataFreshness,
    updatedAtMillis: Long,
    nowMillis: Long,
    modifier: Modifier = Modifier
) {
    if (freshness != DataFreshness.STALE && freshness != DataFreshness.OFFLINE) return
    val locales = LocalConfiguration.current.locales
    val fallbackLocale = LocalLocale.current.platformLocale
    val locale = if (!locales.isEmpty) locales[0] else fallbackLocale
    val formatter = remember(locale) { RelativeDateTimeFormatter.getInstance(locale) }
    val relative = formatRelativeTime(formatter, nowMillis - updatedAtMillis)
    val offline = freshness == DataFreshness.OFFLINE
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (offline) Icons.Rounded.CloudOff else Icons.Rounded.History,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(
                    if (offline) R.string.home_offline_banner else R.string.home_stale_banner,
                    relative
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
    }
}

private fun formatRelativeTime(formatter: RelativeDateTimeFormatter, elapsedMillis: Long): String {
    val safeElapsed = elapsedMillis.coerceAtLeast(0L)
    val seconds = safeElapsed / 1_000L
    val minutes = seconds / 60L
    val hours = minutes / 60L
    val days = hours / 24L
    return when {
        days >= 1L -> formatter.format(
            days.toDouble(),
            RelativeDateTimeFormatter.Direction.LAST,
            RelativeDateTimeFormatter.RelativeUnit.DAYS
        )
        hours >= 1L -> formatter.format(
            hours.toDouble(),
            RelativeDateTimeFormatter.Direction.LAST,
            RelativeDateTimeFormatter.RelativeUnit.HOURS
        )
        minutes >= 1L -> formatter.format(
            minutes.toDouble(),
            RelativeDateTimeFormatter.Direction.LAST,
            RelativeDateTimeFormatter.RelativeUnit.MINUTES
        )
        else -> formatter.format(
            seconds.coerceAtLeast(1L).toDouble(),
            RelativeDateTimeFormatter.Direction.LAST,
            RelativeDateTimeFormatter.RelativeUnit.SECONDS
        )
    }
}
