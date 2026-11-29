package com.savsir.skylayer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.ui.components.iconVector

/** Expressive container shape behind the weather icon, matching the widget's badge idea. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WeatherEffectType.badgeShape(): Shape = when (this) {
    WeatherEffectType.CLEAR_DAY -> MaterialShapes.Sunny
    WeatherEffectType.CLEAR_NIGHT -> MaterialShapes.Circle
    WeatherEffectType.PARTLY_CLOUDY -> MaterialShapes.Cookie9Sided
    WeatherEffectType.CLOUDY, WeatherEffectType.FOG -> MaterialShapes.Puffy
    WeatherEffectType.DRIZZLE, WeatherEffectType.RAIN, WeatherEffectType.HEAVY_RAIN -> MaterialShapes.Cookie12Sided
    WeatherEffectType.THUNDERSTORM, WeatherEffectType.HAIL -> MaterialShapes.SoftBurst
    WeatherEffectType.SNOW, WeatherEffectType.SLEET -> MaterialShapes.Flower
}.toShape()

internal data class HeroColors(val container: Color, val content: Color, val badge: Color, val onBadge: Color)

@Composable
internal fun WeatherEffectType.heroColors(): HeroColors {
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
internal fun HeroCard(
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
internal fun NoWeatherCard(isRefreshing: Boolean, onChooseLocation: () -> Unit) {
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
internal fun PermissionCard(onRequestLocationPermission: () -> Unit) {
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
