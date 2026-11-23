package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherLevels.PRECIP_HEAVY
import com.savsir.skylayer.domain.model.WeatherLevels.PRECIP_LIGHT
import com.savsir.skylayer.domain.model.WeatherLevels.PRECIP_MODERATE

object WeatherCodeMapper {

    fun fromWmoCode(
        wmoCode: Int,
        isDaylight: Boolean,
        @Suppress("UNUSED_PARAMETER") windSpeedKmh: Double
    ): WeatherEffectType {
        return when (wmoCode) {
            0 -> if (isDaylight) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
            1, 2 -> WeatherEffectType.PARTLY_CLOUDY
            3 -> WeatherEffectType.CLOUDY
            45, 48 -> WeatherEffectType.FOG
            51, 53, 55, 56, 57 -> WeatherEffectType.DRIZZLE
            61, 63, 80, 81 -> WeatherEffectType.RAIN
            65, 82 -> WeatherEffectType.HEAVY_RAIN
            // Freezing rain: ice and rain together, closer to sleet than to plain rain
            66, 67 -> WeatherEffectType.SLEET
            71, 73, 75, 77, 85, 86 -> WeatherEffectType.SNOW
            95 -> WeatherEffectType.THUNDERSTORM
            // Thunderstorm with slight / heavy hail
            96, 99 -> WeatherEffectType.HAIL
            else -> if (isDaylight) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
        }
    }

    /**
     * Intensity of the code within the effect [fromWmoCode] picks for it, not on one global
     * scale: 65 (heavy rain) is the moderate end of HEAVY_RAIN, 82 (violent showers) its heavy end.
     * Taken from the code rather than a precipitation amount: the code is already a coarse,
     * provider-checked step, while amounts differ in units and time spans between providers.
     */
    fun precipitationLevelFromWmoCode(wmoCode: Int): Int = when (wmoCode) {
        // Drizzle: light, moderate, dense; freezing light, dense
        51, 56 -> PRECIP_LIGHT
        53 -> PRECIP_MODERATE
        55, 57 -> PRECIP_HEAVY
        // Rain: slight rain, slight showers / moderate rain, showers
        61, 80 -> PRECIP_LIGHT
        63, 81 -> PRECIP_MODERATE
        // Heavy rain: heavy rain / violent showers
        65 -> PRECIP_MODERATE
        82 -> PRECIP_HEAVY
        // Sleet: light / heavy freezing rain
        66 -> PRECIP_LIGHT
        67 -> PRECIP_HEAVY
        // Snow: slight, grains, slight showers / moderate / heavy, heavy showers
        71, 77, 85 -> PRECIP_LIGHT
        73 -> PRECIP_MODERATE
        75, 86 -> PRECIP_HEAVY
        // Thunderstorm; hail: slight / heavy
        95, 96 -> PRECIP_MODERATE
        99 -> PRECIP_HEAVY
        else -> PRECIP_MODERATE
    }

    /** Like [precipitationLevelFromWmoCode], for OpenWeatherMap condition ids. */
    fun precipitationLevelFromOpenWeatherId(conditionId: Int): Int = when (conditionId) {
        // Thunderstorm with light rain, light thunderstorm, with light drizzle / heavy variants
        200, 210, 230 -> PRECIP_LIGHT
        202, 212, 232 -> PRECIP_HEAVY
        // Drizzle: light intensity / heavy intensity
        300, 310 -> PRECIP_LIGHT
        302, 312, 314 -> PRECIP_HEAVY
        // Rain: light, light showers / moderate, showers
        500, 520 -> PRECIP_LIGHT
        501, 521 -> PRECIP_MODERATE
        // Heavy rain: heavy, heavy or ragged showers / very heavy, extreme
        502, 522, 531 -> PRECIP_MODERATE
        503, 504 -> PRECIP_HEAVY
        // Snow: light, light showers / heavy, heavy showers; sleet: light shower sleet, light
        // rain and snow (sleet, shower sleet, rain and snow and freezing rain are moderate)
        600, 612, 615, 620 -> PRECIP_LIGHT
        602, 622 -> PRECIP_HEAVY
        else -> PRECIP_MODERATE
    }

    fun fromOpenWeatherId(
        conditionId: Int,
        isDaylight: Boolean,
        @Suppress("UNUSED_PARAMETER") windSpeedKmh: Double
    ): WeatherEffectType {
        return when (conditionId) {
            in 200..299 -> WeatherEffectType.THUNDERSTORM
            in 300..399 -> WeatherEffectType.DRIZZLE
            500, 501, 520, 521 -> WeatherEffectType.RAIN
            // Freezing rain, sleet, shower sleet, rain and snow (checked before the ranges)
            511, in 611..616 -> WeatherEffectType.SLEET
            in 502..511, in 522..531 -> WeatherEffectType.HEAVY_RAIN
            in 600..699 -> WeatherEffectType.SNOW
            in 700..799 -> WeatherEffectType.FOG
            800 -> if (isDaylight) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
            801, 802 -> WeatherEffectType.PARTLY_CLOUDY
            803, 804 -> WeatherEffectType.CLOUDY
            else -> if (isDaylight) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
        }
    }
}
