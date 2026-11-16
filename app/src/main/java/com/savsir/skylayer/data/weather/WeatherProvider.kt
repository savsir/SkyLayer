package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState

interface WeatherProvider {
    val providerType: WeatherProviderType

    suspend fun fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        locationNameHint: String
    ): WeatherState
}
