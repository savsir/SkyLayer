package com.savsir.skylayer.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.savsir.skylayer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * The name of the "Allow all the time" option as this device shows it on its permission page.
 * Manufacturers and languages word it differently, so the in-app guidance uses the system's own
 * label from API 30 on.
 */
fun backgroundLocationOptionLabel(context: Context): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val label = context.packageManager.backgroundPermissionOptionLabel.toString()
        if (label.isNotBlank()) return label
    }
    return context.getString(R.string.sheet_location_background_allow)
}

data class ResolvedLocation(
    val latitude: Double,
    val longitude: Double,
    val cityName: String
)

class LocationTracker(private val context: Context) {

    private val fusedClient by lazy {
        LocationServices.getFusedLocationProviderClient(context)
    }

    fun hasLocationPermission(): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    /**
     * Whether the location can also be read while the app is closed (the periodic weather sync).
     * Before API 29 the foreground permission already covers that.
     */
    fun hasBackgroundLocationPermission(): Boolean {
        if (!hasLocationPermission()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentLocation(): ResolvedLocation? {
        if (!hasLocationPermission()) return null
        val location = fetchCurrentOrLastLocation() ?: return null
        val city = resolveCityName(location.latitude, location.longitude)
        return ResolvedLocation(
            latitude = location.latitude,
            longitude = location.longitude,
            cityName = city
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchCurrentOrLastLocation(): Location? {
        val tokenSource = CancellationTokenSource()
        return runCatching {
            fusedClient.getCurrentLocation(
                Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                tokenSource.token
            ).await()
        }.getOrNull() ?: runCatching {
            fusedClient.lastLocation.await()
        }.getOrNull()
    }

    suspend fun resolveCityName(latitude: Double, longitude: Double): String =
        withContext(Dispatchers.IO) {
            if (!Geocoder.isPresent()) return@withContext ""
            // The language picked in SkyLayer's settings, not the system one, so the city name
            // matches the rest of the UI (also when the background sync resolves it)
            val locale = AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()
            val geocoder = Geocoder(context, locale)
            runCatching {
                val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // The listener may never be called back at all; never wait for it forever
                    withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                        suspendCancellableCoroutine<List<Address>> { cont ->
                            geocoder.getFromLocation(
                                latitude,
                                longitude,
                                1,
                                object : Geocoder.GeocodeListener {
                                    override fun onGeocode(addresses: MutableList<Address>) {
                                        if (cont.isActive) cont.resume(addresses)
                                    }

                                    // Without this the default no-op left the caller suspended forever
                                    override fun onError(errorMessage: String?) {
                                        if (cont.isActive) cont.resume(emptyList())
                                    }
                                }
                            )
                        }
                    }.orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1).orEmpty()
                }
                val address = addresses.firstOrNull()
                address?.locality
                    ?: address?.subAdminArea
                    ?: address?.adminArea
                    ?: ""
            }.getOrDefault("")
        }

    private companion object {
        const val GEOCODE_TIMEOUT_MS = 10_000L
    }
}
