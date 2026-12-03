package com.savsir.skylayer

import com.savsir.skylayer.domain.model.SkyPalette
import com.savsir.skylayer.ui.home.HeroSky
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class HeroSkyTest {

    private fun channel(color: Int, shift: Int): Double = ((color shr shift) and 0xFF) / 255.0

    private fun luminance(rgb: List<Double>): Double {
        val (r, g, b) = rgb.map { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun rgb(color: Int) = listOf(channel(color, 16), channel(color, 8), channel(color, 0))

    private fun contrast(a: Double, b: Double) = (max(a, b) + 0.05) / (min(a, b) + 0.05)

    @Test
    fun `the text reads on every sky`() {
        for (palette in SkyPalette.entries) {
            val sky = HeroSky.of(palette)
            assertEquals(palette.name, HeroSky.STOP_COUNT, sky.stops.size)
            val text = luminance(rgb(sky.content))
            for (step in 0..60) {
                val at = step / 60.0
                val position = at * (sky.stops.size - 1)
                val index = position.toInt().coerceAtMost(sky.stops.size - 2)
                val mix = position - index
                val behind = rgb(sky.stops[index]).zip(rgb(sky.stops[index + 1])) { a, b -> a * (1 - mix) + b * mix }
                // WCAG AA: only the huge temperature and the icon stand in the upper part
                val needed = if (at < 0.6) 3.0 else 4.5
                val actual = contrast(luminance(behind), text)
                assertTrue("$palette at $at: $actual", actual >= needed)
            }
        }
    }
}
