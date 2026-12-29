package net.interstellarai.leavenow.location

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinInstant
import platform.CoreLocation.CLAccuracyAuthorization
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSError
import platform.darwin.NSObject
import kotlin.time.Duration.Companion.seconds

private val TIME_LIMIT = 15.seconds

/** Approximate location does not count: it can be kilometres out, which makes a walk time meaningless. */
val CLLocationManager.isPreciseAllowed
    get() = authorizationStatus in listOf(
        kCLAuthorizationStatusAuthorizedWhenInUse,
        kCLAuthorizationStatusAuthorizedAlways,
    ) && accuracyAuthorization == CLAccuracyAuthorization.CLAccuracyAuthorizationFullAccuracy

/** Whether the iPhone still shows its question. It does so once only. */
val CLLocationManager.canAsk get() = authorizationStatus == kCLAuthorizationStatusNotDetermined

/** Takes one reading. Call it on the main thread, and only while the user is using the app. */
suspend fun readLocation(): LocationResult {
    val manager = CLLocationManager()
    if (!manager.isPreciseAllowed) return LocationResult.Refused
    val answer = CompletableDeferred<LocationResult>()
    val listener = OneReading(answer)
    manager.delegate = listener
    manager.desiredAccuracy = kCLLocationAccuracyBest
    manager.requestLocation()
    return try {
        withTimeoutOrNull(TIME_LIMIT) { answer.await() } ?: LocationResult.Unavailable
    } finally {
        manager.stopUpdatingLocation()
        // The manager does not keep its delegate, so this must stay here until then.
        if (manager.delegate === listener) manager.delegate = null
    }
}

private class OneReading(private val answer: CompletableDeferred<LocationResult>) :
    NSObject(), CLLocationManagerDelegateProtocol {
    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        val latest = didUpdateLocations.lastOrNull() as? CLLocation ?: return
        answer.complete(LocationResult.Found(latest.coordinates()))
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
        answer.complete(LocationResult.Unavailable)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun CLLocation.coordinates() = coordinate.useContents { Coordinates(latitude, longitude) }

/**
 * Reads again and again until cancelled, as soon as the user allows it. Call it only for a trip that they started. When
 * that is while the app is open, it goes on after they leave the app, which the iPhone then keeps running and says so.
 */
fun positions(): Flow<Fix> = callbackFlow {
    val manager = CLLocationManager()
    // Kept here, because the manager does not keep it.
    val listener = AllReadings(this)
    manager.desiredAccuracy = kCLLocationAccuracyBest
    manager.allowsBackgroundLocationUpdates = true
    manager.showsBackgroundLocationIndicator = true
    // Or it stops for good while the user waits for a bus.
    manager.pausesLocationUpdatesAutomatically = false
    // This also tells at once what is allowed.
    manager.delegate = listener
    awaitClose {
        manager.stopUpdatingLocation()
        if (manager.delegate === listener) manager.delegate = null
    }
}

private class AllReadings(private val fixes: ProducerScope<Fix>) : NSObject(), CLLocationManagerDelegateProtocol {
    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) =
        if (manager.isPreciseAllowed) manager.startUpdatingLocation() else manager.stopUpdatingLocation()

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        val latest = didUpdateLocations.lastOrNull() as? CLLocation ?: return
        // Negative when it is not known.
        if (latest.horizontalAccuracy !in 0.0..ACCEPTED_METRES.toDouble()) return
        fixes.trySend(Fix(latest.coordinates(), latest.timestamp.toKotlinInstant()))
    }

    /** It goes on trying by itself. */
    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) = Unit
}
