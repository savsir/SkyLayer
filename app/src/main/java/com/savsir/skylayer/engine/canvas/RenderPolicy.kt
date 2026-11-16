package com.savsir.skylayer.engine.canvas

import com.savsir.skylayer.domain.model.WeatherEffectType

/**
 * Pure rendering-budget rules (frame pacing & particle density) used to keep the device cool.
 *
 * Thermal levels: 0 = normal, 1 = moderate (reduced), 2 = severe (effects paused).
 */
internal object RenderPolicy {

    const val THERMAL_NORMAL = 0
    const val THERMAL_REDUCED = 1
    const val THERMAL_PAUSED = 2

    private const val REDUCED_INTERVAL_FACTOR = 1.5f
    private const val PAUSED_INTERVAL_MS = 500L

    fun frameIntervalMs(effect: WeatherEffectType, lowPower: Boolean, thermalLevel: Int): Long {
        if (thermalLevel >= THERMAL_PAUSED) return PAUSED_INTERVAL_MS
        val base = when (effect) {
            WeatherEffectType.DRIZZLE,
            WeatherEffectType.RAIN,
            WeatherEffectType.HEAVY_RAIN,
            WeatherEffectType.THUNDERSTORM,
            WeatherEffectType.SNOW -> if (lowPower) 50L else 33L

            WeatherEffectType.PARTLY_CLOUDY,
            WeatherEffectType.CLOUDY,
            WeatherEffectType.FOG -> if (lowPower) 66L else 50L

            WeatherEffectType.CLEAR_DAY,
            WeatherEffectType.CLEAR_NIGHT -> if (lowPower) 100L else 80L
        }
        return if (thermalLevel >= THERMAL_REDUCED) {
            (base * REDUCED_INTERVAL_FACTOR).toLong()
        } else {
            base
        }
    }

    fun particleScale(lowPower: Boolean, thermalLevel: Int): Float = when {
        thermalLevel >= THERMAL_REDUCED -> 0.60f
        lowPower -> 0.65f
        else -> 0.80f
    }
}
