package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.AirQuality
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.DailyForecast
import com.savsir.skylayer.domain.model.ForecastModel
import com.savsir.skylayer.domain.model.ModelHour
import com.savsir.skylayer.domain.model.ModelReading
import com.savsir.skylayer.domain.model.HourlyForecast
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.roundToInt

data class WeatherBundle(
    val weather: WeatherState,
    val forecast: WeatherForecast
)

class OpenMeteoProvider(
    private val httpClient: HttpClient
) : WeatherProvider {

    override val providerType: WeatherProviderType = WeatherProviderType.OPEN_METEO

    override suspend fun fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        locationNameHint: String
    ): WeatherState = fetchCurrentWeather(latitude, longitude, locationNameHint, ForecastModel.BEST_MATCH)

    suspend fun fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        locationNameHint: String,
        model: ForecastModel
    ): WeatherState {
        val response: BundleResponse = httpClient.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            modelParameter(model)
            parameter("current", CURRENT_BUNDLE_PARAMS)
            parameter("daily", "sunrise,sunset")
            parameter("forecast_days", 1)
            parameter("timezone", "auto")
            parameter("timeformat", "unixtime")
        }.requireSuccessBody()

        val nowMillis = System.currentTimeMillis()
        val sunriseMillis = response.daily?.sunrise?.firstOrNull()?.takeIf { it > 0L }?.times(1000L)
        val sunsetMillis = response.daily?.sunset?.firstOrNull()?.takeIf { it > 0L }?.times(1000L)
        return buildWeatherState(
            current = response.current,
            sunriseMillis = sunriseMillis,
            sunsetMillis = sunsetMillis,
            latitude = latitude,
            longitude = longitude,
            locationNameHint = locationNameHint,
            nowMillis = nowMillis
        )
    }

    /**
     * Air quality now (European AQI, PM2.5, PM10 and desert dust, µg/m³) from the Open-Meteo air quality
     * API (CAMS). Values that are not reported, or not sane, are null. Works for either weather provider.
     */
    suspend fun fetchAirQuality(latitude: Double, longitude: Double): AirQuality {
        val response: AirQualityResponse = httpClient.get("https://air-quality-api.open-meteo.com/v1/air-quality") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            parameter("current", "european_aqi,pm2_5,pm10,dust")
        }.requireSuccessBody()
        val current = response.current
        return AirQuality(
            europeanAqi = current?.europeanAqi?.takeIf { it.isFinite() && it >= 0.0 }?.roundToInt(),
            pm25 = current?.pm25?.takeIf { it.isFinite() && it >= 0.0 },
            pm10 = current?.pm10?.takeIf { it.isFinite() && it >= 0.0 },
            dust = current?.dust?.takeIf { it.isFinite() && it >= 0.0 }
        )
    }

    /**
     * Fetches current weather and 7-day hourly/daily forecast in a single `/v1/forecast` request.
     */
    suspend fun fetchWeatherBundle(
        latitude: Double,
        longitude: Double,
        locationNameHint: String = "",
        model: ForecastModel = ForecastModel.BEST_MATCH
    ): WeatherBundle {
        val response: BundleResponse = httpClient.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            modelParameter(model)
            parameter("current", CURRENT_BUNDLE_PARAMS)
            parameter("hourly", HOURLY_PARAMS)
            parameter("daily", DAILY_PARAMS)
            parameter("forecast_days", FORECAST_DAYS)
            parameter("timezone", "auto")
            parameter("timeformat", "unixtime")
        }.requireSuccessBody()

        val nowMillis = System.currentTimeMillis()
        val (hourly, daily) = withBestMatchFallback(
            hourly = parseHourly(response.hourly),
            daily = parseDaily(response.daily),
            latitude = latitude,
            longitude = longitude,
            model = model
        )
        val forecast = WeatherForecast(
            updatedAtMillis = nowMillis,
            utcOffsetSeconds = response.utcOffsetSeconds,
            hourly = hourly,
            daily = daily
        )
        val today = forecast.dayAt(nowMillis) ?: daily.firstOrNull()
        val sunriseMillis = today?.sunriseMillis
            ?: response.daily?.sunrise?.firstOrNull()?.takeIf { it > 0L }?.times(1000L)
        val sunsetMillis = today?.sunsetMillis
            ?: response.daily?.sunset?.firstOrNull()?.takeIf { it > 0L }?.times(1000L)

        val weather = buildWeatherState(
            current = response.current,
            sunriseMillis = sunriseMillis,
            sunsetMillis = sunsetMillis,
            latitude = latitude,
            longitude = longitude,
            locationNameHint = locationNameHint,
            nowMillis = nowMillis
        )
        return WeatherBundle(weather = weather, forecast = forecast)
    }

    private fun buildWeatherState(
        current: BundleCurrent,
        sunriseMillis: Long?,
        sunsetMillis: Long?,
        latitude: Double,
        longitude: Double,
        locationNameHint: String,
        nowMillis: Long
    ): WeatherState {
        val windSpeedKmh = current.windSpeed10m?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val cloudCoverPercent = (current.cloudCover ?: 0).coerceIn(0, 100)
        val isDay = if (sunriseMillis != null && sunsetMillis != null && sunsetMillis > sunriseMillis) {
            nowMillis in sunriseMillis until sunsetMillis
        } else {
            current.isDay == 1
        }
        val effect = WeatherCodeMapper.fromWmoCode(
            wmoCode = current.weatherCode,
            isDaylight = isDay,
            windSpeedKmh = windSpeedKmh
        )

        return WeatherState(
            effectType = effect,
            temperatureCelsius = current.temperature2m,
            windSpeedKmh = windSpeedKmh,
            cloudCoverPercent = cloudCoverPercent,
            isDaylight = isDay,
            sunriseEpochMillis = sunriseMillis,
            sunsetEpochMillis = sunsetMillis,
            locationName = locationNameHint,
            latitude = latitude,
            longitude = longitude,
            updatedAtMillis = nowMillis,
            providerType = WeatherProviderType.OPEN_METEO,
            windDirectionDegrees = current.windDirection10m,
            precipitationLevel = WeatherCodeMapper.precipitationLevelFromWmoCode(current.weatherCode),
            apparentTemperatureCelsius = current.apparentTemperature?.takeIf { it.isFinite() },
            relativeHumidityPercent = current.relativeHumidity?.coerceIn(0, 100),
            pressureHpa = current.pressureMsl?.takeIf { it.isFinite() && it > 0.0 },
            windGustsKmh = current.windGusts10m?.takeIf { it.isFinite() && it >= 0.0 },
            dewPointCelsius = current.dewPoint2m?.takeIf { it.isFinite() },
            visibilityMeters = current.visibility?.takeIf { it.isFinite() && it >= 0.0 }
        )
    }

    /**
     * Hours and days ahead for the weather screen and the widgets (Open-Meteo, whichever provider gives the current
     * weather). Times come as Unix seconds, so nothing here depends on the phone's time zone.
     */
    suspend fun fetchForecast(
        latitude: Double,
        longitude: Double,
        model: ForecastModel = ForecastModel.BEST_MATCH
    ): WeatherForecast {
        val response: ForecastResponse = httpClient.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            modelParameter(model)
            parameter("hourly", HOURLY_PARAMS)
            parameter("daily", DAILY_PARAMS)
            parameter("forecast_days", FORECAST_DAYS)
            parameter("timezone", "auto")
            parameter("timeformat", "unixtime")
        }.requireSuccessBody()

        val (hourly, daily) = withBestMatchFallback(
            hourly = parseHourly(response.hourly),
            daily = parseDaily(response.daily),
            latitude = latitude,
            longitude = longitude,
            model = model
        )
        return WeatherForecast(
            updatedAtMillis = System.currentTimeMillis(),
            utcOffsetSeconds = response.utcOffsetSeconds,
            hourly = hourly,
            daily = daily
        )
    }

    /**
     * Pinned models leave gaps that best match fills in:
     * - values left out entirely: all but GFS give no UV index, ARPEGE, JMA and GRAPES no chance of
     *   precipitation, several no visibility or wind gusts;
     * - a short range: ARPEGE stops after about five days, so the last days of the week are empty.
     *
     * Hours and days the model gives keep the model's values, with only the empty fields taken from
     * best match; hours and days the model does not give at all are taken whole from best match.
     * A failed fallback request leaves the forecast as it was.
     */
    private suspend fun withBestMatchFallback(
        hourly: List<HourlyForecast>,
        daily: List<DailyForecast>,
        latitude: Double,
        longitude: Double,
        model: ForecastModel
    ): Pair<List<HourlyForecast>, List<DailyForecast>> {
        if (model == ForecastModel.BEST_MATCH) return hourly to daily

        val needsFill = hourly.size < FORECAST_DAYS * 24 ||
            daily.size < FORECAST_DAYS ||
            hourly.all { it.uvIndex == null } ||
            hourly.all { it.precipitationProbability == null } ||
            hourly.all { it.visibilityMeters == null } ||
            hourly.all { it.windGustsKmh == null } ||
            daily.all { it.uvIndexMax == null } ||
            daily.all { it.precipitationProbabilityMax == null }
        if (!needsFill) return hourly to daily

        val fallbackResult = runCatching {
            httpClient.get("https://api.open-meteo.com/v1/forecast") {
                parameter("latitude", latitude)
                parameter("longitude", longitude)
                parameter("hourly", HOURLY_PARAMS)
                parameter("daily", DAILY_PARAMS)
                parameter("forecast_days", FORECAST_DAYS)
                parameter("timezone", "auto")
                parameter("timeformat", "unixtime")
            }.requireSuccessBody<ForecastResponse>()
        }
        (fallbackResult.exceptionOrNull() as? CancellationException)?.let { throw it }
        val fallback = fallbackResult.getOrNull() ?: return hourly to daily

        val fbHours = parseHourly(fallback.hourly).associateBy { it.timeMillis }
        val fbDays = parseDaily(fallback.daily).associateBy { it.startMillis }

        val filledHourly = hourly.map { hour ->
            val fb = fbHours[hour.timeMillis] ?: return@map hour
            hour.copy(
                uvIndex = hour.uvIndex ?: fb.uvIndex,
                precipitationProbability = hour.precipitationProbability ?: fb.precipitationProbability,
                visibilityMeters = hour.visibilityMeters ?: fb.visibilityMeters,
                windGustsKmh = hour.windGustsKmh ?: fb.windGustsKmh
            )
        }
        val hourTimes = hourly.mapTo(HashSet()) { it.timeMillis }
        val mergedHourly = (filledHourly + fbHours.values.filter { it.timeMillis !in hourTimes })
            .sortedBy { it.timeMillis }

        val filledDaily = daily.map { day ->
            val fb = fbDays[day.startMillis] ?: return@map day
            day.copy(
                uvIndexMax = day.uvIndexMax ?: fb.uvIndexMax,
                precipitationProbabilityMax = day.precipitationProbabilityMax ?: fb.precipitationProbabilityMax
            )
        }
        val dayStarts = daily.mapTo(HashSet()) { it.startMillis }
        val mergedDaily = (filledDaily + fbDays.values.filter { it.startMillis !in dayStarts })
            .sortedBy { it.startMillis }

        return mergedHourly to mergedDaily
    }

    /**
     * What one model says now and for the next [COMPARISON_HOURS] hours, for comparing the models
     * side by side. Asks for the precipitation amounts as well as the weather code, so a model that
     * calls a trace of snow "snow" can be told from one that expects real snowfall.
     */
    suspend fun fetchModelReading(latitude: Double, longitude: Double, model: ForecastModel): ModelReading {
        val response: ComparisonResponse = httpClient.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            modelParameter(model)
            parameter("current", COMPARISON_CURRENT_PARAMS)
            parameter("hourly", COMPARISON_HOURLY_PARAMS)
            parameter("forecast_hours", COMPARISON_HOURS)
            parameter("timezone", "auto")
            parameter("timeformat", "unixtime")
        }.requireSuccessBody()

        val current = response.current
        val hourly = response.hourly
        val hours = hourly?.let { block ->
            block.time.indices.mapNotNull { i ->
                val code = block.weatherCode.getOrNull(i) ?: return@mapNotNull null
                ModelHour(
                    timeMillis = block.time[i] * 1000L,
                    effectType = WeatherCodeMapper.fromWmoCode(
                        wmoCode = code,
                        isDaylight = block.isDay.getOrNull(i) != 0,
                        windSpeedKmh = 0.0
                    ),
                    precipitationMm = block.precipitation.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    snowfallCm = block.snowfall.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    precipitationProbability = block.precipitationProbability.getOrNull(i)?.coerceIn(0, 100)
                )
            }
        }.orEmpty()

        return ModelReading(
            effectType = WeatherCodeMapper.fromWmoCode(
                wmoCode = current.weatherCode,
                isDaylight = current.isDay == 1,
                windSpeedKmh = current.windSpeed10m ?: 0.0
            ),
            weatherCode = current.weatherCode,
            temperatureCelsius = current.temperature2m,
            precipitationMm = current.precipitation?.takeIf { it.isFinite() && it >= 0.0 },
            snowfallCm = current.snowfall?.takeIf { it.isFinite() && it >= 0.0 },
            cloudCoverPercent = current.cloudCover?.coerceIn(0, 100),
            hours = hours,
            utcOffsetSeconds = response.utcOffsetSeconds
        )
    }

    private fun parseHourly(hourly: ForecastHourly?): List<HourlyForecast> =
        hourly?.let { block ->
            block.time.indices.mapNotNull { i ->
                val temperature = block.temperature2m.getOrNull(i) ?: return@mapNotNull null
                val code = block.weatherCode.getOrNull(i) ?: return@mapNotNull null
                val windSpeed = block.windSpeed10m.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
                HourlyForecast(
                    timeMillis = block.time[i] * 1000L,
                    temperatureCelsius = temperature,
                    effectType = WeatherCodeMapper.fromWmoCode(
                        wmoCode = code,
                        isDaylight = block.isDay.getOrNull(i) != 0,
                        windSpeedKmh = windSpeed ?: 0.0
                    ),
                    precipitationProbability = block.precipitationProbability.getOrNull(i)?.coerceIn(0, 100),
                    apparentTemperatureCelsius = block.apparentTemperature.getOrNull(i)?.takeIf { it.isFinite() },
                    relativeHumidityPercent = block.relativeHumidity.getOrNull(i)?.coerceIn(0, 100),
                    uvIndex = block.uvIndex.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    pressureHpa = block.pressureMsl.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 },
                    precipitationMm = block.precipitation.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    windSpeedKmh = windSpeed,
                    windGustsKmh = block.windGusts10m.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    dewPointCelsius = block.dewPoint2m.getOrNull(i)?.takeIf { it.isFinite() },
                    visibilityMeters = block.visibility.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
                )
            }
        }.orEmpty()

    private fun parseDaily(daily: ForecastDaily?): List<DailyForecast> =
        daily?.let { block ->
            block.time.indices.mapNotNull { i ->
                val max = block.temperatureMax.getOrNull(i) ?: return@mapNotNull null
                val min = block.temperatureMin.getOrNull(i) ?: return@mapNotNull null
                DailyForecast(
                    startMillis = block.time[i] * 1000L,
                    maxCelsius = max,
                    minCelsius = min,
                    effectType = block.weatherCode.getOrNull(i)?.let { code ->
                        WeatherCodeMapper.fromWmoCode(wmoCode = code, isDaylight = true, windSpeedKmh = 0.0)
                    },
                    precipitationProbabilityMax = block.precipitationProbabilityMax.getOrNull(i)?.coerceIn(0, 100),
                    precipitationSumMm = block.precipitationSum.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    sunriseMillis = block.sunrise.getOrNull(i)?.takeIf { it > 0L }?.times(1000L),
                    sunsetMillis = block.sunset.getOrNull(i)?.takeIf { it > 0L }?.times(1000L),
                    uvIndexMax = block.uvIndexMax.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    windSpeedMaxKmh = block.windSpeedMax.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    precipitationHours = block.precipitationHours.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
                )
            }
        }.orEmpty()

    suspend fun searchCities(query: String, languageTag: String): List<CitySearchResult> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()

        val lang = if (languageTag.startsWith("tr", ignoreCase = true)) "tr" else "en"
        val response: GeocodingResponse = httpClient.get("https://geocoding-api.open-meteo.com/v1/search") {
            parameter("name", trimmed)
            parameter("count", 10)
            parameter("language", lang)
            parameter("format", "json")
        }.requireSuccessBody()

        val displayLocale = Locale.forLanguageTag(lang)
        return response.results.orEmpty().map { item ->
            CitySearchResult(
                name = item.name,
                country = shortCountryName(item.countryCode, displayLocale) ?: item.country.orEmpty(),
                admin1 = item.admin1,
                latitude = item.latitude,
                longitude = item.longitude
            )
        }
    }

    private suspend inline fun <reified T> HttpResponse.requireSuccessBody(): T {
        if (!status.isSuccess()) {
            val message = "Open-Meteo returned $status"
            if (status.value == 429 || status.value in 500..599) {
                throw RetryableHttpException(status.value, message)
            }
            throw HttpStatusException(status.value, message)
        }
        return body()
    }

    @Suppress("unused")
    @Serializable
    internal data class OpenMeteoResponse(
        @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
        val current: CurrentBlock,
        val daily: DailyBlock? = null
    )

    @Suppress("unused")
    @Serializable
    internal data class DailyBlock(
        val sunrise: List<String?> = emptyList(),
        val sunset: List<String?> = emptyList()
    )

    @Suppress("unused")
    @Serializable
    internal data class CurrentBlock(
        @SerialName("temperature_2m") val temperature2m: Double,
        @SerialName("weather_code") val weatherCode: Int,
        @SerialName("is_day") val isDay: Int,
        @SerialName("cloud_cover") val cloudCover: Int? = null,
        @SerialName("wind_speed_10m") val windSpeed10m: Double? = null,
        @SerialName("wind_direction_10m") val windDirection10m: Double? = null
    )

    @Serializable
    internal data class BundleResponse(
        @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
        val current: BundleCurrent,
        val hourly: ForecastHourly? = null,
        val daily: ForecastDaily? = null
    )

    @Serializable
    internal data class BundleCurrent(
        @SerialName("temperature_2m") val temperature2m: Double,
        @SerialName("apparent_temperature") val apparentTemperature: Double? = null,
        @SerialName("relative_humidity_2m") val relativeHumidity: Int? = null,
        @SerialName("pressure_msl") val pressureMsl: Double? = null,
        @SerialName("weather_code") val weatherCode: Int,
        @SerialName("is_day") val isDay: Int,
        @SerialName("cloud_cover") val cloudCover: Int? = null,
        @SerialName("wind_speed_10m") val windSpeed10m: Double? = null,
        @SerialName("wind_direction_10m") val windDirection10m: Double? = null,
        @SerialName("wind_gusts_10m") val windGusts10m: Double? = null,
        @SerialName("dew_point_2m") val dewPoint2m: Double? = null,
        val visibility: Double? = null
    )

    @Serializable
    internal data class ComparisonResponse(
        @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
        val current: ComparisonCurrent,
        val hourly: ComparisonHourly? = null
    )

    // Not every model reports every value (UKMO has no showers, some have no probability): all optional
    @Serializable
    internal data class ComparisonCurrent(
        @SerialName("temperature_2m") val temperature2m: Double,
        @SerialName("weather_code") val weatherCode: Int,
        @SerialName("is_day") val isDay: Int = 1,
        val precipitation: Double? = null,
        val snowfall: Double? = null,
        @SerialName("cloud_cover") val cloudCover: Int? = null,
        @SerialName("wind_speed_10m") val windSpeed10m: Double? = null
    )

    @Serializable
    internal data class ComparisonHourly(
        val time: List<Long> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        val precipitation: List<Double?> = emptyList(),
        val snowfall: List<Double?> = emptyList(),
        @SerialName("precipitation_probability") val precipitationProbability: List<Int?> = emptyList(),
        @SerialName("is_day") val isDay: List<Int?> = emptyList()
    )

    @Serializable
    internal data class ForecastResponse(
        @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
        val hourly: ForecastHourly? = null,
        val daily: ForecastDaily? = null
    )

    // Values are nullable: the models leave gaps (e.g. no precipitation probability far ahead)
    @Serializable
    internal data class ForecastHourly(
        val time: List<Long> = emptyList(),
        @SerialName("temperature_2m") val temperature2m: List<Double?> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        @SerialName("precipitation_probability") val precipitationProbability: List<Int?> = emptyList(),
        @SerialName("is_day") val isDay: List<Int?> = emptyList(),
        @SerialName("apparent_temperature") val apparentTemperature: List<Double?> = emptyList(),
        @SerialName("relative_humidity_2m") val relativeHumidity: List<Int?> = emptyList(),
        @SerialName("uv_index") val uvIndex: List<Double?> = emptyList(),
        @SerialName("pressure_msl") val pressureMsl: List<Double?> = emptyList(),
        val precipitation: List<Double?> = emptyList(),
        @SerialName("wind_speed_10m") val windSpeed10m: List<Double?> = emptyList(),
        @SerialName("wind_gusts_10m") val windGusts10m: List<Double?> = emptyList(),
        @SerialName("dew_point_2m") val dewPoint2m: List<Double?> = emptyList(),
        val visibility: List<Double?> = emptyList()
    )

    @Serializable
    internal data class ForecastDaily(
        val time: List<Long> = emptyList(),
        val sunrise: List<Long?> = emptyList(),
        val sunset: List<Long?> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        @SerialName("temperature_2m_max") val temperatureMax: List<Double?> = emptyList(),
        @SerialName("temperature_2m_min") val temperatureMin: List<Double?> = emptyList(),
        @SerialName("precipitation_probability_max") val precipitationProbabilityMax: List<Int?> = emptyList(),
        @SerialName("precipitation_sum") val precipitationSum: List<Double?> = emptyList(),
        @SerialName("uv_index_max") val uvIndexMax: List<Double?> = emptyList(),
        @SerialName("wind_speed_10m_max") val windSpeedMax: List<Double?> = emptyList(),
        @SerialName("precipitation_hours") val precipitationHours: List<Double?> = emptyList()
    )

    @Serializable
    internal data class AirQualityResponse(
        val current: AirQualityCurrent? = null
    )

    @Serializable
    internal data class AirQualityCurrent(
        @SerialName("european_aqi") val europeanAqi: Double? = null,
        @SerialName("pm2_5") val pm25: Double? = null,
        val pm10: Double? = null,
        val dust: Double? = null
    )

    @Serializable
    internal data class GeocodingResponse(
        val results: List<GeocodingItem>? = null
    )

    /**
     * The country's everyday name ("Türkiye") from its ISO code; the geocoder's own field can be
     * the official one ("Türkiye Cumhuriyeti"). Null when the code is missing or unknown.
     */
    private fun shortCountryName(code: String?, locale: Locale): String? {
        val iso = code?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 } ?: return null
        return Locale("", iso).getDisplayCountry(locale)
            .takeIf { it.isNotBlank() && !it.equals(iso, ignoreCase = true) }
    }

    @Serializable
    internal data class GeocodingItem(
        val name: String,
        val country: String? = null,
        @SerialName("country_code") val countryCode: String? = null,
        val admin1: String? = null,
        val latitude: Double,
        val longitude: Double
    )
}

