package net.interstellarai.leavenow.location

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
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
    @OptIn(ExperimentalForeignApi::class)
    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        val latest = didUpdateLocations.lastOrNull() as? CLLocation ?: return
        answer.complete(LocationResult.Found(latest.coordinate.useContents { Coordinates(latitude, longitude) }))
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
        answer.complete(LocationResult.Unavailable)
    }
}
