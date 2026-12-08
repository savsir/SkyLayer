package com.savsir.skylayer.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dehaze
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.domain.model.WeatherEffectType

fun WeatherEffectType.iconVector(): ImageVector = when (this) {
    WeatherEffectType.CLEAR_DAY -> Icons.Rounded.WbSunny
    WeatherEffectType.CLEAR_NIGHT -> Icons.Rounded.NightsStay
    WeatherEffectType.PARTLY_CLOUDY -> Icons.Rounded.WbCloudy
    WeatherEffectType.CLOUDY -> Icons.Rounded.Cloud
    WeatherEffectType.FOG -> Icons.Rounded.Dehaze
    WeatherEffectType.DRIZZLE -> Icons.Rounded.Grain
    WeatherEffectType.RAIN -> Icons.Rounded.WaterDrop
    WeatherEffectType.HEAVY_RAIN -> Icons.Rounded.Umbrella
    WeatherEffectType.THUNDERSTORM -> Icons.Rounded.Thunderstorm
    WeatherEffectType.SNOW -> Icons.Rounded.AcUnit
    WeatherEffectType.SLEET -> SleetIcon
    WeatherEffectType.HAIL -> Icons.Rounded.BubbleChart
}

/**
 * Material has no rain-and-snow icon in this set: the rain drop (Rounded.WaterDrop) and the
 * snowflake (Rounded.AcUnit) that rain and snow use, side by side. Keep in sync with
 * res/drawable/ic_widget_sleet.xml.
 */
private val SleetIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Rounded.Sleet",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        group(scaleX = 0.62f, scaleY = 0.62f, translationX = -1.1f, translationY = -0.4f) {
            addPath(
                pathData = addPathNodes(
                    "M12.66 2.58c-0.38 -0.33 -0.95 -0.33 -1.33 0C6.45 6.88 4 10.62 4 13.8c0 4.98 3.8 8.2 8 " +
                    "8.2s8 -3.22 8 -8.2C20 10.62 17.55 6.88 12.66 2.58Z"
                ),
                fill = SolidColor(Color.Black),
            )
        }
        group(scaleX = 0.62f, scaleY = 0.62f, translationX = 9.3f, translationY = 9.3f) {
            addPath(
                pathData = addPathNodes(
                    "M21 11h-3.17l2.54 -2.54c0.39 -0.39 0.39 -1.02 0 -1.41c-0.39 -0.39 -1.03 -0.39 -1.42 0L15 " +
                    "11h-2V9l3.95 -3.95c0.39 -0.39 0.39 -1.03 0 -1.42c-0.39 -0.39 -1.02 -0.39 -1.41 0L13 " +
                    "6.17V3c0 -0.55 -0.45 -1 -1 -1s-1 0.45 -1 1v3.17L8.46 3.63c-0.39 -0.39 -1.02 -0.39 -1.41 " +
                    "0c-0.39 0.39 -0.39 1.03 0 1.42L11 9v2H9L5.05 7.05c-0.39 -0.39 -1.03 -0.39 -1.42 0c-0.39 " +
                    "0.39 -0.39 1.02 0 1.41L6.17 11H3c-0.55 0 -1 0.45 -1 1s0.45 1 1 1h3.17l-2.54 2.54c-0.39 " +
                    "0.39 -0.39 1.02 0 1.41c0.39 0.39 1.03 0.39 1.42 0L9 13h2v2l-3.95 3.95c-0.39 0.39 -0.39 " +
                    "1.03 0 1.42c0.39 0.39 1.02 0.39 1.41 0L11 17.83V21c0 0.55 0.45 1 1 1s1 -0.45 1 " +
                    "-1v-3.17l2.54 2.54c0.39 0.39 1.02 0.39 1.41 0c0.39 -0.39 0.39 -1.03 0 -1.42L13 " +
                    "15v-2h2l3.95 3.95c0.39 0.39 1.03 0.39 1.42 0c0.39 -0.39 0.39 -1.02 0 -1.41L17.83 " +
                    "13H21c0.55 0 1 -0.45 1 -1s-0.45 -1 -1 -1Z"
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