/** Pins one model; best match is Open-Meteo's own default, so it is left out of the request. */
private fun HttpRequestBuilder.modelParameter(model: ForecastModel) {
    if (model != ForecastModel.BEST_MATCH) parameter("models", model.apiId)
}

/** Hours ahead in a model comparison, starting with the current hour. */
private const val COMPARISON_HOURS = 6

private const val COMPARISON_CURRENT_PARAMS =
    "temperature_2m,weather_code,is_day,precipitation,snowfall,cloud_cover,wind_speed_10m"

private const val COMPARISON_HOURLY_PARAMS =
    "weather_code,precipitation,snowfall,precipitation_probability,is_day"

/** Days of forecast: the weather screen lists a week; the widgets use the first three. */
private const val FORECAST_DAYS = 7

private const val CURRENT_BUNDLE_PARAMS =
    "temperature_2m,apparent_temperature,relative_humidity_2m,pressure_msl,weather_code,is_day," +
        "cloud_cover,wind_speed_10m,wind_direction_10m,wind_gusts_10m,dew_point_2m,visibility"

private const val HOURLY_PARAMS =
    "temperature_2m,weather_code,precipitation_probability,is_day,apparent_temperature," +
        "relative_humidity_2m,uv_index,pressure_msl,precipitation,wind_speed_10m,wind_gusts_10m," +
        "dew_point_2m,visibility"

private const val DAILY_PARAMS =
    "sunrise,sunset,weather_code,temperature_2m_max,temperature_2m_min," +
        "precipitation_probability_max,precipitation_sum,uv_index_max,wind_speed_10m_max," +
        "precipitation_hours"
