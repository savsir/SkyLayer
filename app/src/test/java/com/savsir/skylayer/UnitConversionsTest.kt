package com.savsir.skylayer

import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.UnitConversions
import com.savsir.skylayer.domain.model.WindSpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class UnitConversionsTest {
    private val eps = 1e-6

    @Test fun `fahrenheit`() =
        assertEquals(68.0, UnitConversions.temperature(20.0, TemperatureUnit.FAHRENHEIT), eps)

    @Test fun `wind units`() {
        assertEquals(36.0, UnitConversions.windSpeed(36.0, WindSpeedUnit.KMH), eps)
        assertEquals(10.0, UnitConversions.windSpeed(36.0, WindSpeedUnit.MS), eps)
        assertEquals(22.369363, UnitConversions.windSpeed(36.0, WindSpeedUnit.MPH), 1e-4)
        assertEquals(19.438445, UnitConversions.windSpeed(36.0, WindSpeedUnit.KNOTS), 1e-4)
    }

    @Test fun `pressure units`() {
        assertEquals(760.0, UnitConversions.pressure(1013.25, PressureUnit.MMHG), 0.01)
        assertEquals(29.92, UnitConversions.pressure(1013.25, PressureUnit.INHG), 0.01)
    }

    @Test fun `precipitation units`() =
        assertEquals(1.0, UnitConversions.precipitation(25.4, PrecipitationUnit.INCH), eps)
}
