package com.savsir.skylayer.domain.model

enum class WindSpeedUnit {
    KMH,
    MS,
    MPH,
    KNOTS
}

enum class PressureUnit {
    HPA,
    MMHG,
    INHG
}

enum class PrecipitationUnit {
    MM,
    INCH
}

/** Converts the metric values the app stores (°C, km/h, hPa, mm) into the unit the user picked. */
object UnitConversions {
    fun temperature(celsius: Double, unit: TemperatureUnit): Double = when (unit) {
        TemperatureUnit.CELSIUS -> celsius
        TemperatureUnit.FAHRENHEIT -> celsius * 9.0 / 5.0 + 32.0
    }

    fun windSpeed(kmh: Double, unit: WindSpeedUnit): Double = when (unit) {
        WindSpeedUnit.KMH -> kmh
        WindSpeedUnit.MS -> kmh / 3.6
        WindSpeedUnit.MPH -> kmh / 1.609344
        WindSpeedUnit.KNOTS -> kmh / 1.852
    }

    fun pressure(hpa: Double, unit: PressureUnit): Double = when (unit) {
        PressureUnit.HPA -> hpa
        PressureUnit.MMHG -> hpa * 0.750061683
        PressureUnit.INHG -> hpa * 0.0295299831
    }

    fun precipitation(mm: Double, unit: PrecipitationUnit): Double = when (unit) {
        PrecipitationUnit.MM -> mm
        PrecipitationUnit.INCH -> mm / 25.4
    }
}
