package com.savsir.skylayer.domain.model

import androidx.annotation.StringRes
import com.savsir.skylayer.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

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
    SLEET(R.string.weather_sleet),
    /** Thunderstorm with hail: storm, rain and bouncing ice pellets. */
    HAIL(R.string.weather_hail)
}

enum class EffectSourceMode {
    LIVE,
    PREVIEW
}

enum class PreviewDaylightMode(
    /** The light this mode forces in the Studio preview; null for AUTO (follows the clock). */
    val forcedPhase: DaylightPhase?
) {
    AUTO(null),
    DAY(DaylightPhase.DAY),
    NIGHT(DaylightPhase.NIGHT)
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
    val cloudLevel: Int? = null,
    /** Sync that first saw the last rain stopped; null while it rains or long after. */
    val rainEndedAtMillis: Long? = null,
    /** Sticky frost-on-glass level from the temperature ([WeatherLevels.frostLevel]). */
    val frostLevel: Int? = null,
    /** Desert dust near the ground in µg/m³ (Open-Meteo air quality); null when unknown. */
    val dustMicrograms: Double? = null,
    /** Sticky dust haze level ([WeatherLevels.dustLevel]). */
    val dustLevel: Int? = null,
    /** Sticky heat shimmer level ([WeatherLevels.heatLevel]). */
    val heatLevel: Int? = null,
    val apparentTemperatureCelsius: Double? = null,
    val relativeHumidityPercent: Int? = null,
    val pressureHpa: Double? = null,
    val windGustsKmh: Double? = null,
    val dewPointCelsius: Double? = null,
    val visibilityMeters: Double? = null
) {
    /** Within the hour after rain stopped: a few drops are left drying on the glass. */
    fun isAfterRainAt(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val ended = rainEndedAtMillis ?: return false
        return nowMillis - ended in 0L until WeatherLevels.AFTER_RAIN_MS
    }

    /** When the drops left after rain are gone, or null when there are none to wait for. */
    fun afterRainEndsAt(nowMillis: Long = System.currentTimeMillis()): Long? =
        rainEndedAtMillis?.plus(WeatherLevels.AFTER_RAIN_MS)?.takeIf { it > nowMillis }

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

    /** [DaylightPhase] at [nowMillis]; without sunrise/sunset data just day or night. */
    fun daylightPhaseAt(nowMillis: Long = System.currentTimeMillis()): DaylightPhase {
        val sunrise = sunriseEpochMillis
        val sunset = sunsetEpochMillis
        if (sunrise != null && sunset != null && sunset > sunrise) {
            val daylightSpan = (sunset - sunrise).coerceIn(0L, SkyClock.DAY_MS)
            val elapsedSinceSunrise = ((nowMillis - sunrise) % SkyClock.DAY_MS + SkyClock.DAY_MS) % SkyClock.DAY_MS
            return SkyClock.phaseAt(elapsedSinceSunrise, daylightSpan)
        }
        return if (isDaylight) DaylightPhase.DAY else DaylightPhase.NIGHT
    }

    /**
     * When [daylightPhaseAt] (and so also [isDaylightAt]) changes next, or null without
     * sunrise/sunset data.
     */
    fun nextLightChangeAt(nowMillis: Long = System.currentTimeMillis()): Long? {
        val sunrise = sunriseEpochMillis ?: return null
        val sunset = sunsetEpochMillis ?: return null
        if (sunset <= sunrise) return null
        val daylightSpan = (sunset - sunrise).coerceIn(0L, SkyClock.DAY_MS)
        val elapsedSinceSunrise = ((nowMillis - sunrise) % SkyClock.DAY_MS + SkyClock.DAY_MS) % SkyClock.DAY_MS
        return nowMillis + SkyClock.untilNextBoundary(elapsedSinceSunrise, daylightSpan)
    }

    /** [SkyMoment] at [nowMillis]; without sunrise/sunset data just noon or night. */
    fun skyMomentAt(nowMillis: Long = System.currentTimeMillis()): SkyMoment {
        val sunrise = sunriseEpochMillis
        val sunset = sunsetEpochMillis
        if (sunrise != null && sunset != null && sunset > sunrise) {
            val daylightSpan = (sunset - sunrise).coerceIn(0L, SkyClock.DAY_MS)
            val elapsedSinceSunrise = ((nowMillis - sunrise) % SkyClock.DAY_MS + SkyClock.DAY_MS) % SkyClock.DAY_MS
            return SkyMoment.at(elapsedSinceSunrise, daylightSpan)
        }
        return if (isDaylight) SkyMoment.NOON else SkyMoment.NIGHT
    }

    /** When [skyMomentAt] changes next, or null without sunrise/sunset data. */
    fun nextSkyMomentChangeAt(nowMillis: Long = System.currentTimeMillis()): Long? {
        val sunrise = sunriseEpochMillis ?: return null
        val sunset = sunsetEpochMillis ?: return null
        if (sunset <= sunrise) return null
        val daylightSpan = (sunset - sunrise).coerceIn(0L, SkyClock.DAY_MS)
        val elapsedSinceSunrise = ((nowMillis - sunrise) % SkyClock.DAY_MS + SkyClock.DAY_MS) % SkyClock.DAY_MS
        return nowMillis + SkyMoment.untilNext(elapsedSinceSunrise, daylightSpan)
    }

    /** Where the sun stands at [nowMillis]; midday without sunrise/sunset data. */
    fun sunPositionAt(nowMillis: Long = System.currentTimeMillis()): SunPosition {
        val southern = (latitude ?: 0.0) < 0.0
        val sunrise = sunriseEpochMillis
        val sunset = sunsetEpochMillis
        if (sunrise == null || sunset == null || sunset <= sunrise) return SunPosition(SunPosition.MIDDAY, southern)
        val daylightSpan = (sunset - sunrise).coerceIn(0L, SkyClock.DAY_MS)
        val elapsed = ((nowMillis - sunrise) % SkyClock.DAY_MS + SkyClock.DAY_MS) % SkyClock.DAY_MS
        return SunPosition(SunPosition.slotFor(elapsed.coerceAtMost(daylightSpan - 1), daylightSpan), southern)
    }

    /** When [sunPositionAt] changes slot next (only by day), or null. */
    fun nextSunSlotChangeAt(nowMillis: Long = System.currentTimeMillis()): Long? {
        val sunrise = sunriseEpochMillis ?: return null
        val sunset = sunsetEpochMillis ?: return null
        if (sunset <= sunrise) return null
        val daylightSpan = (sunset - sunrise).coerceIn(0L, SkyClock.DAY_MS)
        val elapsed = ((nowMillis - sunrise) % SkyClock.DAY_MS + SkyClock.DAY_MS) % SkyClock.DAY_MS
        return SunPosition.untilNextSlot(elapsed, daylightSpan)?.let { nowMillis + it }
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
) {
    /** Province/state, unless it only repeats the city's own name (İstanbul, İstanbul). */
    fun region(): String? =
        admin1?.trim()?.takeIf { it.isNotBlank() && !it.equals(name.trim(), ignoreCase = true) }

    /**
     * The name shown once the city is picked: "Altınova, Yalova" — city and province, like a
     * located place reads. The country stands in only when there is no province to tell it apart.
     */
    fun displayName(): String {
        val second = region() ?: country.trim().takeIf { it.isNotBlank() }
        return listOfNotNull(name.trim(), second).joinToString(", ")
    }
}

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
    val wallpaperOffsetY: Float = 0f,
    /**
     * Draw a sky in the colors of the hour ([SkyPalette]) instead of the photo. The photo, its
     * mask and its framing stay stored, so turning this off brings them back.
     */
    val skyBackground: Boolean = false
) {
    /** Whether the photo is what is drawn (and can be framed). */
    val showsPhoto: Boolean
        get() = wallpaperPath != null && !skyBackground

    /** Whether the user has chosen anything to draw the weather on. */
    val hasBackground: Boolean
        get() = wallpaperPath != null || skyBackground
}

