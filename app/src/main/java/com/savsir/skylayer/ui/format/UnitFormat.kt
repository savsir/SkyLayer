package com.savsir.skylayer.ui.format

import android.content.Context
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.UnitConversions
import com.savsir.skylayer.domain.model.WindSpeedUnit
import java.util.Locale
import kotlin.math.roundToInt

/** Turns metric readings into display text in the user's units, with the unit label from the string resources. */
internal object UnitFormat {
    fun temperature(celsius: Double, unit: TemperatureUnit): String =
        "${UnitConversions.temperature(celsius, unit).roundToInt()}°"

    fun windSpeed(context: Context, kmh: Double, unit: WindSpeedUnit): String {
        val value = UnitConversions.windSpeed(kmh, unit)
        return when (unit) {
            WindSpeedUnit.KMH -> context.getString(R.string.unit_wind_kmh, number(context, value, 0))
            WindSpeedUnit.MS -> context.getString(R.string.unit_wind_ms, number(context, value, 1))
            WindSpeedUnit.MPH -> context.getString(R.string.unit_wind_mph, number(context, value, 0))
            WindSpeedUnit.KNOTS -> context.getString(R.string.unit_wind_knots, number(context, value, 0))
        }
    }

    fun pressure(context: Context, hpa: Double, unit: PressureUnit): String {
        val value = UnitConversions.pressure(hpa, unit)
        return when (unit) {
            PressureUnit.HPA -> context.getString(R.string.unit_pressure_hpa, number(context, value, 0))
            PressureUnit.MMHG -> context.getString(R.string.unit_pressure_mmhg, number(context, value, 0))
            PressureUnit.INHG -> context.getString(R.string.unit_pressure_inhg, number(context, value, 2))
        }
    }

    fun precipitation(context: Context, mm: Double, unit: PrecipitationUnit): String {
        val value = UnitConversions.precipitation(mm, unit)
        return when (unit) {
            PrecipitationUnit.MM -> context.getString(R.string.unit_precip_mm, number(context, value, 1))
            PrecipitationUnit.INCH -> context.getString(R.string.unit_precip_inch, number(context, value, 2))
        }
    }

    fun visibility(context: Context, meters: Double, windUnit: WindSpeedUnit): String {
        val (value, res) = if (windUnit == WindSpeedUnit.MPH) {
            meters / 1609.344 to R.string.unit_distance_mi
        } else {
            meters / 1000.0 to R.string.unit_distance_km
        }
        val decimals = if (value < 10.0) 1 else 0
        return context.getString(res, number(context, value, decimals))
    }

    private fun number(context: Context, value: Double, decimals: Int): String {
        val locales = context.resources.configuration.locales
        val locale = if (!locales.isEmpty) locales[0] else Locale.getDefault()
        return String.format(locale, "%.${decimals}f", value)
    }
}
