package com.savsir.skylayer.domain.model

import kotlin.math.abs
import kotlin.math.sin

/**
 * The coarse inputs a weather effect is drawn from, beyond its [WeatherEffectType].
 *
 * Effects never see raw wind speed or cloud cover: each cycle is pre-rendered into a video clip
 * keyed on everything that changes its pixels, so a value that wanders by a few km/h or percent
 * between syncs would bake a new clip every time. Only a change of level does.
 *
 * @param wind 0 calm … [WeatherLevels.WIND_LEVEL_MAX] gale.
 * @param windBlowsRight whether rain and snow drift to the right of the screen (wind from the west).
 * @param cloud 0 few … [WeatherLevels.CLOUD_LEVEL_MAX] overcast; null = the effect's usual sky.
 * @param precipitation one of [WeatherLevels.PRECIP_LIGHT], [WeatherLevels.PRECIP_MODERATE] or
 * [WeatherLevels.PRECIP_HEAVY], relative to the effect (light heavy rain is still heavy rain).
 */
data class EffectLevels(
    val wind: Int = WeatherLevels.WIND_LIGHT,
    val windBlowsRight: Boolean = false,
    val cloud: Int? = null,
    val precipitation: Int = WeatherLevels.PRECIP_MODERATE,
    /** Rain stopped within the hour: drying drops on the glass of a dry sky. */
    val afterRain: Boolean = false,
    /** Frost on the glass, 0 none … [WeatherLevels.FROST_LEVEL_MAX]; drawn over any effect. */
    val frost: Int = 0,
    /** Desert dust haze, 0 none … [WeatherLevels.DUST_LEVEL_MAX]; drawn over any effect. */
    val dust: Int = 0,
    /** Heat shimmer above hot ground (0 or 1); only under a sunny sky. */
    val heat: Int = 0
) {
    /**
     * The same levels with everything [effect] does not draw reset to its default, so the clip key
     * of, say, a sunny sky ignores the wind and a cloudy one ignores rain intensity.
     */
    fun relevantTo(effect: WeatherEffectType, isDaylight: Boolean = true): EffectLevels {
        val precipitating = effect.isPrecipitation()
        val clouded = effect == WeatherEffectType.PARTLY_CLOUDY || effect == WeatherEffectType.CLOUDY
        val windy = precipitating && wind > WeatherLevels.WIND_CALM
        return EffectLevels(
            wind = if (precipitating) wind else NEUTRAL.wind,
            // Calm rain falls almost straight down; its direction would only split clips
            windBlowsRight = if (windy) windBlowsRight else NEUTRAL.windBlowsRight,
            cloud = if (clouded) cloud else null,
            precipitation = if (precipitating) precipitation else NEUTRAL.precipitation,
            afterRain = afterRain && !precipitating,
            frost = frost,
            dust = dust,
            heat = if (isDaylight && (effect == WeatherEffectType.CLEAR_DAY || effect == WeatherEffectType.PARTLY_CLOUDY)) heat else 0
        )
    }

    companion object {
        /** What the effects looked like before levels existed. */
        val NEUTRAL = EffectLevels()
    }
}

fun WeatherEffectType.isPrecipitation(): Boolean = when (this) {
    WeatherEffectType.DRIZZLE,
    WeatherEffectType.RAIN,
    WeatherEffectType.HEAVY_RAIN,
    WeatherEffectType.THUNDERSTORM,
    WeatherEffectType.SNOW,
    WeatherEffectType.SLEET,
    WeatherEffectType.HAIL -> true
    else -> false
}

/**
 * Turns raw weather values into [EffectLevels].
 *
 * Level edges alone would still flip back and forth when a value hovers around an edge (19 km/h,
 * 21 km/h, 19 km/h …), each flip baking a clip. So a level, once reached, is kept until the value
 * moves past the edge by a margin ([settle] feeds the previous sync's levels back in).
 */
object WeatherLevels {

    const val WIND_CALM = 0
    const val WIND_LIGHT = 1
    const val WIND_LEVEL_MAX = 4

    const val CLOUD_LEVEL_MAX = 3

    const val PRECIP_LIGHT = 0
    const val PRECIP_MODERATE = 1
    const val PRECIP_HEAVY = 2

    /**
     * km/h where calm (0) turns light (1), moderate (2), strong (3) and gale (4); roughly the
     * Beaufort steps where rain visibly starts to slant more.
     */
    private val WIND_EDGES_KMH = doubleArrayOf(10.0, 20.0, 30.0, 42.0)
    private const val WIND_MARGIN_KMH = 3.0

