package net.interstellarai.leavenow.alarm

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.LeaveNowApplication
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val ACTION_END = "net.interstellarai.leavenow.END_ALARM"
private const val ACTION_FOLLOW_NEXT = "net.interstellarai.leavenow.FOLLOW_NEXT"
private const val EXTRA_STARTED_AT = "startedAt"

/** Longer than TfL predicts ahead. */
private val AWAKE_FOR = 3.hours

private val SOUNDS_FOR = 5.minutes

/** Runs while there is an alarm: follows its departure, shows the countdown, and is all that ever sounds it. */
class AlarmService : Service() {
    private val app get() = application as LeaveNowApplication
    private val alarms get() = app.alarms
    private val scope = MainScope()
    private val latestStart = MutableStateFlow(0)
    private val due = MutableStateFlow(false)
    private var running: Job? = null

    private lateinit var notifications: AlarmNotifications
    private lateinit var sound: AlarmSound

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        notifications = AlarmNotifications(this)
        sound = AlarmSound(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Again, because the service that ran before this one may have just released it.
        app.alarmWakeLock.acquire(AWAKE_FOR.inWholeMilliseconds)
        try {
            val countdown = alarms.session.value?.countdown(Clock.System.now(), alarms.mayBeLate.value)
            startForeground(AlarmNotifications.COUNTDOWN_ID, notifications.countdown(countdown))
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.w("AlarmService", "Not allowed in the foreground", e)
            if (running == null) { // Android's own alarm is still set.
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_END) scope.launch { alarms.end() }
        if (intent?.action == ACTION_FOLLOW_NEXT) {
            val startedAt = Instant.parse(checkNotNull(intent.getStringExtra(EXTRA_STARTED_AT)))
            scope.launch {
                // The tap may have started this process, which has then yet to read the alarm.
                alarms.session.first { it?.startedAt == startedAt }
                alarms.followNext(startedAt)
            }
        }
        if (intent?.action == ACTION_ALARM_DUE) due.value = true
        latestStart.value = startId
        if (running == null) running = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        sound.stop()
        notifications.hideSounding()
        notifications.hideDropped()
        app.alarmWakeLock.release()
    }

    private suspend fun CoroutineScope.run() {
        restore()?.let(::showMissed)
        launch { track(alarms, app::departuresForAlarm) }
        launch { soundWhenTriggered() }
        launch { showDrop() }
        showCountdown()
    }

    /** Returns the alarm whose departure left while no process ran, if that is what was stored. */
    private suspend fun restore(): AlarmSession? {
        val soundingUnread = scope.launch {
            due.first { it }
            // Give the first try a chance, since the alarm can nearly always be read.
            delay(1.seconds)
            notifications.showSounding(null)
            soundUntilTimeout()
            notifications.showMissed(null)
            stopSelf()
        }
        var failed = false
        while (true) {
            try {
                return alarms.restore().also { soundingUnread.cancel() }
            } catch (e: AlarmStorageException) {
                if (!failed) Log.w("AlarmService", "The alarm cannot be read yet", e)
                failed = true
                delay(1.seconds)
            }
        }
    }

    private suspend fun soundWhenTriggered() = alarms.session
        .map { session -> session?.takeUnless { it.isActive } }
        .distinctUntilChanged()
        .collectLatest { triggered ->
            if (triggered == null) {
                sound.stop()
            } else {
                soundUntilTimeout()
                // First, because ending the alarm also ends this.
                showMissed(triggered)
                alarms.end()
            }
        }

    /** Alerts once for each drop, and leaves the alert away if the user dismisses it. */
    private suspend fun showDrop() {
        var alerted = false
        alarms.session.collectLatest { session ->
            var shown: DropAlert? = null
            while (true) {
                val alert = session?.dropAlert(Clock.System.now())
                if (alert == null) {
                    notifications.hideDropped()
                    alerted = false
                    return@collectLatest
                }
                if (alert != shown && (!alerted || notifications.showsDropped)) {
                    notifications.showDropped(alert)
                    alerted = true
                }
                shown = alert
                delay(1.seconds)
            }
        }
    }

    private suspend fun soundUntilTimeout() {
        sound.start()
        delay(SOUNDS_FOR)
        sound.stop()
    }

    private fun showMissed(session: AlarmSession) =
        notifications.showMissed(session.countdown(Clock.System.now(), mayBeLate = false).departure(resources))

    /** Also stops the service once there is no alarm, unless it has been started again for a new one. */
    private suspend fun showCountdown() =
        combine(alarms.session, latestStart, ::Pair).collectLatest { (session, startId) ->
            if (session == null) {
                notifications.hideSounding()
                stopSelfResult(startId)
                return@collectLatest
            }
            if (session.isActive) notifications.hideSounding()
            var shown: Countdown? = null
            while (true) {
                alarms.tick()
                val countdown = session.countdown(Clock.System.now(), alarms.mayBeLate.value)
                if (countdown != shown) {
                    notifications.showCountdown(countdown)
                    if (!session.isActive) notifications.showSounding(countdown)
                }
                shown = countdown
                delay(1.seconds)
            }
        }

    companion object {
        /** Looks at the stored alarm. [due] is for when Android's own alarm went off. */
        fun start(context: Context, due: Boolean = false) {
            // The phone may go back to sleep before the service has started.
            (context.applicationContext as LeaveNowApplication).alarmWakeLock.acquire(AWAKE_FOR.inWholeMilliseconds)
            val intent = Intent(context, AlarmService::class.java)
            context.startForegroundService(if (due) intent.setAction(ACTION_ALARM_DUE) else intent)
        }

        internal fun endIntent(context: Context) = Intent(context, AlarmService::class.java).setAction(ACTION_END)

        internal fun followNextIntent(context: Context, startedAt: Instant) =
            Intent(context, AlarmService::class.java).setAction(ACTION_FOLLOW_NEXT)
                .putExtra(EXTRA_STARTED_AT, startedAt.toString())
    }
}
