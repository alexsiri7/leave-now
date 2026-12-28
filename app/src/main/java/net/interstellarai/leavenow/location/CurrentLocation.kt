package net.interstellarai.leavenow.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlin.time.Clock
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import com.google.android.gms.location.LocationResult as LocationResults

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

/** Where the phone was [at] a time. */
data class Fix(val position: Coordinates, val at: Instant)

/** One that is further out would not tell a step of a trip from the next. */
internal const val ACCEPTED_METRES = 100f
private const val READ_EVERY_MILLIS = 10_000L
private const val READ_EVERY_MILLIS_AT_MOST = 5_000L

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
        return LocationResult.Found(location.coordinates())
    }

    /**
     * Reads again and again until cancelled. Call it only for a trip that the user has started, from a foreground
     * service. Ends at once without permission, and when Play services fails.
     */
    @SuppressLint("MissingPermission")
    fun updates(): Flow<Fix> = callbackFlow {
        if (!context.hasPreciseLocation()) {
            close()
            return@callbackFlow
        }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResults) {
                result.lastLocation?.takeIf { it.hasAccuracy() && it.accuracy <= ACCEPTED_METRES }
                    ?.let { trySend(Fix(it.coordinates(), Clock.System.now() - it.age())) }
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, READ_EVERY_MILLIS)
            .setMinUpdateIntervalMillis(READ_EVERY_MILLIS_AT_MOST)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener {
            Log.w("CurrentLocation", "Cannot read the location again and again", it)
            close()
        }
        awaitClose { client.removeLocationUpdates(callback) }
    }

    private fun Location.coordinates() = Coordinates(latitude, longitude)

    private fun Location.age() = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos).nanoseconds
}
