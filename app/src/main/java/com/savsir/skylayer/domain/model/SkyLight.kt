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
data class MoonPhase(
    val index: Int,
    val southern: Boolean,
    /** In the full shadow of a total lunar eclipse: a dim, copper-red moon. */
    val eclipsed: Boolean = false
) {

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

/**
 * Where the sun stands through the day, in three slots: low on the rising side in the morning,
 * high at midday, low on the setting side in the afternoon. Kept in the upper sky (any
 * wallpaper's horizon is unknown). Three slots add at most two clip bakes to a sunny day.
 *
 * @param slot [MORNING], [MIDDAY] or [AFTERNOON].
 * @param southern in the southern hemisphere one faces north to see the sun, so it rises on the
 * right and sets on the left.
 */
data class SunPosition(val slot: Int, val southern: Boolean) {
    /** Whether the sun stands on the left of the screen (as seen in the northern hemisphere). */
    val onLeft: Boolean
        get() = when (slot) {
            MORNING -> !southern
            AFTERNOON -> southern
            else -> false
        }

    companion object {
        const val MORNING = 0
        const val MIDDAY = 1
        const val AFTERNOON = 2
        private const val SLOTS = 3

        /** Slot for a moment [elapsedSinceSunrise] into a day of [daylightSpan]. */
        fun slotFor(elapsedSinceSunrise: Long, daylightSpan: Long): Int {
            if (daylightSpan <= 0L) return MIDDAY
            return (elapsedSinceSunrise * SLOTS / daylightSpan).toInt().coerceIn(MORNING, AFTERNOON)
        }

        /** Time from [elapsedSinceSunrise] to the next slot change (within the day), or null at night. */
        fun untilNextSlot(elapsedSinceSunrise: Long, daylightSpan: Long): Long? {
            if (daylightSpan <= 0L || elapsedSinceSunrise >= daylightSpan) return null
            val slot = slotFor(elapsedSinceSunrise, daylightSpan)
            val next = ((slot + 1) * daylightSpan + SLOTS - 1) / SLOTS
            return if (next >= daylightSpan) null else next - elapsedSinceSunrise
        }
    }
}

/**
 * Sky events of the real calendar: the nights of the big annual meteor showers and the total
 * lunar eclipses. Both are known years ahead, so no data is fetched.
 */
object SkyCalendar {

    /**
     * Evening dates (month to day) before the peak mornings of the major showers: Quadrantids,
     * Lyrids, Eta Aquariids, Perseids, Orionids, Leonids, Geminids. Peaks move by a day or so
     * between years, so the night before and after count too.
     */
    private val SHOWER_PEAK_EVENINGS = listOf(1 to 3, 4 to 21, 5 to 5, 8 to 12, 10 to 20, 11 to 16, 12 to 13)

    /**
     * Mid-eclipse times (UTC, rounded to the minute) of the coming total lunar eclipses.
     * Totality lasts about an hour on either side of it at most; [ECLIPSE_HALF_WINDOW_MS] is
     * kept shorter so the red moon only shows while the moon is surely fully in the shadow.
     */
    private val TOTAL_LUNAR_ECLIPSES_UTC = listOf(
        "2028-12-31T16:52:00Z",
        "2029-06-26T03:22:00Z",
        "2029-12-20T22:42:00Z",
        "2032-04-25T15:13:00Z",
        "2032-10-18T19:02:00Z",
        "2033-04-14T19:13:00Z",
        "2033-10-08T10:55:00Z",
        "2036-02-11T22:12:00Z",
        "2036-08-07T02:51:00Z"
    ).map { java.time.Instant.parse(it).toEpochMilli() }

    private const val ECLIPSE_HALF_WINDOW_MS = 30L * 60_000L

    /** A night counts from local noon to the next local noon, named after its evening. */
    private fun eveningDate(nowMillis: Long, zone: java.time.ZoneId): java.time.LocalDate {
        val local = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
        return if (local.hour < 12) local.toLocalDate().minusDays(1) else local.toLocalDate()
    }

    fun isMeteorShowerNight(nowMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Boolean {
        val evening = eveningDate(nowMillis, zone)
        return SHOWER_PEAK_EVENINGS.any { (month, day) ->
            val peak = runCatching { java.time.LocalDate.of(evening.year, month, day) }.getOrNull() ?: return@any false
            // Across New Year the Quadrantids' window may start in the old year
            val nearest = listOf(peak.minusYears(1), peak, peak.plusYears(1))
                .minByOrNull { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(evening, it)) }!!
            kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(evening, nearest)) <= 1
        }
    }

    /** When [isMeteorShowerNight] may change next: the next local noon. */
    fun nextNightChangeAt(nowMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long {
        val local = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
        val noonToday = local.toLocalDate().atTime(12, 0).atZone(zone)
        val next = if (local.isBefore(noonToday)) noonToday else noonToday.plusDays(1)
        return next.toInstant().toEpochMilli()
    }

    fun isTotalLunarEclipseAt(nowMillis: Long): Boolean =
        TOTAL_LUNAR_ECLIPSES_UTC.any { kotlin.math.abs(nowMillis - it) <= ECLIPSE_HALF_WINDOW_MS }

    /** The next start or end of a red-moon window after [nowMillis], or null when none is left. */
    fun nextEclipseChangeAt(nowMillis: Long): Long? =
        TOTAL_LUNAR_ECLIPSES_UTC
            .flatMap { listOf(it - ECLIPSE_HALF_WINDOW_MS, it + ECLIPSE_HALF_WINDOW_MS + 1) }
            .filter { it > nowMillis }
            .minOrNull()
}
