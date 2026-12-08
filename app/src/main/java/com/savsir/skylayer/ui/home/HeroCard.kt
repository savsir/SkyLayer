package com.savsir.skylayer.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.SkyPalette
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.ui.components.iconVector

/** Expressive container shape behind the weather icon, matching the widget's badge idea. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WeatherEffectType.badgeShape(): Shape = when (this) {
    WeatherEffectType.CLEAR_DAY -> MaterialShapes.Sunny
    WeatherEffectType.CLEAR_NIGHT -> MaterialShapes.Circle
    WeatherEffectType.PARTLY_CLOUDY -> MaterialShapes.Cookie9Sided
    // Not Puffy: it is wider than tall and looks squashed behind the icon
    WeatherEffectType.CLOUDY, WeatherEffectType.FOG -> MaterialShapes.Clover8Leaf
    WeatherEffectType.DRIZZLE, WeatherEffectType.RAIN, WeatherEffectType.HEAVY_RAIN -> MaterialShapes.Cookie12Sided
    WeatherEffectType.THUNDERSTORM, WeatherEffectType.HAIL -> MaterialShapes.SoftBurst
    WeatherEffectType.SNOW, WeatherEffectType.SLEET -> MaterialShapes.Flower
}.toShape()

/** Lightens the sky behind the weather icon; white on every sky, so the icon stays readable. */
private const val BADGE_ALPHA_ON_DARK = 0.18f
private const val BADGE_ALPHA_ON_LIGHT = 0.36f
private const val SKY_CHANGE_MS = 800

/** The current weather on the sky of its place and hour ([sky]), whatever the app's theme. */
@Composable
internal fun HeroCard(
    effect: WeatherEffectType,
    sky: SkyPalette,
    temperature: String,
    highLow: String?,
    feelsLike: String?,
    isStale: Boolean
) {
    val heroSky = remember(sky) { HeroSky.of(sky) }
    // The sky changes while the screen is open: let it pass over instead of jumping
    val stops = List(HeroSky.STOP_COUNT) { index ->
        animateColorAsState(Color(heroSky.stops[index]), tween(SKY_CHANGE_MS), label = "heroSky").value
    }
    val content by animateColorAsState(Color(heroSky.content), tween(SKY_CHANGE_MS), label = "heroContent")
    val badgeAlpha = if (heroSky.content == HeroSky.LIGHT_CONTENT) BADGE_ALPHA_ON_DARK else BADGE_ALPHA_ON_LIGHT
    val shape = RoundedCornerShape(40.dp)
    Surface(
        shape = shape,
        color = Color.Transparent,
        contentColor = content,
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(stops), shape)
    ) {
        Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = temperature,
                    style = TextStyle(
                        fontSize = 104.sp,
                        fontWeight = FontWeight.Normal,
                        letterSpacing = (-4).sp
                    ),
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 44.sp,
                        maxFontSize = 104.sp,
                        stepSize = 2.sp
                    ),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .size(112.dp)
                        .background(Color.White.copy(alpha = badgeAlpha), effect.badgeShape()),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = effect.iconVector(),
                        contentDescription = null,
                        tint = content,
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
                    style = MaterialTheme.typography.titleMedium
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
