package com.savsir.skylayer.domain.model

import androidx.annotation.StringRes
import com.savsir.skylayer.R
import kotlinx.serialization.Serializable

enum class WeatherEffectType(@param:StringRes val labelRes: Int) {
    CLEAR_DAY(R.string.weather_clear_day),
    CLEAR_NIGHT(R.string.weather_clear_night),
    PARTLY_CLOUDY(R.string.weather_partly_cloudy),
    CLOUDY(R.string.weather_cloudy),
    FOG(R.string.weather_fog),
    DRIZZLE(R.string.weather_drizzle),
    RAIN(R.string.weather_rain),
    HEAVY_RAIN(R.string.weather_heavy_rain),
    THUNDERSTORM(R.string.weather_thunderstorm),
    SNOW(R.string.weather_snow),
    /** Rain mixed with snow (sleet, freezing rain): drawn as both at once. */
    SLEET(R.string.weather_sleet)
}

enum class EffectSourceMode {
    LIVE,
    PREVIEW
}

enum class PreviewDaylightMode {
    AUTO,
    DAY,
    NIGHT
}

enum class WeatherProviderType {
    OPEN_METEO,
    OPEN_WEATHER_MAP
}

enum class LocationMode {
    GPS,
    MANUAL_CITY
}

enum class TemperatureUnit {
    CELSIUS,
    FAHRENHEIT
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    TURKISH("tr")
}

enum class SyncInterval(val minutes: Long) {
    THIRTY_MINUTES(30L),
    ONE_HOUR(60L),
    THREE_HOURS(180L)
}

enum class EffectDuration(val seconds: Int) {
    FIVE_SECONDS(5),
    TEN_SECONDS(10);

    companion object {
        val DEFAULT = FIVE_SECONDS

        /** Maps a stored value to an option; removed legacy values (15/20/30) fall back to [DEFAULT]. */
        fun fromSeconds(seconds: Int?): EffectDuration =
            entries.firstOrNull { it.seconds == seconds } ?: DEFAULT
    }
}

@Serializable
data class WeatherState(
    val effectType: WeatherEffectType = WeatherEffectType.CLEAR_DAY,
    val temperatureCelsius: Double = 21.0,
    val windSpeedKmh: Double = 8.0,
    val cloudCoverPercent: Int = 10,
    val isDaylight: Boolean = true,
    val sunriseEpochMillis: Long? = null,
    val sunsetEpochMillis: Long? = null,
    val locationName: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val updatedAtMillis: Long = 0L,
    val providerType: WeatherProviderType = WeatherProviderType.OPEN_METEO,
    /** Meteorological direction the wind comes from, in degrees; null when not reported. */
    val windDirectionDegrees: Double? = null,
    /** Intensity within the effect, from the provider's condition code (see [WeatherLevels]). */
    val precipitationLevel: Int = WeatherLevels.PRECIP_MODERATE,
    /** Sticky levels filled by [WeatherLevels.settle]; null in states saved before they existed. */
    val windLevel: Int? = null,
    val windBlowsRight: Boolean? = null,
    val cloudLevel: Int? = null
) {
    fun isDaylightAt(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val sunrise = sunriseEpochMillis
        val sunset = sunsetEpochMillis
        if (sunrise != null && sunset != null && sunset > sunrise) {
            val dayMs = 86_400_000L
            val daylightSpan = (sunset - sunrise).coerceIn(0L, dayMs)
            val elapsedSinceSunrise = ((nowMillis - sunrise) % dayMs + dayMs) % dayMs
            return elapsedSinceSunrise < daylightSpan
        }
        return isDaylight
    }

    /**
     * When [isDaylightAt] flips next (the next sunrise or sunset, repeated daily like
     * [isDaylightAt] does), or null without sunrise/sunset data.
     */
    fun nextDaylightChangeAt(nowMillis: Long = System.currentTimeMillis()): Long? {
        val sunrise = sunriseEpochMillis ?: return null
        val sunset = sunsetEpochMillis ?: return null
        if (sunset <= sunrise) return null
        val dayMs = 86_400_000L
        val daylightSpan = (sunset - sunrise).coerceIn(0L, dayMs)
        val elapsedSinceSunrise = ((nowMillis - sunrise) % dayMs + dayMs) % dayMs
        return if (elapsedSinceSunrise < daylightSpan) {
            nowMillis + (daylightSpan - elapsedSinceSunrise)
        } else {
            nowMillis + (dayMs - elapsedSinceSunrise)
        }
    }

    fun resolveEffectType(nowMillis: Long = System.currentTimeMillis()): WeatherEffectType {
        val daylightNow = isDaylightAt(nowMillis)
        return when (effectType) {
            WeatherEffectType.CLEAR_DAY,
            WeatherEffectType.CLEAR_NIGHT -> {
                if (daylightNow) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
            }
            else -> effectType
        }
    }
}

