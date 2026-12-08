package com.savsir.skylayer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.ui.format.UnitFormat
import kotlin.math.roundToInt

internal data class DetailTile(
    val icon: ImageVector,
    val label: String,
    val value: String,
    val supporting: String? = null,
    /** Turns the icon, for the wind arrow. */
    val iconRotation: Float = 0f
)

@Composable
internal fun buildDetailTiles(
    settings: UserSettings,
    windKmh: Double,
    windDirection: Double?,
    windGustsKmh: Double?,
    humidity: Int?,
    dewPointCelsius: Double?,
    uvIndex: Double?,
    precipitationChance: Int?,
    precipitationMm: Double?,
    pressureHpa: Double?,
    cloudCover: Int,
    visibilityMeters: Double?
): List<DetailTile> {
    val context = LocalContext.current
    val directions = stringArrayResource(R.array.home_wind_directions)
    val uvLevels = stringArrayResource(R.array.home_uv_levels)
    return buildList {
        val windDirText = windDirection?.let { directions[compassIndex(it, directions.size)] }
        val windGustsText = windGustsKmh?.takeIf { it >= windKmh + 5.0 }?.let {
            stringResource(R.string.home_wind_gusts, UnitFormat.windSpeed(context, it, settings.windSpeedUnit))
        }
        add(
            DetailTile(
                icon = if (windDirection != null) Icons.Rounded.Navigation else Icons.Rounded.Air,
                label = stringResource(R.string.home_wind),
                value = UnitFormat.windSpeed(context, windKmh, settings.windSpeedUnit),
                supporting = listOfNotNull(windDirText, windGustsText).joinToString(" · ").ifEmpty { null },
                // The arrow points where the wind blows to, opposite to where it comes from
                iconRotation = windDirection?.let { (it.toFloat() + 180f) % 360f } ?: 0f
            )
        )
        if (humidity != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.WaterDrop,
                    label = stringResource(R.string.home_humidity),
                    value = stringResource(R.string.widget_precip_chance, humidity),
                    supporting = dewPointCelsius?.let {
                        stringResource(R.string.home_dew_point, UnitFormat.temperature(it, settings.temperatureUnit))
                    }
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
        // The current hour, like the other tiles; some models give the amount but no chance of rain
        if (precipitationChance != null || precipitationMm != null) {
            val sumText = precipitationMm?.let {
                UnitFormat.precipitation(context, it, settings.precipitationUnit)
            }
            add(
                DetailTile(
                    icon = Icons.Rounded.Umbrella,
                    label = stringResource(R.string.home_precip_today),
                    value = precipitationChance?.let { stringResource(R.string.widget_precip_chance, it) } ?: sumText!!,
                    supporting = if (precipitationChance != null) sumText else null
                )
            )
        }
        if (pressureHpa != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.Speed,
                    label = stringResource(R.string.home_pressure),
                    value = UnitFormat.pressure(context, pressureHpa, settings.pressureUnit)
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
        if (visibilityMeters != null) {
            add(
                DetailTile(
                    icon = Icons.Rounded.Visibility,
                    label = stringResource(R.string.home_visibility),
                    value = UnitFormat.visibility(context, visibilityMeters, settings.windSpeedUnit)
                )
            )
        }
    }
}

internal fun compassIndex(degrees: Double, count: Int): Int {
    val sector = 360.0 / count
    return (((degrees % 360.0 + 360.0) % 360.0 + sector / 2) / sector).toInt() % count
}

/** WHO bands: low 0–2, moderate 3–5, high 6–7, very high 8–10, extreme 11+. */
internal fun uvLevelIndex(uv: Double): Int = when (uv.roundToInt()) {
    in Int.MIN_VALUE..2 -> 0
    in 3..5 -> 1
    in 6..7 -> 2
    in 8..10 -> 3
    else -> 4
}

@Composable
internal fun DetailsGrid(tiles: List<DetailTile>) {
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
internal fun DetailTileView(tile: DetailTile, modifier: Modifier = Modifier) {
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
