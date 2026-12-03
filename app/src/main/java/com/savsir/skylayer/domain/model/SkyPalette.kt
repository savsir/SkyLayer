package com.savsir.skylayer.domain.model

import kotlin.math.min

/**
 * The parts of a day the sky background tells apart. Finer than [DaylightPhase], which only tints
 * a photo: here the morning and the evening have their own colors. Still fixed steps, because
 * every look is part of the effect clip's key and a smooth ramp would bake clips all day.
 */
enum class SkyMoment(val isDay: Boolean) {
    SUNRISE(true),
    MORNING(true),
    NOON(true),
    AFTERNOON(true),
    GOLDEN_HOUR(true),
    SUNSET(true),
    DUSK(false),
    NIGHT(false),
    DAWN(false),
    BLUE_HOUR(false);

    companion object {
        /**
         * When each moment ends, as time since sunrise, in the order of [entries]. Shares the
         * boundaries of [SkyClock] and the sun's slots ([SunPosition]) wherever it can, so the sky
         * adds few clip bakes of its own.
         */
        private fun ends(daylightSpan: Long): LongArray {
            val golden = min(SkyClock.GOLDEN_MS, daylightSpan / 4)
            val twilight = min(SkyClock.TWILIGHT_MS, (SkyClock.DAY_MS - daylightSpan) / 4)
            return longArrayOf(
                golden,
                daylightSpan / 3,
                2 * daylightSpan / 3,
                daylightSpan - golden,
                daylightSpan - golden / 3,
                daylightSpan,
                daylightSpan + twilight,
                SkyClock.DAY_MS - 2 * twilight,
                SkyClock.DAY_MS - twilight,
                SkyClock.DAY_MS
            )
        }

        fun at(elapsedSinceSunrise: Long, daylightSpan: Long): SkyMoment {
            val index = ends(daylightSpan).indexOfFirst { elapsedSinceSunrise < it }
            return entries.getOrElse(index) { BLUE_HOUR }
        }

        /** Time from [elapsedSinceSunrise] to the end of its moment. */
        fun untilNext(elapsedSinceSunrise: Long, daylightSpan: Long): Long =
            ends(daylightSpan).firstOrNull { it > elapsedSinceSunrise }?.minus(elapsedSinceSunrise)
                ?: SkyClock.DAY_MS
    }
}

/**
 * Colors of the sky background, evenly spaced from the top of the screen to the bottom (ARGB).
 *
 * A clear or partly cloudy sky has one per [SkyMoment]. Under a closed cloud cover the sun's
 * colors do not show, so those skies only know day, twilight and night.
 */
enum class SkyPalette(vararg colors: Long) {
    SUNRISE(0xFF5468A4, 0xFFA68DB8, 0xFFEDA6A0, 0xFFFBD3A4),
    MORNING(0xFF7FB0DE, 0xFFB4D2EA, 0xFFDDE7EA, 0xFFF4ECDA),
    NOON(0xFF2878CC, 0xFF559DE4, 0xFF96C6F0, 0xFFD2E8F8),
    AFTERNOON(0xFF5F9AD2, 0xFFA3C2DA, 0xFFE2D5B6, 0xFFF0C88C),
    GOLDEN_HOUR(0xFF7A86A8, 0xFFD8A67C, 0xFFF2994F, 0xFFDB5F4A),
    SUNSET(0xFF2E1F4E, 0xFF8A2F62, 0xFFE2544C, 0xFFFBA552),
    DUSK(0xFF161C46, 0xFF3F2E72, 0xFF8A4E90, 0xFFD9808A),
    NIGHT(0xFF04070F, 0xFF0A1224, 0xFF13203E, 0xFF22345C),
    DAWN(0xFF0B1030, 0xFF1B2050, 0xFF3A3672, 0xFF6A5088),
    BLUE_HOUR(0xFF1D2C5E, 0xFF36558F, 0xFF7C98C6, 0xFFCDBBD0),

    OVERCAST_DAY(0xFF8494A6, 0xFFA3B0BE, 0xFFBFC8D0, 0xFFD3D8DB),
    OVERCAST_TWILIGHT(0xFF2B3448, 0xFF465068, 0xFF6C7288, 0xFF8F8C9C),
    OVERCAST_NIGHT(0xFF0B0F18, 0xFF151B28, 0xFF222A3A, 0xFF323B4C),

    STORM_DAY(0xFF3C4856, 0xFF566373, 0xFF748090, 0xFF8F989F),
    STORM_TWILIGHT(0xFF1C2333, 0xFF303950, 0xFF4A5268, 0xFF626576),
    STORM_NIGHT(0xFF070A12, 0xFF0F1420, 0xFF1A2130, 0xFF272F40);

    private val argb: IntArray = IntArray(colors.size) { colors[it].toInt() }

    /** A fresh copy, top of the sky first. */
    fun colors(): IntArray = argb.copyOf()

    companion object {
        fun of(moment: SkyMoment, effect: WeatherEffectType): SkyPalette = when (effect) {
            WeatherEffectType.CLEAR_DAY,
            WeatherEffectType.CLEAR_NIGHT,
            WeatherEffectType.PARTLY_CLOUDY -> clear(moment)
            WeatherEffectType.HEAVY_RAIN,
            WeatherEffectType.THUNDERSTORM,
            WeatherEffectType.HAIL -> covered(moment, STORM_DAY, STORM_TWILIGHT, STORM_NIGHT)
            WeatherEffectType.CLOUDY,
            WeatherEffectType.FOG,
            WeatherEffectType.DRIZZLE,
            WeatherEffectType.RAIN,
            WeatherEffectType.SNOW,
            WeatherEffectType.SLEET -> covered(moment, OVERCAST_DAY, OVERCAST_TWILIGHT, OVERCAST_NIGHT)
        }

        private fun clear(moment: SkyMoment): SkyPalette = when (moment) {
            SkyMoment.SUNRISE -> SUNRISE
            SkyMoment.MORNING -> MORNING
            SkyMoment.NOON -> NOON
            SkyMoment.AFTERNOON -> AFTERNOON
            SkyMoment.GOLDEN_HOUR -> GOLDEN_HOUR
            SkyMoment.SUNSET -> SUNSET
            SkyMoment.DUSK -> DUSK
            SkyMoment.NIGHT -> NIGHT
            SkyMoment.DAWN -> DAWN
            SkyMoment.BLUE_HOUR -> BLUE_HOUR
        }

        private fun covered(
            moment: SkyMoment,
            day: SkyPalette,
            twilight: SkyPalette,
            night: SkyPalette
        ): SkyPalette = when {
            moment.isDay -> day
            moment == SkyMoment.DUSK || moment == SkyMoment.BLUE_HOUR -> twilight
            else -> night
        }
    }
}
