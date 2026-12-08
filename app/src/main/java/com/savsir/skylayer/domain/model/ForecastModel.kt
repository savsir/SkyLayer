package com.savsir.skylayer.domain.model

/**
 * The weather model Open-Meteo answers from. [BEST_MATCH] lets Open-Meteo blend the models it
 * thinks fit the spot best; the others pin one model, whose name and agency are shown as they are.
 *
 * @param apiId the value of Open-Meteo's `models` parameter
 * @param displayName the model's own name; empty for [BEST_MATCH], which is named by a string resource
 * @param agency who runs the model and, where it tells the models apart, its grid spacing
 */
enum class ForecastModel(
    val apiId: String,
    val displayName: String,
    val agency: String
) {
    BEST_MATCH("best_match", "", "Open-Meteo"),
    ECMWF_IFS_HRES("ecmwf_ifs", "ECMWF IFS HRES", "ECMWF · 9 km"),
    ECMWF_IFS("ecmwf_ifs025", "ECMWF IFS", "ECMWF · 25 km"),
    ECMWF_AIFS("ecmwf_aifs025_single", "ECMWF AIFS", "ECMWF · AI · 25 km"),
    ICON("icon_seamless", "ICON", "DWD"),
    GFS("gfs_seamless", "GFS", "NOAA"),
    ARPEGE("meteofrance_seamless", "ARPEGE", "Météo-France"),
    UKMO("ukmo_seamless", "UKMO", "Met Office"),
    GEM("gem_seamless", "GEM", "ECCC"),
    JMA("jma_seamless", "JMA", "JMA"),
    CMA("cma_grapes_global", "GRAPES", "CMA")
}

/** One hour ahead in a model comparison. */
data class ModelHour(
    val timeMillis: Long,
    val effectType: WeatherEffectType,
    /** Rain, showers and snow water of the hour, in mm. */
    val precipitationMm: Double?,
    /** Fresh snow of the hour, in cm. */
    val snowfallCm: Double?,
    val precipitationProbability: Int?
)

/** What one model says now and for the next few hours, for the same spot as the others. */
data class ModelReading(
    val effectType: WeatherEffectType,
    val weatherCode: Int,
    val temperatureCelsius: Double,
    /** Precipitation of the last 15 minutes, in mm. */
    val precipitationMm: Double?,
    /** Fresh snow of the last 15 minutes, in cm. */
    val snowfallCm: Double?,
    val cloudCoverPercent: Int?,
    val hours: List<ModelHour>,
    /** Offset of the spot's local time, to label [hours]. */
    val utcOffsetSeconds: Int
) {
    val precipitationNextHoursMm: Double?
        get() = hours.mapNotNull { it.precipitationMm }.takeIf { it.isNotEmpty() }?.sum()

    val snowfallNextHoursCm: Double?
        get() = hours.mapNotNull { it.snowfallCm }.takeIf { it.isNotEmpty() }?.sum()

    val precipitationProbabilityMax: Int?
        get() = hours.mapNotNull { it.precipitationProbability }.maxOrNull()
}

/** Every model's reading for one spot; a model that failed has a failed result. */
data class ModelComparison(
    val locationName: String,
    val readings: List<Pair<ForecastModel, Result<ModelReading>>>
)