    /** Percent where few (0) turns scattered (1), broken (2) and overcast (3). */
    private val CLOUD_EDGES_PERCENT = doubleArrayOf(30.0, 60.0, 85.0)
    private const val CLOUD_MARGIN_PERCENT = 6.0

    /**
     * The east-west share of the wind must reach sin(20°) against the current drift to flip it,
     * so a wind from due north or south (no sideways share) does not flip on every sync.
     */
    private const val WIND_FLIP_SHARE = 0.34

    fun windLevel(speedKmh: Double, previous: Int? = null): Int =
        levelWithHysteresis(speedKmh, WIND_EDGES_KMH, WIND_MARGIN_KMH, previous)

    fun cloudLevel(coverPercent: Int, previous: Int? = null): Int =
        levelWithHysteresis(coverPercent.toDouble(), CLOUD_EDGES_PERCENT, CLOUD_MARGIN_PERCENT, previous)

    /**
     * @param fromDegrees meteorological direction the wind comes from (270 = from the west, so it
     * blows to the east, drawn as to the right). Null keeps [previous].
     */
    fun windBlowsRight(fromDegrees: Double?, previous: Boolean? = null): Boolean? {
        if (fromDegrees == null || fromDegrees.isNaN()) return previous
        val eastward = -sin(Math.toRadians(fromDegrees))
        val wantsRight = eastward > 0.0
        if (previous == null) return wantsRight
        if (wantsRight == previous) return previous
        return if (abs(eastward) >= WIND_FLIP_SHARE) wantsRight else previous
    }

    /**
     * Fills the levels of a freshly fetched [fresh] state, sticking to [previous]'s levels while
     * the values stay within the margins. [previous] is the state saved by the last sync.
     */
    fun settle(fresh: WeatherState, previous: WeatherState?): WeatherState {
        val prior = previous?.takeIf { it.updatedAtMillis > 0L }
        val windLevel = windLevel(fresh.windSpeedKmh, prior?.windLevel)
        // Calm air has no visible direction; keep the last one rather than following noise
        val blowsRight = if (windLevel == WIND_CALM) {
            prior?.windBlowsRight ?: windBlowsRight(fresh.windDirectionDegrees)
        } else {
            windBlowsRight(fresh.windDirectionDegrees, prior?.windBlowsRight)
        }
        val effect = sleetByTemperature(fresh, prior)
        val now = fresh.updatedAtMillis
        val recentPrior = prior?.takeIf { (now - it.updatedAtMillis) in 0L..RAIN_END_MAX_GAP_MS }
        val rainEndedAt = when {
            effect.isPrecipitation() -> null
            // Only when the last sync is recent: after a long gap the rain is long gone
            recentPrior != null && recentPrior.effectType.isWet() -> now
            else -> prior?.rainEndedAtMillis?.takeIf { (now - it) in 0L until AFTER_RAIN_MS }
        }
        val dustLevel = when {
            fresh.dustMicrograms != null -> dustLevel(fresh.dustMicrograms, prior?.dustLevel)
            recentPrior != null -> recentPrior.dustLevel
            else -> null
        }
        return fresh.copy(
            effectType = effect,
            frostLevel = frostLevel(fresh.temperatureCelsius, prior?.frostLevel),
            dustLevel = dustLevel,
            heatLevel = heatLevel(fresh.temperatureCelsius, prior?.heatLevel),
            rainEndedAtMillis = rainEndedAt,
            windLevel = windLevel,
            windBlowsRight = blowsRight,
            cloudLevel = cloudLevel(fresh.cloudCoverPercent, prior?.cloudLevel)
        )
    }

    /**
     * Open-Meteo has no code for rain mixed with snow; near freezing it reports either rain or
     * snow. Rain at or below [SLEET_RAIN_MAX_C] and snow at or above [SLEET_SNOW_MIN_C] are drawn
     * as sleet. Once sleet, both thresholds widen to [SLEET_STICKY_C], so a temperature
     * wandering around a threshold does not switch the effect (and its clip) on every sync.
     * Heavy rain and thunderstorms stay as they are: their look matters more than the mix.
     */
    internal fun sleetByTemperature(fresh: WeatherState, prior: WeatherState?): WeatherEffectType {
        val wasSleet = prior?.effectType == WeatherEffectType.SLEET
        val t = fresh.temperatureCelsius
        if (t.isNaN()) return fresh.effectType
        return when (fresh.effectType) {
            WeatherEffectType.RAIN ->
                if (t <= (if (wasSleet) SLEET_STICKY_C else SLEET_RAIN_MAX_C)) WeatherEffectType.SLEET else fresh.effectType
            WeatherEffectType.SNOW ->
                if (t >= (if (wasSleet) SLEET_STICKY_C else SLEET_SNOW_MIN_C)) WeatherEffectType.SLEET else fresh.effectType
            else -> fresh.effectType
        }
    }

