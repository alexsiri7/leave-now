package net.interstellarai.leavenow.alarm

import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.location.hasPreciseLocation
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.tfl.REFRESH_EVERY
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.nextRetry
import net.interstellarai.leavenow.tfl.retryUntilLoaded
import net.interstellarai.leavenow.tfl.waitForRoom
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val ACTION_END_TRIP = "net.interstellarai.leavenow.END_TRIP"
private const val ACTION_NEXT_STEP = "net.interstellarai.leavenow.NEXT_STEP"

/**
 * Runs while there is a trip: follows it by the position and the time, looks up its next ride, and shows the current step.
 * It reads the location only where Android lets it, which is when the app was open as it started. See [goToForeground].
 */
class TripService : Service() {
    private val app get() = application as LeaveNowApplication
    private val alarms get() = app.alarms
    private val scope = MainScope()
    private val latestStart = MutableStateFlow(0)
    private val readsLocation = MutableStateFlow(false)
    private var running: Job? = null

    private lateinit var notifications: TripNotifications

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        notifications = TripNotifications(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goToForeground() && running == null) {
            notifications.showPaused()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_END_TRIP) onceRead { alarms.end() }
        if (intent?.action == ACTION_NEXT_STEP) onceRead { trip -> alarms.changeTrip(trip.startedAt) { it.next(Clock.System.now()) } }
        latestStart.value = startId
        if (running == null) running = scope.launch { run() }
        return START_STICKY
    }

    /**
     * To read the location if Android allows it. If not, as when it brings the service back while the app is closed, the
     * trip goes on by the expected times. Returns false when Android does not even allow that.
     */
    private fun goToForeground(): Boolean = try {
        readsLocation.value = hasPreciseLocation() && goToForegroundWithLocation()
        if (!readsLocation.value) goToForeground(typeWithoutLocation)
        true
    } catch (e: ForegroundServiceStartNotAllowedException) {
        Log.w("TripService", "Not allowed in the foreground", e)
        false
    }

    private fun goToForegroundWithLocation() = try {
        goToForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        true
    } catch (e: SecurityException) {
        Log.w("TripService", "Not allowed to read the location", e)
        false
    }

    private fun goToForeground(type: Int) {
        val trip = alarms.current.value as? ActiveTrip
        startForeground(TripNotifications.TRIP_ID, notifications.step(trip?.notice()), type)
    }

    /** A tap may have started this process, which has then yet to read the trip. Does nothing for a trip that is gone. */
    private fun onceRead(change: suspend (ActiveTrip) -> Unit) = scope.launch {
        (alarms.current.first { it != null } as? ActiveTrip)?.let { change(it) }
    }

    private fun ActiveTrip.notice() = notice(this@TripService, Clock.System.now(), mayBeLate = false)

    override fun onDestroy() {
        scope.cancel()
        app.tripPosition.value = null
        app.tripWakeLock.release()
    }

    private suspend fun CoroutineScope.run() {
        restore()
        keepAwake()
        launch { keepPosition() }
        launch { loadRoutes() }
        launch { lookUpNextRide() }
        launch { follow() }
        showStep()
    }

    private suspend fun restore() {
        var failed = false
        while (true) {
            try {
                alarms.restore()
                return
            } catch (e: StorageException) {
                if (!failed) Log.w("TripService", "The trip cannot be read yet", e)
                failed = true
                delay(1.seconds)
            }
        }
    }

    /** Without a limit, because the expected times move the trip on with the screen off too. It ends with the trip. */
    @SuppressLint("Wakelock", "WakelockTimeout")
    private fun keepAwake() = app.tripWakeLock.acquire()

    private suspend fun keepPosition(): Nothing = readsLocation.collectLatest { reads ->
        if (reads) app.positions().collect { app.tripPosition.value = it }
    }

    private suspend fun follow() {
        while (true) {
            change { it.at(app.tripPosition.value, Clock.System.now()) }
            delay(1.seconds)
        }
    }

    private suspend fun change(change: (ActiveTrip) -> ActiveTrip) {
        trip?.let { alarms.changeTrip(it.startedAt, change) }
    }

    private val trip get() = alarms.current.value as? ActiveTrip

    /** They tell where the rides stop, which the live departures and the bus on the map need. */
    private suspend fun loadRoutes(): Unit = alarms.current.filterIsInstance<ActiveTrip>().distinctUntilChangedBy { it.startedAt }
        .collectLatest { trip ->
            coroutineScope {
                for (lineId in trip.lineIds) launch {
                    retryUntilLoaded {
                        failureOf {
                            val routes = app.tfl.routes(lineId)
                            alarms.changeTrip(trip.startedAt) { it.copy(routes = it.routes + (lineId to routes)) }
                        }
                    }
                }
            }
        }

    private suspend fun lookUpNextRide() {
        var retryAfter = Duration.ZERO
        while (true) {
            val ride = trip?.nextRide(Clock.System.now())
            if (ride == null) {
                delay(1.seconds)
                continue
            }
            val failure = failureOf {
                waitForRoom(app.tfl::requestsInLastMinute)
                val departures = app.departuresForAlarm(ride.stopId, ride.mode)
                change { it.withDepartures(ride, departures, Clock.System.now()) }
            }
            retryAfter = if (failure == null) Duration.ZERO else nextRetry(retryAfter, failure)
            delay(maxOf(REFRESH_EVERY, retryAfter))
        }
    }

    private suspend fun failureOf(load: suspend () -> Unit): TflFailure? = try {
        load()
        null
    } catch (e: TflException) {
        e.failure
    } catch (_: IOException) { // The settings, which hold the TfL key, could not be read.
        TflFailure.Unreachable
    }

    /** Also stops the service once there is no trip, unless it has been started again for a new one. */
    private suspend fun showStep() {
        var shown: AlarmNotice? = null
        combine(alarms.current, latestStart, ::Pair).collect { (alarm, startId) ->
            if (alarm !is ActiveTrip) {
                stopSelfResult(startId)
                return@collect
            }
            val notice = alarm.notice()
            if (notice != shown) notifications.showStep(notice)
            shown = notice
        }
    }

    companion object {
        /** Looks at the stored trip. Again while it runs, to read the location if that is allowed by now. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, TripService::class.java))
        }

        internal fun endIntent(context: Context) = Intent(context, TripService::class.java).setAction(ACTION_END_TRIP)

        internal fun nextIntent(context: Context) = Intent(context, TripService::class.java).setAction(ACTION_NEXT_STEP)
    }
}

/** Before Android 14, which has a type for it, none. */
private val typeWithoutLocation
    get() = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) 0 else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

/** Runs the service of what is stored, if anything is, such as after the app was force-stopped. */
internal fun resumeStored(context: Context) {
    val alarms = (context.applicationContext as LeaveNowApplication).alarms
    when {
        alarms.followsTrip -> TripService.start(context)
        alarms.isStored -> AlarmService.start(context)
    }
}
