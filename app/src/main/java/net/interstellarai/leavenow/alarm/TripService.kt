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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.journey.liveDepartures
import net.interstellarai.leavenow.location.hasPreciseLocation
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.REFRESH_EVERY
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.nextRetry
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
    private val routes = MutableStateFlow<Map<String, List<LineRoute>>>(emptyMap())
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
        if (intent?.action == ACTION_END_TRIP) scope.launch { if (alarms.followsTrip) alarms.end() }
        if (intent?.action == ACTION_NEXT_STEP) scope.launch { nextStep() }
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

    /** The tap may have started this process, which has then yet to read the trip. Does nothing for a trip that is gone. */
    private suspend fun nextStep() {
        alarms.current.first { it != null }
        change { it.next(Clock.System.now()) }
    }

    private fun ActiveTrip.notice() = notice(this@TripService, Clock.System.now(), mayBeLate = false)

    override fun onDestroy() {
        scope.cancel()
        app.tripPosition.value = null
        app.tripWakeLock.release()
    }

    private suspend fun CoroutineScope.run() {
        alarms.restoreWhenReadable()
        // Keep alerts that outlived an earlier process from firing again.
        change { trip -> trip.copy(alerts = trip.alerts + notifications.shownAlerts(trip)) }
        keepAwake()
        launch { keepPosition() }
        launch { lookUpNextRide() }
        launch { lookUpRoutes() }
        launch { follow() }
        showStep()
    }

    /** Without a limit, because the expected times move the trip on with the screen off too. It ends with the trip. */
    @SuppressLint("Wakelock", "WakelockTimeout")
    private fun keepAwake() = app.tripWakeLock.acquire()

    private suspend fun keepPosition(): Nothing = readsLocation.collectLatest { reads ->
        while (reads) {
            app.positions().collect { app.tripPosition.value = it }
            // They end when Play services fails.
            delay(REFRESH_EVERY)
        }
    }

    private suspend fun follow() {
        while (true) {
            change { it.at(app.tripPosition.value, Clock.System.now(), routes.value) }
            delay(1.seconds)
        }
    }

    private suspend fun change(change: (ActiveTrip) -> ActiveTrip) {
        trip?.let { alarms.changeTrip(it.startedAt, change) }
    }

    private val trip get() = alarms.current.value as? ActiveTrip

    private suspend fun lookUpNextRide() {
        var hasFailed = false
        while (true) {
            val ride = trip?.nextRide(Clock.System.now())
            if (ride == null) {
                delay(1.seconds)
                continue
            }
            val failure = failureOf {
                waitForRoom(app.tfl::requestsInLastMinute)
                val departures = app.departuresForAlarm(ride.stopId, ride.mode)
                // As the ways page and the check of a followed journey judge them.
                val answer = app.tfl.liveDepartures(departures, listOf(ride.leg), Clock.System.now())
                change { it.withDepartures(ride, answer, Clock.System.now()) }
            }
            if (failure != null && !hasFailed) Log.w("TripService", "No live departures: $failure")
            hasFailed = failure != null
            // Never longer after more failures, because no one opens a page again to start afresh.
            val retryAfter = failure?.let { nextRetry(previous = Duration.ZERO, it) } ?: Duration.ZERO
            delay(maxOf(REFRESH_EVERY, retryAfter))
        }
    }

    private suspend fun lookUpRoutes() {
        var hasFailed = false
        while (true) {
            val lineId = trip?.let { t -> t.rideAhead?.let { t.steps[it].ride?.lineId } }
            if (lineId == null || lineId in routes.value) {
                delay(1.seconds)
                continue
            }
            val failure = failureOf {
                waitForRoom(app.tfl::requestsInLastMinute)
                val found = app.tfl.routes(lineId)
                routes.value = routes.value + (lineId to found)
            }
            if (failure != null && !hasFailed) Log.w("TripService", "No line routes: $failure")
            hasFailed = failure != null
            if (failure != null) delay(maxOf(REFRESH_EVERY, nextRetry(previous = Duration.ZERO, failure)))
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
        var alerted = trip
        combine(alarms.current, latestStart, ::Pair).collect { (alarm, startId) ->
            if (alarm !is ActiveTrip) {
                notifications.hideAlertsExcept(null)
                stopSelfResult(startId)
                return@collect
            }
            val notice = alarm.notice()
            if (notice != shown) notifications.showStep(notice)
            shown = notice
            val previous = alerted?.takeIf { it.startedAt == alarm.startedAt }?.alerts.orEmpty()
            for (alert in alarm.alerts - previous) notifications.showAlert(alarm, alert)
            alerted = alarm
            notifications.hideAlertsExcept(alarm)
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