@Serializable
data class UserSettings(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val providerType: WeatherProviderType = WeatherProviderType.OPEN_METEO,
    /** The Open-Meteo model the weather comes from (see [ForecastModel]). */
    val forecastModel: ForecastModel = ForecastModel.BEST_MATCH,
    val openWeatherApiKey: String = "",
    val locationMode: LocationMode = LocationMode.GPS,
    val manualCityName: String = "",
    val manualLatitude: Double? = null,
    val manualLongitude: Double? = null,
    val syncInterval: SyncInterval = SyncInterval.ONE_HOUR,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val windSpeedUnit: WindSpeedUnit = WindSpeedUnit.KMH,
    val pressureUnit: PressureUnit = PressureUnit.HPA,
    val precipitationUnit: PrecipitationUnit = PrecipitationUnit.MM,
    val effectDuration: EffectDuration = EffectDuration.DEFAULT,
    val replayOnHomeReturn: Boolean = false,
    /** Alerts the background sync may send for the current location (see [WeatherAlertEvaluator]). */
    val enabledAlerts: Set<WeatherAlertType> = emptySet(),
    /** Time of day (minutes since midnight) of the morning summary; null when it is off. */
    val dailySummaryMinutes: Int? = null,
    val quietHoursEnabled: Boolean = true,
    val quietStartMinutes: Int = WeatherAlertEvaluator.QUIET_START_HOUR * 60,
    val quietEndMinutes: Int = WeatherAlertEvaluator.QUIET_END_HOUR * 60,
    val alertThresholds: AlertThresholds = AlertThresholds()
)

