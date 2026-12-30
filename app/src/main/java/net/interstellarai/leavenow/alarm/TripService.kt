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
import kotlinx.coroutines.Dispatchers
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
import net.interstellarai.leavenow.location.hasPreciseLocation
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.tfl.REFRESH_EVERY
import net.interstellarai.leavenow.ui.words
import kotlin.time.Clock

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
    private val alerts by lazy { TripAlerts(notifications) }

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
        if (intent?.action == ACTION_END_TRIP) scope.launch {
            val end = try {
                alarms.kind() == Alarms.Kind.Trip
            } catch (_: StorageException) {
                alarms.read() is ActiveTrip
            }
            if (end) alarms.end()
        }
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

    private fun ActiveTrip.notice() = notice(words(), Clock.System.now(), mayBeLate = false)

    override fun onDestroy() {
        scope.cancel()
        app.tripPosition.value = null
        app.tripWakeLock.release()
    }

    private suspend fun CoroutineScope.run() {
        alarms.restoreWhenReadable()
        alerts.takeUp(alarms)
        keepAwake()
        launch { keepPosition() }
        launch { TripFollower(alarms, app.tfl, app.tripPosition, app::departuresForAlarm).run() }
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

    private suspend fun change(change: (ActiveTrip) -> ActiveTrip) {
        trip?.let { alarms.changeTrip(it.startedAt, change) }
    }

    private val trip get() = alarms.current.value as? ActiveTrip

    /** Also stops the service once there is no trip, unless it has been started again for a new one. */
    private suspend fun showStep() {
        var shown: AlarmNotice? = null
        combine(alarms.current, latestStart, ::Pair).collect { (alarm, startId) ->
            if (alarm !is ActiveTrip) {
                alerts.show(null)
                stopSelfResult(startId)
                return@collect
            }
            val notice = alarm.notice()
            if (notice != shown) notifications.showStep(notice)
            shown = notice
            alerts.show(alarm)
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
internal fun resumeStored(context: Context) = withStoredKind(context) { startStored(context, it) }

/** Runs [use] before returning, unless a stored journey and a stored trip have to be read to tell which is newer. */
internal fun withStoredKind(context: Context, done: () -> Unit = {}, use: (Alarms.Kind?) -> Unit) {
    val alarms = (context.applicationContext as LeaveNowApplication).alarms
    CoroutineScope(Dispatchers.Main.immediate).launch {
        try {
            val kind = try {
                alarms.kind()
            } catch (_: StorageException) {
                // Cannot tell which is newer yet; AlarmService keeps retrying and hands over to TripService if needed.
                Alarms.Kind.Journey
            }
            use(kind)
        } finally {
            done()
        }
    }
}

internal fun startStored(context: Context, kind: Alarms.Kind?) = when (kind) {
    Alarms.Kind.Trip -> TripService.start(context)
    Alarms.Kind.Journey -> AlarmService.start(context)
    null -> {}
}