data class CitySearchResult(
    val name: String,
    val country: String,
    val admin1: String? = null,
    val latitude: Double,
    val longitude: Double
)

@Serializable
data class WallpaperConfig(
    val wallpaperPath: String? = null,
    val maskPath: String? = null,
    val hasSubjectMask: Boolean = false,
    val depthEnabled: Boolean = true,
    val sourceMode: EffectSourceMode = EffectSourceMode.LIVE,
    val previewEffectType: WeatherEffectType = WeatherEffectType.RAIN,
    val previewDaylightMode: PreviewDaylightMode = PreviewDaylightMode.AUTO,
    val intensity: Float = 0.72f,
    val batterySaverAdaptive: Boolean = true,
    val seedColorInt: Int? = null,
    val wallpaperVersion: Long = 0L,
    val wallpaperScale: Float = 1f,
    val wallpaperOffsetX: Float = 0f,
    val wallpaperOffsetY: Float = 0f
)

@Serializable
data class UserSettings(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val providerType: WeatherProviderType = WeatherProviderType.OPEN_METEO,
    val openWeatherApiKey: String = "",
    val locationMode: LocationMode = LocationMode.GPS,
    val manualCityName: String = "",
    val manualLatitude: Double? = null,
    val manualLongitude: Double? = null,
    val syncInterval: SyncInterval = SyncInterval.ONE_HOUR,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val effectDuration: EffectDuration = EffectDuration.DEFAULT,
    val replayOnHomeReturn: Boolean = false
)

@Serializable
data class SkyLayerSnapshot(
    val config: WallpaperConfig = WallpaperConfig(),
    val weather: WeatherState = WeatherState(),
    val settings: UserSettings = UserSettings()
) {
    val activeEffectType: WeatherEffectType
        get() = weather.resolveEffectType()

    val activeIsDaylight: Boolean
        get() = weather.isDaylightAt()

    /** Levels of [activeEffectType]; fields it does not draw are neutral (see [EffectLevels.relevantTo]). */
    val activeEffectLevels: EffectLevels
        get() = WeatherLevels.effectLevels(weather).relevantTo(activeEffectType)

    /**
     * Levels for the Studio preview. A chosen preview effect shows its usual look plus the real
     * wind: the cloud cover or rain intensity of the actual weather would say nothing about it.
     */
    val studioPreviewEffectLevels: EffectLevels
        get() = if (config.sourceMode == EffectSourceMode.PREVIEW) {
            val live = WeatherLevels.effectLevels(weather)
            EffectLevels(wind = live.wind, windBlowsRight = live.windBlowsRight)
                .relevantTo(studioPreviewEffectType)
        } else {
            activeEffectLevels
        }

    val studioPreviewIsDaylight: Boolean
        get() = if (config.sourceMode == EffectSourceMode.PREVIEW) {
            when (config.previewDaylightMode) {
                PreviewDaylightMode.DAY -> true
                PreviewDaylightMode.NIGHT -> false
                PreviewDaylightMode.AUTO -> when (config.previewEffectType) {
                    WeatherEffectType.CLEAR_DAY -> true
                    WeatherEffectType.CLEAR_NIGHT -> false
                    else -> weather.isDaylightAt()
                }
            }
        } else {
            weather.isDaylightAt()
        }

    val studioPreviewEffectType: WeatherEffectType
        get() = if (config.sourceMode == EffectSourceMode.PREVIEW) {
            when (config.previewEffectType) {
                WeatherEffectType.CLEAR_DAY,
                WeatherEffectType.CLEAR_NIGHT -> {
                    if (studioPreviewIsDaylight) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
                }
                else -> config.previewEffectType
            }
        } else {
            activeEffectType
        }
}
