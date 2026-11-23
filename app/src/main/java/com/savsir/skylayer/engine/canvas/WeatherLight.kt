package com.savsir.skylayer.engine.canvas

import com.savsir.skylayer.domain.model.WeatherEffectType

/**
 * The light of the weather on the wallpaper while its effect plays (it fades in and out with
 * the effect, so the wallpaper looks as it is between cycles), as 4×5 color matrices (the layout of
 * [android.graphics.ColorMatrix]): overcast skies flatten and cool it, rain and storms darken it,
 * fog lowers its contrast, snow brightens it towards a cold white. Clear and partly cloudy skies
 * leave it untouched; the time of day is tinted separately on top.
 *
 * Fixed per effect type, so it adds nothing to the clip key beyond the effect itself.
 */
internal object WeatherLight {

    private class Look(
        val saturation: Float,
        val brightness: Float,
        /** Around mid grey; below 1 lifts the shadows and dims the highlights. */
        val contrast: Float,
        val red: Float,
        val green: Float,
        val blue: Float
    )

    private fun lookFor(effect: WeatherEffectType): Look? = when (effect) {
        WeatherEffectType.CLEAR_DAY,
        WeatherEffectType.CLEAR_NIGHT,
        WeatherEffectType.PARTLY_CLOUDY -> null
        WeatherEffectType.CLOUDY -> Look(0.86f, 0.95f, 0.97f, 0.97f, 0.99f, 1.03f)
        WeatherEffectType.FOG -> Look(0.72f, 0.97f, 0.84f, 0.99f, 1.00f, 1.02f)
        WeatherEffectType.DRIZZLE -> Look(0.86f, 0.93f, 0.97f, 0.97f, 0.99f, 1.03f)
        WeatherEffectType.RAIN -> Look(0.80f, 0.88f, 0.95f, 0.96f, 0.99f, 1.04f)
        WeatherEffectType.HEAVY_RAIN -> Look(0.74f, 0.82f, 0.93f, 0.95f, 0.98f, 1.05f)
        WeatherEffectType.THUNDERSTORM,
        WeatherEffectType.HAIL -> Look(0.70f, 0.76f, 1.04f, 0.94f, 0.97f, 1.06f)
        WeatherEffectType.SNOW -> Look(0.78f, 1.03f, 0.90f, 0.98f, 1.00f, 1.04f)
        WeatherEffectType.SLEET -> Look(0.78f, 0.90f, 0.93f, 0.96f, 0.99f, 1.04f)
    }

    /** Matrix for [effect], or null when it leaves the wallpaper as it is. */
    fun matrixFor(effect: WeatherEffectType): FloatArray? {
        val look = lookFor(effect) ?: return null
        // Saturation around Rec. 709 luminance
        val s = look.saturation
        val lr = 0.2126f * (1f - s)
        val lg = 0.7152f * (1f - s)
        val lb = 0.0722f * (1f - s)
        val sat = arrayOf(
            floatArrayOf(lr + s, lg, lb),
            floatArrayOf(lr, lg + s, lb),
            floatArrayOf(lr, lg, lb + s)
        )
        val channel = floatArrayOf(look.red, look.green, look.blue)
        // out = ((sat · in − 128) · contrast + 128) · brightness · channel
        val offset = 128f * (1f - look.contrast)
        val m = FloatArray(20)
        for (row in 0 until 3) {
            val gain = look.contrast * look.brightness * channel[row]
            for (col in 0 until 3) m[row * 5 + col] = sat[row][col] * gain
            m[row * 5 + 4] = offset * look.brightness * channel[row]
        }
        m[18] = 1f
        return m
    }

    /**
     * [matrix] (or the identity) followed by a SRC_ATOP veil of [veilColor], the way the light
     * phase tints the subject cutout: out = in · (1 − a) + color · a, alpha untouched.
     */
    fun withVeil(matrix: FloatArray?, veilColor: Int): FloatArray {
        val base = matrix ?: identity()
        // Plain bit arithmetic instead of android.graphics.Color, so this also runs in unit tests
        val a = (veilColor ushr 24) / 255f
        val veil = floatArrayOf(
            ((veilColor shr 16) and 0xFF).toFloat(),
            ((veilColor shr 8) and 0xFF).toFloat(),
            (veilColor and 0xFF).toFloat()
        )
        val m = base.copyOf()
        for (row in 0 until 3) {
            for (col in 0 until 5) m[row * 5 + col] = base[row * 5 + col] * (1f - a)
            m[row * 5 + 4] += veil[row] * a
        }
        return m
    }

    /**
     * [matrix] applied at [strength] (0 = untouched, 1 = full): the identity blended towards it,
     * which for a linear color matrix is the same as blending the two results.
     */
    fun scaled(matrix: FloatArray, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        val id = identity()
        return FloatArray(20) { i -> id[i] + (matrix[i] - id[i]) * s }
    }

    fun identity(): FloatArray = FloatArray(20).also {
        it[0] = 1f
        it[6] = 1f
        it[12] = 1f
        it[18] = 1f
    }
}
