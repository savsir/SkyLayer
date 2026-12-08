package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.WeatherState

/** No coordinates to ask for: no location permission or fix, and no manual city or cached position. */
class LocationUnavailableException : IllegalStateException("Location unavailable")

/** OpenWeatherMap rejected the API key (HTTP 401), or no key was entered. */
class InvalidApiKeyException(message: String) : IllegalStateException(message)

/** HTTP error that may succeed on retry (e.g. 429 or 5xx). */
class RetryableHttpException(val statusCode: Int, message: String) : Exception(message)

/** Non-retryable HTTP error status. */
class HttpStatusException(val statusCode: Int, message: String) : Exception(message)

/**
 * A successful refresh. [apiKeyRejected] is true when OpenWeatherMap was selected but refused the
 * API key, so the data came from the Open-Meteo fallback instead.
 */
data class WeatherRefresh(
    val state: WeatherState,
    val apiKeyRejected: Boolean
)
