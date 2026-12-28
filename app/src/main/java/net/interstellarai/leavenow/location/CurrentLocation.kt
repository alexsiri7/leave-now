package net.interstellarai.leavenow.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.tasks.await

private const val TIME_LIMIT_MILLIS = 15_000L

/** Approximate location does not count: it can be over a kilometre out, which makes a walk time meaningless. */
fun Context.hasPreciseLocation() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

sealed interface LocationResult {
    data class Found(val coordinates: Coordinates) : LocationResult

    /** The user has not allowed precise location. */
    data object Refused : LocationResult

    /** No fix in time, location is switched off, or Play services is missing. */
    data object Unavailable : LocationResult
}

class CurrentLocation(
    private val context: Context,
    private val client: FusedLocationProviderClient = LocationServices.getFusedLocationProviderClient(context),
) {
    /** Takes one reading. Call it only while the user is using the app, for a distance, a map or a journey. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @SuppressLint("MissingPermission")
    suspend fun read(): LocationResult {
        if (!context.hasPreciseLocation()) return LocationResult.Refused
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setDurationMillis(TIME_LIMIT_MILLIS)
            .build()
        val cancellation = CancellationTokenSource()
        val location = try {
            client.getCurrentLocation(request, cancellation.token).await(cancellation)
        } catch (_: ApiException) {
            null
        } ?: return LocationResult.Unavailable
        return LocationResult.Found(Coordinates(location.latitude, location.longitude))
    }
}
