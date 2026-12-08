package com.savsir.skylayer.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.MoonPhase
import com.savsir.skylayer.domain.model.SkyCalendar
import com.savsir.skylayer.domain.model.SkyClock
import com.savsir.skylayer.domain.model.WeatherState
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val ECLIPSE_COPPER_COLOR = Color(0xFFD15B36)
private val ECLIPSE_SHADOW_COLOR = Color(0xFF4A251B)

@Composable
internal fun SunMoonRow(
    weather: WeatherState,
    nowMillis: Long,
    formats: HomeFormats,
    zone: ZoneId,
    modifier: Modifier = Modifier
) {
    val sunrise = weather.sunriseEpochMillis
    val sunset = weather.sunsetEpochMillis
    val hasSun = sunrise != null && sunset != null && sunset > sunrise
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (hasSun) {
            SunArcCard(
                sunriseMillis = sunrise,
                sunsetMillis = sunset,
                nowMillis = nowMillis,
                formats = formats,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            MoonSkyCard(
                latitude = weather.latitude,
                nowMillis = nowMillis,
                zone = zone,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        } else {
            MoonSkyCard(
                latitude = weather.latitude,
                nowMillis = nowMillis,
                zone = zone,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
internal fun SunArcCard(
    sunriseMillis: Long,
    sunsetMillis: Long,
    nowMillis: Long,
    formats: HomeFormats,
    modifier: Modifier = Modifier
) {
    val dayMs = SkyClock.DAY_MS
    val daylightSpan = (sunsetMillis - sunriseMillis).coerceIn(1L, dayMs)
    val elapsed = ((nowMillis - sunriseMillis) % dayMs + dayMs) % dayMs
    val daylight = elapsed < daylightSpan
    val dayProgress = (elapsed.toFloat() / daylightSpan.toFloat()).coerceIn(0f, 1f)
    val nightSpan = (dayMs - daylightSpan).coerceAtLeast(1L)
    val nightProgress = if (daylight) 0f else ((elapsed - daylightSpan).toFloat() / nightSpan.toFloat()).coerceIn(0f, 1f)

    val primaryColor = MaterialTheme.colorScheme.primary
    val remainingTrackColor = MaterialTheme.colorScheme.outlineVariant
    val horizonColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    val sunCoreColor = MaterialTheme.colorScheme.surfaceContainer

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CardHeader(
                icon = Icons.Rounded.WbSunny,
                title = stringResource(R.string.home_sun_title)
            )

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
            ) {
                val padX = 8.dp.toPx()
                val topPad = 8.dp.toPx()
                val horizonY = size.height * 0.78f
                val centerX = size.width / 2f
                val radius = min((size.width - padX * 2f) / 2f, horizonY - topPad).coerceAtLeast(1f)
                val strokePx = 3.dp.toPx()

                drawLine(
                    color = horizonColor,
                    start = Offset(padX, horizonY),
                    end = Offset(size.width - padX, horizonY),
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round
                )

                val arcTopLeft = Offset(centerX - radius, horizonY - radius)
                val arcSize = Size(radius * 2f, radius * 2f)

                drawArc(
                    color = remainingTrackColor,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )

                val elapsedSweep = if (daylight) 180f * dayProgress else 180f
                if (elapsedSweep > 0f) {
                    drawArc(
                        color = primaryColor,
                        startAngle = 180f,
                        sweepAngle = elapsedSweep,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }

                if (daylight) {
                    val angleRad = Math.toRadians(180.0 + 180.0 * dayProgress)
                    val sunCenter = Offset(
                        x = centerX + radius * cos(angleRad).toFloat(),
                        y = horizonY + radius * sin(angleRad).toFloat()
                    )
                    drawCircle(
                        color = primaryColor.copy(alpha = 0.25f),
                        radius = 9.dp.toPx(),
                        center = sunCenter
                    )
                    drawCircle(
                        color = primaryColor,
                        radius = 5.dp.toPx(),
                        center = sunCenter
                    )
                    drawCircle(
                        color = sunCoreColor,
                        radius = 1.75.dp.toPx(),
                        center = sunCenter
                    )
                } else {
                    val nightDepth = (size.height - horizonY - 4.dp.toPx()).coerceAtLeast(4.dp.toPx())
                    val angleRad = Math.toRadians(180.0 * nightProgress)
                    val markerCenter = Offset(
                        x = centerX + radius * cos(angleRad).toFloat(),
                        y = horizonY + nightDepth * sin(angleRad).toFloat()
                    )
                    drawCircle(
                        color = remainingTrackColor.copy(alpha = 0.45f),
                        radius = 5.5.dp.toPx(),
                        center = markerCenter
                    )
                    drawCircle(
                        color = remainingTrackColor,
                        radius = 3.dp.toPx(),
                        center = markerCenter
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = stringResource(R.string.home_sunrise),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = formats.time(sunriseMillis),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.home_sunset),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = formats.time(sunsetMillis),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val totalDuration = formatDuration(daylightSpan)
            val statusText = if (daylight) {
                stringResource(R.string.home_daylight_left, formatDuration(daylightSpan - elapsed))
            } else {
                stringResource(R.string.home_night_until_sunrise, formatDuration(dayMs - elapsed))
            }
            Text(
                text = "$totalDuration · $statusText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun MoonSkyCard(
    latitude: Double?,
    nowMillis: Long,
    zone: ZoneId,
    modifier: Modifier = Modifier
) {
    val moon = MoonPhase.at(nowMillis, latitude).copy(
        eclipsed = SkyCalendar.isTotalLunarEclipseAt(nowMillis)
    )
    val meteorShower = SkyCalendar.isMeteorShowerNight(nowMillis, zone)
    val phaseNames = stringArrayResource(R.array.home_moon_phases)
    val phaseName = phaseNames[moon.index.coerceIn(0, phaseNames.lastIndex)]
    val illuminationPercent = (moon.illumination * 100f).roundToInt()

    val litColor = if (moon.eclipsed) ECLIPSE_COPPER_COLOR else MaterialTheme.colorScheme.primary
    val shadowColor = if (moon.eclipsed) {
        ECLIPSE_SHADOW_COLOR
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val rimColor = if (moon.eclipsed) {
        ECLIPSE_COPPER_COLOR.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CardHeader(
                icon = Icons.Rounded.NightsStay,
                title = stringResource(R.string.home_moon_title)
            )

            val moonPath = remember { Path() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(56.dp)) {
                    val radius = size.minDimension / 2f - 2.dp.toPx()
                    val center = Offset(size.width / 2f, size.height / 2f)

                    if (moon.eclipsed) {
                        drawCircle(
                            color = ECLIPSE_COPPER_COLOR.copy(alpha = 0.2f),
                            radius = radius + 4.dp.toPx(),
                            center = center
                        )
                    }

                    drawCircle(
                        color = shadowColor,
                        radius = radius,
                        center = center
                    )

                    val fraction = moon.illumination.coerceIn(0f, 1f)
                    if (fraction >= 0.99f) {
                        drawCircle(
                            color = litColor,
                            radius = radius,
                            center = center
                        )
                    } else if (fraction > 0.01f) {
                        val litOnRight = if (moon.southern) !moon.isWaxing else moon.isWaxing
                        val outerRect = Rect(
                            left = center.x - radius,
                            top = center.y - radius,
                            right = center.x + radius,
                            bottom = center.y + radius
                        )
                        val rx = abs(2f * fraction - 1f) * radius
                        moonPath.reset()
                        moonPath.apply {
                            if (rx < 0.5f) {
                                arcTo(
                                    rect = outerRect,
                                    startAngleDegrees = if (litOnRight) -90f else 90f,
                                    sweepAngleDegrees = 180f,
                                    forceMoveTo = true
                                )
                                close()
                            } else {
                                val terminatorRect = Rect(
                                    left = center.x - rx,
                                    top = center.y - radius,
                                    right = center.x + rx,
                                    bottom = center.y + radius
                                )
                                if (litOnRight) {
                                    arcTo(outerRect, -90f, 180f, forceMoveTo = true)
                                    arcTo(
                                        rect = terminatorRect,
                                        startAngleDegrees = 90f,
                                        sweepAngleDegrees = if (fraction > 0.5f) 180f else -180f,
                                        forceMoveTo = false
                                    )
                                } else {
                                    arcTo(outerRect, 90f, 180f, forceMoveTo = true)
                                    arcTo(
                                        rect = terminatorRect,
                                        startAngleDegrees = -90f,
                                        sweepAngleDegrees = if (fraction > 0.5f) 180f else -180f,
                                        forceMoveTo = false
                                    )
                                }
                                close()
                            }
                        }
                        drawPath(path = moonPath, color = litColor)
                    }

                    drawCircle(
                        color = rimColor,
                        radius = radius,
                        center = center,
                        style = Stroke(width = 1.25.dp.toPx())
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = phaseName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.home_moon_illumination, illuminationPercent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (moon.eclipsed || meteorShower) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (moon.eclipsed) {
                        SkyEventChip(
                            text = stringResource(R.string.home_sky_lunar_eclipse),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    if (meteorShower) {
                        SkyEventChip(
                            text = stringResource(R.string.home_sky_meteor_shower),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SkyEventChip(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CardHeader(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxSize()) {}
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun formatDuration(durationMillis: Long): String {
    val totalMinutes = (durationMillis / 60_000L).coerceAtLeast(0L)
    val hours = (totalMinutes / 60L).toInt()
    val minutes = (totalMinutes % 60L).toInt()
    return stringResource(R.string.home_daylight_duration, hours, minutes)
}
