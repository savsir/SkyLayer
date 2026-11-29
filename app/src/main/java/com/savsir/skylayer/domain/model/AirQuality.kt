package com.savsir.skylayer.domain.model

import androidx.annotation.StringRes
import com.savsir.skylayer.R
import kotlinx.serialization.Serializable

/** Air quality now (Open-Meteo / CAMS): the European AQI and the particles behind it, in µg/m³. */
@Serializable
data class AirQuality(
    val europeanAqi: Int? = null,
    val pm25: Double? = null,
    val pm10: Double? = null,
    val dust: Double? = null
)

/** The European AQI bands: 0–20, 21–40, 41–60, 61–80, 81–100, above 100. */
enum class AqiLevel(@param:StringRes val labelRes: Int) {
    GOOD(R.string.aqi_good),
    FAIR(R.string.aqi_fair),
    MODERATE(R.string.aqi_moderate),
    POOR(R.string.aqi_poor),
    VERY_POOR(R.string.aqi_very_poor),
    EXTREMELY_POOR(R.string.aqi_extremely_poor);

    companion object {
        fun fromEuropeanAqi(aqi: Int): AqiLevel = when {
            aqi <= 20 -> GOOD
            aqi <= 40 -> FAIR
            aqi <= 60 -> MODERATE
            aqi <= 80 -> POOR
            aqi <= 100 -> VERY_POOR
            else -> EXTREMELY_POOR
        }
    }
}
