package com.savsir.skylayer.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dehaze
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.SevereCold
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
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
    WeatherEffectType.SLEET -> Icons.Rounded.SevereCold
    WeatherEffectType.HAIL -> Icons.Rounded.BubbleChart
}
