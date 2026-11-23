package com.savsir.skylayer.engine.canvas

import com.savsir.skylayer.domain.model.WeatherEffectType

/**
 * Pure rendering-budget rules (frame pacing & particle density) used to keep the device cool.
 *
 * Thermal levels: 0 = normal, 1 = light (warming up: no smooth mode, fewer particles),
 * 2 = moderate (reduced), 3 = severe (effects paused).
 */
internal object RenderPolicy {

    const val THERMAL_NORMAL = 0
    const val THERMAL_LIGHT = 1
    const val THERMAL_REDUCED = 2
    const val THERMAL_PAUSED = 3

    private const val REDUCED_INTERVAL_FACTOR = 1.5f
    private const val PAUSED_INTERVAL_MS = 500L
    private const val SMOOTH_PRECIPITATION_INTERVAL_MS = 16L
    private const val FADE_INTERVAL_MS = 16L

    /**
     * @param smoothPrecipitation allows 60 fps for fast-moving rain/snow. Only honoured while the
     * device is cool and Battery Saver is off; meant for the short, time-limited wallpaper cycles,
     * not for the continuously running Studio preview.
     * @param fading the effect is fading in or out. These ramps last under a second and step
     * visibly (a flicker on the large, screened sun glow) at the 12-20 fps of the calm effects, so
     * a cool device draws them at 60 fps.
     */
    fun frameIntervalMs(
        effect: WeatherEffectType,
        lowPower: Boolean,
        thermalLevel: Int,
        smoothPrecipitation: Boolean = false,
        fading: Boolean = false
    ): Long {
        if (thermalLevel >= THERMAL_PAUSED) return PAUSED_INTERVAL_MS
        if (fading && !lowPower && thermalLevel == THERMAL_NORMAL) return FADE_INTERVAL_MS
        val base = when (effect) {
            WeatherEffectType.DRIZZLE,
            WeatherEffectType.RAIN,
            WeatherEffectType.HEAVY_RAIN,
            WeatherEffectType.THUNDERSTORM,
            WeatherEffectType.SNOW,
            WeatherEffectType.SLEET,
            WeatherEffectType.HAIL -> when {
                lowPower -> 50L
                smoothPrecipitation && thermalLevel == THERMAL_NORMAL -> SMOOTH_PRECIPITATION_INTERVAL_MS
                else -> 33L
            }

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

    /**
     * @param offline frames are baked once into a video clip whose playback cost does not depend
     * on the scene, so a cool device may draw the full particle budget there.
     */
    fun particleScale(lowPower: Boolean, thermalLevel: Int, offline: Boolean = false): Float = when {
        thermalLevel >= THERMAL_REDUCED -> 0.60f
        lowPower -> 0.65f
        thermalLevel >= THERMAL_LIGHT -> 0.70f
        offline -> 1.0f
        else -> 0.80f
    }

    /**
     * Frame-rate vote handed to the compositor (Surface.setFrameRate) so high-refresh panels can
     * drop to a matching rate while the wallpaper animates. 0 = no preference.
     */
    fun frameRateHint(frameIntervalMs: Long): Float = when {
        frameIntervalMs <= 17L -> 60f
        frameIntervalMs <= 34L -> 30f
        else -> 0f
    }
}
