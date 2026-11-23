package com.savsir.skylayer

import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.engine.canvas.WeatherLight
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherLightTest {

    /** Applies a 4x5 matrix to an opaque RGB color, like ColorMatrixColorFilter. */
    private fun apply(m: FloatArray, r: Float, g: Float, b: Float): FloatArray =
        FloatArray(3) { row -> m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4] }

    @Test
    fun `sunny skies leave the wallpaper untouched`() {
        assertNull(WeatherLight.matrixFor(WeatherEffectType.CLEAR_DAY))
        assertNull(WeatherLight.matrixFor(WeatherEffectType.CLEAR_NIGHT))
        assertNull(WeatherLight.matrixFor(WeatherEffectType.PARTLY_CLOUDY))
    }

    @Test
    fun `storms are darker than rain, rain darker than overcast, snow bright`() {
        fun grey(effect: WeatherEffectType) = apply(WeatherLight.matrixFor(effect)!!, 160f, 160f, 160f).average()
        assertTrue(grey(WeatherEffectType.THUNDERSTORM) < grey(WeatherEffectType.RAIN))
        assertTrue(grey(WeatherEffectType.RAIN) < grey(WeatherEffectType.CLOUDY))
        assertTrue(grey(WeatherEffectType.SNOW) > grey(WeatherEffectType.RAIN))
        // Alpha passes through untouched
        val m = WeatherLight.matrixFor(WeatherEffectType.FOG)!!
        assertEquals(1f, m[18], 0f)
        assertEquals(0f, m[19], 0f)
    }

    @Test
    fun `overcast light takes colour out`() {
        val m = WeatherLight.matrixFor(WeatherEffectType.HEAVY_RAIN)!!
        val red = apply(m, 220f, 40f, 40f)
        // The red still leads, but by less than before
        assertTrue(red[0] - red[1] < 180f)
        assertTrue(red[0] > red[1])
    }

    @Test
    fun `the light fades in and out linearly with the effect`() {
        val full = WeatherLight.matrixFor(WeatherEffectType.THUNDERSTORM)!!
        assertArrayEquals(WeatherLight.identity(), WeatherLight.scaled(full, 0f), 1e-6f)
        assertArrayEquals(full, WeatherLight.scaled(full, 1f), 1e-6f)
        // Halfway is halfway between the plain and the fully lit colour
        val plain = 160f
        val lit = apply(full, plain, plain, plain)[0]
        val half = apply(WeatherLight.scaled(full, 0.5f), plain, plain, plain)[0]
        assertEquals((plain + lit) / 2f, half, 1e-3f)
    }

    @Test
    fun `the veil composes like SRC_ATOP`() {
        val base = WeatherLight.matrixFor(WeatherEffectType.RAIN)
        assertArrayEquals(base, WeatherLight.withVeil(base, 0x00102030), 1e-4f)
        // An opaque veil replaces the colour
        val full = WeatherLight.withVeil(base, 0xFF102030.toInt())
        assertArrayEquals(floatArrayOf(16f, 32f, 48f), apply(full, 200f, 100f, 50f), 1e-3f)
        // Without weather light the veil applies to the plain colour
        val half = WeatherLight.withVeil(null, 0x80000000.toInt())
        assertEquals(100f * (1f - 128f / 255f), apply(half, 100f, 100f, 100f)[0], 1e-3f)
    }
}
