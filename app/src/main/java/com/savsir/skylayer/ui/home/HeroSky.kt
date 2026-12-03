package com.savsir.skylayer.ui.home

import com.savsir.skylayer.domain.model.SkyPalette

/**
 * The sky behind the weather card: [SkyPalette] as it can carry text.
 *
 * @param stops ARGB, evenly spaced from the top of the card to the bottom.
 * @param content ARGB of the text and the icon: white on dark skies, near black on light ones.
 */
internal class HeroSky(val stops: IntArray, val content: Int) {

    companion object {
        const val STOP_COUNT = 4
        const val LIGHT_CONTENT: Int = 0xFFFFFFFF.toInt()
        const val DARK_CONTENT: Int = 0xFF10131A.toInt()

        fun of(palette: SkyPalette): HeroSky = when (palette) {
            SkyPalette.SUNRISE,
            SkyPalette.MORNING,
            SkyPalette.NOON,
            SkyPalette.AFTERNOON,
            SkyPalette.GOLDEN_HOUR,
            SkyPalette.OVERCAST_DAY -> HeroSky(palette.colors(), DARK_CONTENT)

            SkyPalette.NIGHT,
            SkyPalette.DAWN,
            SkyPalette.OVERCAST_NIGHT,
            SkyPalette.STORM_TWILIGHT,
            SkyPalette.STORM_NIGHT -> HeroSky(palette.colors(), LIGHT_CONTENT)

            // These run from dark to bright, so no single text color reads on all of them. The
            // card gets the same sky with a deeper horizon, where its small text stands.
            SkyPalette.SUNSET -> deepened(0xFF2E1F4E, 0xFF7A2A5E, 0xFFB23650, 0xFFCC4840)
            SkyPalette.DUSK -> deepened(0xFF161C46, 0xFF3F2E72, 0xFF75407F, 0xFFA04E78)
            SkyPalette.BLUE_HOUR -> deepened(0xFF1D2C5E, 0xFF2F4C86, 0xFF46669E, 0xFF686C9C)
            SkyPalette.OVERCAST_TWILIGHT -> deepened(0xFF2B3448, 0xFF3C465E, 0xFF545C74, 0xFF6C6C80)
            SkyPalette.STORM_DAY -> deepened(0xFF3C4856, 0xFF4A5867, 0xFF596675, 0xFF65717D)
        }

        private fun deepened(vararg stops: Long): HeroSky =
            HeroSky(IntArray(stops.size) { stops[it].toInt() }, LIGHT_CONTENT)
    }
}