@Serializable
data class SkyLayerSnapshot(
    val config: WallpaperConfig = WallpaperConfig(),
    val weather: WeatherState = WeatherState(),
    val settings: UserSettings = UserSettings(),
    /**
     * Time the snapshot is drawn at instead of now: set only by the Studio's day-flow slider.
     * Never stored or sent to the bake process.
     */
    @Transient val clockOverrideMillis: Long? = null
) {
    private val now: Long
        get() = clockOverrideMillis ?: System.currentTimeMillis()

    val activeEffectType: WeatherEffectType
        get() = weather.resolveEffectType(now)

    val activeIsDaylight: Boolean
        get() = weather.isDaylightAt(now)

    /** Light over the wallpaper; golden only where [DaylightPhase.allowsGolden]. */
    val activeDaylightPhase: DaylightPhase
        get() {
            val t = now
            return weather.daylightPhaseAt(t).under(weather.resolveEffectType(t))
        }

    /**
     * Light of the Studio preview: plain day or night when forced, otherwise the live phase while
     * it agrees with the preview's day or night (plain day or night when it does not).
     */
    val studioPreviewDaylightPhase: DaylightPhase
        get() {
            val t = now
            if (config.sourceMode != EffectSourceMode.PREVIEW) {
                return weather.daylightPhaseAt(t).under(weather.resolveEffectType(t))
            }
            val isDay = previewIsDaylightAt(t)
            val live = weather.daylightPhaseAt(t)
            val phase = config.previewDaylightMode.forcedPhase ?: when {
                live.isDay == isDay -> live
                isDay -> DaylightPhase.DAY
                else -> DaylightPhase.NIGHT
            }
            return phase.under(previewEffectTypeAt(t))
        }

    /** Colors of the sky background, or null when the photo is drawn. */
    val activeSkyPalette: SkyPalette?
        get() {
            if (!config.skyBackground) return null
            val t = now
            return SkyPalette.of(weather.skyMomentAt(t), weather.resolveEffectType(t))
        }

    /** Like [studioPreviewDaylightPhase]: the live moment unless the preview forces day or night. */
    val studioPreviewSkyPalette: SkyPalette?
        get() {
            if (!config.skyBackground) return null
            val t = now
            if (config.sourceMode != EffectSourceMode.PREVIEW) {
                return SkyPalette.of(weather.skyMomentAt(t), weather.resolveEffectType(t))
            }
            val isDay = previewIsDaylightAt(t)
            val live = weather.skyMomentAt(t)
            val moment = when {
                config.previewDaylightMode.forcedPhase == null && live.isDay == isDay -> live
                isDay -> SkyMoment.NOON
                else -> SkyMoment.NIGHT
            }
            return SkyPalette.of(moment, previewEffectTypeAt(t))
        }

    /** The moon of tonight, or null for effects that do not show it (only its look matters). */
    val activeMoonPhase: MoonPhase?
        get() {
            val t = now
            return moonPhaseFor(weather.resolveEffectType(t), weather.isDaylightAt(t), t)
        }

    val studioPreviewMoonPhase: MoonPhase?
        get() {
            val t = now
            return moonPhaseFor(previewEffectTypeAt(t), previewIsDaylightAt(t), t)
        }

    private fun moonPhaseFor(effect: WeatherEffectType, isDay: Boolean, t: Long): MoonPhase? {
        val moonUp = !isDay && (effect == WeatherEffectType.CLEAR_NIGHT || effect == WeatherEffectType.PARTLY_CLOUDY)
        if (!moonUp) return null
        return MoonPhase.at(t, weather.latitude).copy(eclipsed = SkyCalendar.isTotalLunarEclipseAt(t))
    }

    /** The sun's place in the sky, or null for effects that do not show it (only its look matters). */
    val activeSunPosition: SunPosition?
        get() {
            val t = now
            return sunPositionFor(weather.resolveEffectType(t), weather.isDaylightAt(t), t)
        }

    val studioPreviewSunPosition: SunPosition?
        get() {
            val t = now
            if (config.sourceMode != EffectSourceMode.PREVIEW) {
                return sunPositionFor(weather.resolveEffectType(t), weather.isDaylightAt(t), t)
            }
            val effect = previewEffectTypeAt(t)
            val isDay = previewIsDaylightAt(t)
            val sunUp = isDay && (effect == WeatherEffectType.CLEAR_DAY || effect == WeatherEffectType.PARTLY_CLOUDY)
            if (!sunUp) return null
            val southern = (weather.latitude ?: 0.0) < 0.0
            val forced = config.previewDaylightMode.forcedPhase
            if (forced != null) {
                val slot = when (forced) {
                    DaylightPhase.DAY -> SunPosition.MIDDAY
                    DaylightPhase.GOLDEN -> SunPosition.AFTERNOON
                    DaylightPhase.TWILIGHT, DaylightPhase.NIGHT -> return null
                }
                return SunPosition(slot, southern)
            }
            // A day forced by the Studio's day/night test at night has no real sun position: midday
            return if (weather.isDaylightAt(t)) weather.sunPositionAt(t) else SunPosition(SunPosition.MIDDAY, southern)
        }

    private fun sunPositionFor(effect: WeatherEffectType, isDay: Boolean, t: Long): SunPosition? {
        val sunUp = isDay && (effect == WeatherEffectType.CLEAR_DAY || effect == WeatherEffectType.PARTLY_CLOUDY)
        if (!sunUp) return null
        // A day forced by the Studio's day/night test at night has no real sun position: midday
        return if (weather.isDaylightAt(t)) weather.sunPositionAt(t) else SunPosition(SunPosition.MIDDAY, (weather.latitude ?: 0.0) < 0.0)
    }

    /** A meteor shower night under a clear night sky: many more shooting stars. */
    val activeMeteorShower: Boolean
        get() {
            val t = now
            return meteorShowerFor(weather.resolveEffectType(t), t)
        }

    val studioPreviewMeteorShower: Boolean
        get() {
            val t = now
            return meteorShowerFor(previewEffectTypeAt(t), t)
        }

    private fun meteorShowerFor(effect: WeatherEffectType, t: Long): Boolean =
        effect == WeatherEffectType.CLEAR_NIGHT && SkyCalendar.isMeteorShowerNight(t)

    /** Levels of [activeEffectType]; fields it does not draw are neutral (see [EffectLevels.relevantTo]). */
    val activeEffectLevels: EffectLevels
        get() {
            val t = now
            return WeatherLevels.effectLevels(weather, t)
                .relevantTo(weather.resolveEffectType(t), weather.isDaylightAt(t))
        }

    /**
     * Levels for the Studio preview. A chosen preview effect shows its usual look plus the real
     * wind: the cloud cover or rain intensity of the actual weather would say nothing about it.
     */
    val studioPreviewEffectLevels: EffectLevels
        get() {
            val t = now
            if (config.sourceMode != EffectSourceMode.PREVIEW) {
                return WeatherLevels.effectLevels(weather, t)
                    .relevantTo(weather.resolveEffectType(t), weather.isDaylightAt(t))
            }
            val live = WeatherLevels.effectLevels(weather, t)
            // Frost and dust are about the real air, whatever effect is being previewed
            return EffectLevels(
                wind = live.wind,
                windBlowsRight = live.windBlowsRight,
                frost = live.frost,
                dust = live.dust,
                heat = live.heat
            ).relevantTo(previewEffectTypeAt(t), previewIsDaylightAt(t))
        }

    val studioPreviewIsDaylight: Boolean
        get() = previewIsDaylightAt(now)

    val studioPreviewEffectType: WeatherEffectType
        get() = previewEffectTypeAt(now)

    private fun previewIsDaylightAt(t: Long): Boolean =
        if (config.sourceMode == EffectSourceMode.PREVIEW) {
            config.previewDaylightMode.forcedPhase?.isDay ?: when (config.previewEffectType) {
                WeatherEffectType.CLEAR_DAY -> true
                WeatherEffectType.CLEAR_NIGHT -> false
                else -> weather.isDaylightAt(t)
            }
        } else {
            weather.isDaylightAt(t)
        }

    private fun previewEffectTypeAt(t: Long): WeatherEffectType =
        if (config.sourceMode == EffectSourceMode.PREVIEW) {
            when (config.previewEffectType) {
                WeatherEffectType.CLEAR_DAY,
                WeatherEffectType.CLEAR_NIGHT -> {
                    if (previewIsDaylightAt(t)) WeatherEffectType.CLEAR_DAY else WeatherEffectType.CLEAR_NIGHT
                }
                else -> config.previewEffectType
            }
        } else {
            weather.resolveEffectType(t)
        }
}