    /**
     * Frost on the glass: 1 at or below 0 °C, 2 at or below −5 °C, with a 1 °C margin so a
     * temperature around freezing does not frost and thaw the glass on every sync.
     */
    fun frostLevel(temperatureCelsius: Double, previous: Int? = null): Int =
        levelWithHysteresis(-temperatureCelsius, FROST_EDGES_BELOW_ZERO_C, FROST_MARGIN_C, previous)

    /** Dust haze: 1 from 50 µg/m³ (visible haze), 2 from 150 µg/m³ (a dust episode). */
    fun dustLevel(micrograms: Double, previous: Int? = null): Int =
        levelWithHysteresis(micrograms, DUST_EDGES_UG, DUST_MARGIN_UG, previous)

    /** Heat shimmer from 33 °C, kept until it is clearly cooler (1.5 °C margin). */
    fun heatLevel(temperatureCelsius: Double, previous: Int? = null): Int =
        levelWithHysteresis(temperatureCelsius, HEAT_EDGES_C, HEAT_MARGIN_C, previous)

    private val HEAT_EDGES_C = doubleArrayOf(33.0)
    private const val HEAT_MARGIN_C = 1.5

    const val FROST_LEVEL_MAX = 2
    const val DUST_LEVEL_MAX = 2
    /** Degrees below zero where frost starts and thickens (the value compared is −temperature). */
    private val FROST_EDGES_BELOW_ZERO_C = doubleArrayOf(0.0, 5.0)
    private const val FROST_MARGIN_C = 1.0
    private val DUST_EDGES_UG = doubleArrayOf(50.0, 150.0)
    private const val DUST_MARGIN_UG = 15.0

    private fun WeatherEffectType.isWet(): Boolean = isPrecipitation() && this != WeatherEffectType.SNOW

    /** How long drops stay drying on the glass after the rain stopped. */
    const val AFTER_RAIN_MS = 60L * 60_000L
    /** The longest sync interval; a longer gap says nothing about when the rain stopped. */
    private const val RAIN_END_MAX_GAP_MS = 3L * 60L * 60_000L

    private const val SLEET_RAIN_MAX_C = 1.0
    private const val SLEET_SNOW_MIN_C = 3.0
    private const val SLEET_STICKY_C = 2.0

    /** The levels [weather] is drawn with; states saved before levels existed fall back to raw edges. */
    fun effectLevels(weather: WeatherState, nowMillis: Long = System.currentTimeMillis()): EffectLevels = EffectLevels(
        wind = weather.windLevel ?: windLevel(weather.windSpeedKmh),
        windBlowsRight = weather.windBlowsRight ?: EffectLevels.NEUTRAL.windBlowsRight,
        cloud = weather.cloudLevel ?: cloudLevel(weather.cloudCoverPercent),
        precipitation = weather.precipitationLevel.coerceIn(PRECIP_LIGHT, PRECIP_HEAVY),
        afterRain = weather.isAfterRainAt(nowMillis),
        frost = weather.frostLevel ?: frostLevel(weather.temperatureCelsius),
        dust = weather.dustLevel ?: weather.dustMicrograms?.let { dustLevel(it) } ?: 0,
        heat = weather.heatLevel ?: heatLevel(weather.temperatureCelsius)
    )

    /**
     * Index of the band [value] falls in between [edges]. With a [previous] level it only moves
     * when [value] is past the neighbouring edge by [margin], but then as far as it needs to.
     */
    internal fun levelWithHysteresis(value: Double, edges: DoubleArray, margin: Double, previous: Int?): Int {
        val raw = edges.count { value >= it }
        if (previous == null || previous !in 0..edges.size || value.isNaN()) return raw
        var level = previous
        while (level < edges.size && value >= edges[level] + margin) level++
        while (level > 0 && value < edges[level - 1] - margin) level--
        return level
    }
}
