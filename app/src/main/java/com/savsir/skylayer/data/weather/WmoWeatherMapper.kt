package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.WeatherEffectType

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
            61, 63, 66, 80, 81 -> WeatherEffectType.RAIN
            65, 67, 82 -> WeatherEffectType.HEAVY_RAIN
            71, 73, 75, 77, 85, 86 -> WeatherEffectType.SNOW
            95, 96, 99 -> WeatherEffectType.THUNDERSTORM
            else -> if (isDaylight) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
        }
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
