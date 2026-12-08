package com.savsir.skylayer.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import android.os.SystemClock
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.savsir.skylayer.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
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

    /**
     * The device position without the city name, so the weather requests can start while the name
     * is still being resolved. Null without permission or when no position could be found in time.
     */
    suspend fun getCurrentPosition(): Location? {
        if (!hasLocationPermission()) return null
        return fetchCurrentOrLastLocation()
    }

    /**
     * A recent last-known fix is used right away. Otherwise a fresh fix is waited for at most
     * [CURRENT_FIX_TIMEOUT_MS] (indoors it can take far longer), then any last-known fix is taken.
     */
    @SuppressLint("MissingPermission")
    private suspend fun fetchCurrentOrLastLocation(): Location? {
        val last = lastKnownLocation()
        if (last != null && last.ageMillis() <= RECENT_FIX_MAX_AGE_MS) return last

        val tokenSource = CancellationTokenSource()
        val current = try {
            withTimeoutOrNull(CURRENT_FIX_TIMEOUT_MS) {
                fusedClient.getCurrentLocation(
                    Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                    tokenSource.token
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            // Stops the location request when the timeout or the caller gave up on it
            tokenSource.cancel()
        }
        return current ?: last
    }

    @SuppressLint("MissingPermission")
    private suspend fun lastKnownLocation(): Location? = try {
        withTimeoutOrNull(LAST_FIX_TIMEOUT_MS) { fusedClient.lastLocation.await() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun Location.ageMillis(): Long {
        if (elapsedRealtimeNanos <= 0L) return Long.MAX_VALUE
        val age = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000L
        return if (age >= 0L) age else Long.MAX_VALUE
    }

    suspend fun resolveCityName(
        latitude: Double,
        longitude: Double,
        languageTag: String = ""
    ): String =
        withContext(Dispatchers.IO) {
            if (!Geocoder.isPresent()) return@withContext ""
            // The language picked in SkyLayer's settings, not the system one, so the city name
            // matches the rest of the UI (also when the background sync resolves it)
            val locale = if (languageTag.isNotBlank()) {
                Locale.forLanguageTag(languageTag)
            } else {
                AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()
            }
            val geocoder = Geocoder(context, locale)
            try {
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
                    // Blocking call without its own limit; interrupted when the timeout hits
                    withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                        runInterruptible {
                            @Suppress("DEPRECATION")
                            geocoder.getFromLocation(latitude, longitude, 1)
                        }
                    }.orEmpty()
                }
                val address = addresses.firstOrNull()
                address?.locality.takeIf { !it.isNullOrBlank() }
                    ?: address?.subAdminArea.takeIf { !it.isNullOrBlank() }
                    ?: address?.adminArea.takeIf { !it.isNullOrBlank() }
                    ?: ""
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ""
            }
        }

    private companion object {
        const val GEOCODE_TIMEOUT_MS = 6_000L
        const val CURRENT_FIX_TIMEOUT_MS = 8_000L
        const val LAST_FIX_TIMEOUT_MS = 2_000L
        const val RECENT_FIX_MAX_AGE_MS = 5 * 60_000L
    }
}
