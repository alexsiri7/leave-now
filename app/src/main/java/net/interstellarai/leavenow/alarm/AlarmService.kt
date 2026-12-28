package net.interstellarai.leavenow.alarm

import android.annotation.SuppressLint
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
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.storage.StorageException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val ACTION_END = "net.interstellarai.leavenow.END_ALARM"
private const val ACTION_SILENCE = "net.interstellarai.leavenow.SILENCE_ALARM"
private const val ACTION_FOLLOW_NEXT = "net.interstellarai.leavenow.FOLLOW_NEXT"

/** Longer than TfL predicts ahead. What a journey needs, which can be further away, is decided once it is read. */
private val AWAKE_FOR = 3.hours

/** Runs while there is an alarm for a departure or a journey: keeps its departure or journey up to date, shows the countdown, and is all that ever sounds it. */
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
            startForeground(AlarmNotifications.COUNTDOWN_ID, notifications.countdown(alarms.current.value?.notice()))
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.w("AlarmService", "Not allowed in the foreground", e)
            if (running == null) { // Android's own alarm is still set.
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_END) scope.launch { if (!alarms.followsTrip) alarms.end() }
        if (intent?.action == ACTION_SILENCE) onceRead { silence() }
        if (intent?.action == ACTION_FOLLOW_NEXT) onceRead { followNext() }
        if (intent?.action == ACTION_ALARM_DUE) due.value = true
        latestStart.value = startId
        if (running == null) running = scope.launch { run() }
        return START_STICKY
    }

    /** A tap may have started this process, which has then yet to read the alarm. */
    private fun onceRead(change: suspend Alarms.() -> Unit) = scope.launch {
        alarms.current.first { it != null }
        alarms.change()
    }

    private fun Alarm.notice() = notice(this@AlarmService, Clock.System.now(), alarms.mayBeLate.value)

    override fun onDestroy() {
        scope.cancel()
        sound.stop()
        notifications.hideSounding()
        notifications.hideDropped()
        notifications.hideChanged()
        app.alarmWakeLock.release()
    }

    private suspend fun CoroutineScope.run() {
        restore()?.let(::showIfMissed)
        launch { track(alarms, app::departuresForAlarm) }
        launch { soundWhenTriggered() }
        launch { showDrop() }
        launch { app.keepCheckingJourney() }
        launch { showChange() }
        showCountdown()
    }

    /** Returns the alarm that was over before any process took it up, if that is what was stored. */
    private suspend fun restore(): Alarm? {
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
            } catch (e: StorageException) {
                if (!failed) Log.w("AlarmService", "The alarm cannot be read yet", e)
                failed = true
                delay(1.seconds)
            }
        }
    }

    private suspend fun soundWhenTriggered() = alarms.current
        .map { alarm -> alarm?.takeIf { it.isSounding } }
        // Not for each change of a followed journey, which would start the time that it sounds again.
        .distinctUntilChangedBy { it?.startedAt }
        .collectLatest { sounding ->
            when (sounding) {
                // A trip has no alarm.
                null, is ActiveTrip -> sound.stop()
                is AlarmSession -> {
                    soundUntilTimeout()
                    // First, because ending the alarm also ends this.
                    showIfMissed(sounding)
                    alarms.end()
                }
                is FollowedJourney -> {
                    soundUntilTimeout()
                    alarms.soundTimedOut()
                }
            }
        }

    /** Alerts once for each drop, and leaves the alert away if the user dismisses it. */
    private suspend fun showDrop() {
        var alerted = false
        alarms.current.collectLatest { alarm ->
            val session = alarm as? AlarmSession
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

    /** Alerts once for each change, also across processes, and leaves the alert away if the user dismisses it. */
    private suspend fun showChange(): Nothing = alarms.current.collectLatest { alarm ->
        val journey = alarm as? FollowedJourney
        val change = journey?.changeToConfirm ?: return@collectLatest notifications.hideChanged()
        var shown: ChangeAlert? = null
        while (true) {
            val alert = journey.changeAlert(this, Clock.System.now()) ?: return@collectLatest
            val isNew = !change.isTold
            if (isNew || alert != shown && notifications.showsChanged) notifications.showChanged(alert, isNew)
            if (isNew) {
                // Emits the journey again, which ends this.
                alarms.changeJourney(journey.startedAt) { latest ->
                    if (latest.change == change) latest.copy(change = change.copy(isTold = true)) else latest
                }
            }
            shown = alert
            delay(1.seconds)
        }
    }

    private suspend fun soundUntilTimeout() {
        sound.start()
        delay(UNANSWERED_FOR)
        sound.stop()
    }

    /** Not after the user has stopped the sound. */
    private fun showIfMissed(alarm: Alarm) = when (alarm) {
        is AlarmSession ->
            notifications.showMissed(alarm.countdown(Clock.System.now(), mayBeLate = false).departure(resources))
        is FollowedJourney ->
            if (alarm.sound != FollowedJourney.Sound.Stopped) notifications.showMissed(alarm.destination) else Unit
        is ActiveTrip -> Unit
    }

    /**
     * Also stops the service once there is no alarm, unless it has been started again for a new one. Each start decides
     * anew whether the phone may sleep, because it has taken the wake lock.
     */
    private suspend fun showCountdown() =
        combine(alarms.current, latestStart, ::Pair).collectLatest { (alarm, startId) ->
            // A trip has its own service.
            if (alarm == null || alarm is ActiveTrip) {
                notifications.hideSounding()
                stopSelfResult(startId)
                return@collectLatest
            }
            if (!alarm.isSounding) notifications.hideSounding()
            var shown: AlarmNotice? = null
            var awake: Boolean? = null
            while (true) {
                alarms.tick()
                if (alarm is FollowedJourney && alarm.isOver(Clock.System.now())) {
                    // First, because ending the journey also ends this.
                    showIfMissed(alarm)
                    alarms.endIfOver()
                }
                val notice = alarm.notice()
                if (notice != shown) {
                    notifications.showCountdown(notice)
                    if (alarm.isSounding) notifications.showSounding(notice)
                }
                shown = notice
                if (alarm is FollowedJourney) {
                    // While Android refuses to wake the phone, only staying awake can sound the alarm.
                    val needsAwake = alarm.needsAwake(Clock.System.now()) || alarms.mayBeLate.value
                    if (needsAwake != awake) keepAwake(needsAwake)
                    awake = needsAwake
                }
                delay(1.seconds)
            }
        }

    /** Without a limit, because the journey can be days away. It ends with the need for it, or with the service. */
    @SuppressLint("Wakelock", "WakelockTimeout")
    private fun keepAwake(awake: Boolean) = if (awake) app.alarmWakeLock.acquire() else app.alarmWakeLock.release()

    companion object {
        /** Looks at the stored alarm. [due] is for when Android's own alarm went off. */
        fun start(context: Context, due: Boolean = false) {
            // The phone may go back to sleep before the service has started.
            (context.applicationContext as LeaveNowApplication).alarmWakeLock.acquire(AWAKE_FOR.inWholeMilliseconds)
            val intent = Intent(context, AlarmService::class.java)
            context.startForegroundService(if (due) intent.setAction(ACTION_ALARM_DUE) else intent)
        }

        internal fun endIntent(context: Context) = Intent(context, AlarmService::class.java).setAction(ACTION_END)

        internal fun silenceIntent(context: Context) =
            Intent(context, AlarmService::class.java).setAction(ACTION_SILENCE)

        internal fun followNextIntent(context: Context) =
            Intent(context, AlarmService::class.java).setAction(ACTION_FOLLOW_NEXT)
    }
}
