package com.savsir.skylayer.domain.model

import kotlin.math.floor
import kotlin.math.min

/**
 * The light of the time of day, laid over the wallpaper as a fixed tint per phase.
 *
 * A few fixed phases instead of a continuous curve: every look is part of the effect clip's key
 * (see [com.savsir.skylayer.engine.video.EffectClipBaker.clipKey]), so a smooth ramp would bake a
 * new clip every few minutes. These change at most six times a day.
 */
enum class DaylightPhase(val isDay: Boolean) {
    /** Untouched wallpaper. */
    DAY(true),
    /** Warm light in the hour after sunrise and before sunset; only under a (mostly) clear sky. */
    GOLDEN(true),
    /** Blue hour just before sunrise and after sunset: lighter than night, cooler. */
    TWILIGHT(false),
    NIGHT(false);

    /** This phase as drawn under [effect]: golden falls back to plain day where not allowed. */
    fun under(effect: WeatherEffectType): DaylightPhase =
        if (this == GOLDEN && !allowsGolden(effect)) DAY else this

    companion object {
        /** Golden light needs the sun to reach the ground; overcast or rain stays plain day. */
        fun allowsGolden(effect: WeatherEffectType): Boolean =
            effect == WeatherEffectType.CLEAR_DAY || effect == WeatherEffectType.PARTLY_CLOUDY
    }
}

internal object SkyClock {
    const val DAY_MS = 86_400_000L
    /** Golden hour length, shortened when the day is too short for two of them. */
    const val GOLDEN_MS = 60L * 60_000L
    /** Blue hour length, shortened when the night is too short for two of them. */
    const val TWILIGHT_MS = 40L * 60_000L

    /**
     * Phase boundaries as times since sunrise, in order within one day:
     * sunrise, golden ends, golden starts, sunset, twilight ends, twilight starts, next sunrise.
     */
    fun boundaries(daylightSpan: Long): LongArray {
        val golden = min(GOLDEN_MS, daylightSpan / 4)
        val twilight = min(TWILIGHT_MS, (DAY_MS - daylightSpan) / 4)
        return longArrayOf(
            0L,
            golden,
            daylightSpan - golden,
            daylightSpan,
            daylightSpan + twilight,
            DAY_MS - twilight,
            DAY_MS
        )
    }

    fun phaseAt(elapsedSinceSunrise: Long, daylightSpan: Long): DaylightPhase {
        val b = boundaries(daylightSpan)
        return when {
            elapsedSinceSunrise < b[1] -> DaylightPhase.GOLDEN
            elapsedSinceSunrise < b[2] -> DaylightPhase.DAY
            elapsedSinceSunrise < b[3] -> DaylightPhase.GOLDEN
            elapsedSinceSunrise < b[4] -> DaylightPhase.TWILIGHT
            elapsedSinceSunrise < b[5] -> DaylightPhase.NIGHT
            else -> DaylightPhase.TWILIGHT
        }
    }

    /** Time from [elapsedSinceSunrise] to the next boundary that actually changes the phase. */
    fun untilNextBoundary(elapsedSinceSunrise: Long, daylightSpan: Long): Long {
        val b = boundaries(daylightSpan)
        // Zero-length phases (polar days) share a boundary with their neighbour; skip past them
        return b.firstOrNull { it > elapsedSinceSunrise }?.minus(elapsedSinceSunrise) ?: DAY_MS
    }
}

/**
 * The moon in eight phases, enough to read at the size it is drawn. It changes every 3.7 days,
 * so a clear night sky bakes a new clip about twice a week.
 *
 * @param index 0 new, 2 first quarter, 4 full, 6 last quarter.
 * @param southern the southern hemisphere sees the moon upside down: waxing lit from the left.
 */
data class MoonPhase(val index: Int, val southern: Boolean) {

    /** Lit share of the disc, 0 (new) to 1 (full). */
    val illumination: Float
        get() = ((1.0 - kotlin.math.cos(angleRadians)) / 2.0).toFloat()

    /** Phase angle, 0 new … π full … 2π. */
    val angleRadians: Double
        get() = index * (2.0 * Math.PI / PHASE_COUNT)

    val isWaxing: Boolean
        get() = index in 1 until PHASE_COUNT / 2

    companion object {
        const val PHASE_COUNT = 8
        /** Mean synodic month. */
        private const val SYNODIC_MS = 29.530588853 * 86_400_000.0
        /** A known new moon: 2000-01-06 18:14 UTC. */
        private const val REFERENCE_NEW_MOON_MS = 947_182_440_000L

        /** Age within the lunation, 0 (new) to 1. Mean motion; off by up to about half a day. */
        fun ageAt(nowMillis: Long): Double {
            val cycles = (nowMillis - REFERENCE_NEW_MOON_MS) / SYNODIC_MS
            return cycles - floor(cycles)
        }

        fun at(nowMillis: Long, latitude: Double?): MoonPhase {
            val index = floor(ageAt(nowMillis) * PHASE_COUNT + 0.5).toInt() % PHASE_COUNT
            return MoonPhase(index = index, southern = (latitude ?: 0.0) < 0.0)
        }

        /** When [at] changes its index next. */
        fun nextChangeAt(nowMillis: Long): Long {
            val step = 1.0 / PHASE_COUNT
            val shifted = ageAt(nowMillis) + step / 2
            val intoStep = shifted - floor(shifted / step) * step
            return nowMillis + ((step - intoStep) * SYNODIC_MS).toLong().coerceAtLeast(1L)
        }
    }
}
