package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Looper
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.clockTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.IOException
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Robolectric has no Android Keystore. */
class ReadableAlarmApplication : LeaveNowApplication() {
    private val cipher = testCipher()

    public override fun alarmCipher() = cipher
    override fun httpEngine() = MockEngine { respondError(HttpStatusCode.ServiceUnavailable) }
}

/** With a stored alarm that cannot be read, except under [ReadableAlarmApplication]. */
@RunWith(RobolectricTestRunner::class)
class AlarmServiceTest {
    private val app = ApplicationProvider.getApplicationContext<LeaveNowApplication>()
    private val vibrates
        get() = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator).isVibrating

    private val notificationManager = app.getSystemService(NotificationManager::class.java)

    private val missedNotice
        get() = shadowOf(notificationManager).allNotifications
            .find { it.flags and Notification.FLAG_AUTO_CANCEL != 0 }

    private val dropAlert: Notification? get() = shadowOf(notificationManager).getNotification(DROPPED_ID)

    @Before
    fun haveNoAlarmSound() = ShadowMediaPlayer.addException(
        DataSource.toDataSource(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)),
        IOException(),
    )

    @Before
    fun storeUnreadableAlarm() =
        app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve("alarm").writeText("not an alarm")

    private fun service(intent: Intent): ServiceController<AlarmService> =
        Robolectric.buildService(AlarmService::class.java, intent).create().startCommand(0, 1)

    /** The alarm is read on another thread, which the main looper's own clock does not wait for. */
    private fun passes(seconds: Int) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        Thread.sleep(5)
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            passes(seconds = 1)
        }
        throw AssertionError("Waited in vain")
    }

    @Test
    fun `an alarm that cannot be read sounds when Android's own goes off, until it is stopped`() {
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { vibrates }

        service.get().onStartCommand(AlarmService.endIntent(app), 0, 2)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(vibrates)
        assertFalse(app.alarms.isStored)
    }

    @Test
    fun `an alarm that cannot be read does not sound before then, and is kept`() {
        val service = service(Intent())
        passes(seconds = 60)

        assertFalse(vibrates)
        assertTrue(app.alarms.isStored)
        service.destroy()
    }

    @Test
    fun `nobody stopping it, the alarm falls silent after five minutes and leaves a notification`() {
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { vibrates }
        passes(seconds = 290)
        assertTrue(vibrates)

        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertFalse(vibrates)
        service.destroy()
        assertNotNull(missedNotice)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `nobody stopping an alarm that can be read, it is over after five minutes and the notification says for what`() {
        runBlocking { app.alarms.start(alarmDueIn(0.minutes, startedAt = Clock.System.now())) }
        val service = service(Intent())
        waitUntil { vibrates }
        passes(seconds = 290)
        assertTrue(vibrates)
        assertNull(missedNotice)

        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertFalse(vibrates)
        assertFalse(app.alarms.isStored)
        assertTrue("Victoria" in missedNotice?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString())
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `while Android does not allow the alarm, its notification says so`() {
        val warning = app.getString(R.string.alarm_not_allowed)
        val notifications = shadowOf(notificationManager)
        fun Notification.warns() = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.contains(warning) == true
        fun countdownWarns() = notifications.getNotification(AlarmNotifications.COUNTDOWN_ID).warns()

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        runBlocking { app.alarms.start(alarmDueIn(6.minutes, startedAt = Clock.System.now())) }
        val service = service(Intent())
        assertTrue(shadowOf(service.get()).lastForegroundNotification.warns())
        passes(seconds = 5)
        assertTrue(countdownWarns())

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        waitUntil { !countdownWarns() }
        service.destroy()
    }

    private fun start(session: AlarmSession) = session.also { runBlocking { assertTrue(app.alarms.start(it)) } }

    /**
     * For while the service runs. Blocking the main thread would deadlock if the service is halfway through a change,
     * since it needs that thread to finish.
     */
    private fun change(change: suspend Alarms.() -> Unit) {
        val job = MainScope().launch { app.alarms.change() }
        waitUntil { job.isCompleted }
    }

    private val dropAlertText get() = dropAlert?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()

    private fun tap(service: ServiceController<AlarmService>, action: Notification.Action) {
        service.get().onStartCommand(shadowOf(action.actionIntent).savedIntent, 0, 2)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a ghost bus is reported with the next one, and one tap moves the alarm to that`() {
        val session = start(alarmDueIn(1.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        change { refreshed(session.startedAt, listOf(session.nextBus())) }
        passes(seconds = 3)
        assertNull(dropAlert)

        change { refreshed(session.startedAt, listOf(session.nextBus())) }
        waitUntil { dropAlert != null }
        val alert = dropAlert!!
        assertTrue("73" in alert.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue("14 min" in dropAlertText)

        tap(service, alert.actions.single { it.title == app.getString(R.string.alarm_follow_next) })
        waitUntil { dropAlert == null }
        assertEquals(session.nextBus(), app.alarms.session?.followed?.departure)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a bus is not reported as dropped when refreshes fail in a tunnel`() {
        val session = start(alarmDueIn(1.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        change { repeat(2) { refreshFailed(session.startedAt) } }
        passes(seconds = 3)

        assertNull(dropAlert)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `the alert goes when the bus reappears`() {
        val session = start(droppedAlarmDueIn(6.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        waitUntil { dropAlert != null }

        change { refreshed(session.startedAt, listOf(session.followed.departure)) }
        waitUntil { dropAlert == null }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `the alert keeps up with the next bus`() {
        val session = start(droppedAlarmDueIn(6.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        waitUntil { "14 min" in dropAlertText }

        val later = session.nextBus().run { copy(time = time + 5.minutes) }
        change { refreshed(session.startedAt, listOf(later)) }
        waitUntil { "19 min" in dropAlertText }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `when the next bus drops too, that is reported, and one tap moves the alarm again`() {
        start(droppedAlarmDueIn(6.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        waitUntil { dropAlert != null }
        tap(service, dropAlert!!.actions.first())
        waitUntil { dropAlert == null }

        val moved = app.alarms.session!!
        val third = moved.arrivingLater(5.minutes).copy(vehicleId = "LTZ1999")
        change { repeat(2) { refreshed(moved.startedAt, listOf(third)) } }
        waitUntil { dropAlert != null }
        tap(service, dropAlert!!.actions.first())
        waitUntil { app.alarms.session?.followed?.departure == third }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a dismissed alert stays away when the next bus changes`() {
        val session = start(droppedAlarmDueIn(6.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        waitUntil { dropAlert != null }
        notificationManager.cancel(DROPPED_ID)

        val later = session.nextBus().run { copy(time = time + 5.minutes) }
        change { refreshed(session.startedAt, listOf(later)) }
        passes(seconds = 3)
        assertNull(dropAlert)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `the alarm still sounds for a dropped bus, until the next one is followed`() {
        start(droppedAlarmDueIn(0.seconds, startedAt = Clock.System.now()))
        val service = service(Intent())
        waitUntil { vibrates && dropAlert != null }

        tap(service, dropAlert!!.actions.first())
        waitUntil { !vibrates && dropAlert == null }
        assertTrue(app.alarms.session!!.isActive)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `following the next bus works from a process that has yet to read the alarm`() {
        val session = droppedAlarmDueIn(6.minutes, startedAt = Clock.System.now())
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val earlierProcess = Alarms(
            alarmStore(directory, (app as ReadableAlarmApplication).alarmCipher()),
            journeyStore(directory, app.alarmCipher()),
            tripStore(directory, app.alarmCipher()),
            { true },
        )
        runBlocking { earlierProcess.start(session) }

        val service = service(AlarmService.followNextIntent(app))
        waitUntil { app.alarms.session?.followed?.departure == session.nextBus() }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `cancelling a departure's alarm from its notification stops tracking, and leaves nothing that could sound`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val systemAlarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        start(alarmDueIn(6.minutes, startedAt = Clock.System.now()))
        val service = service(Intent())
        waitUntil { notification(AlarmNotifications.COUNTDOWN_ID) != null }
        assertEquals(1, systemAlarms.scheduledAlarms.size)

        tap(service, notification(AlarmNotifications.COUNTDOWN_ID)!!.button(R.string.cancel))
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertEquals(0, systemAlarms.scheduledAlarms.size)
        assertFalse(app.alarms.isStored)
        service.destroy()
        assertFalse(vibrates)
    }

    /** As an earlier process left it. */
    private fun store(journey: FollowedJourney) {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        directory.resolve("alarm").delete()
        runBlocking { journeyStore(directory, (app as ReadableAlarmApplication).alarmCipher()).write(journey) }
    }

    /** One whose alarm came due as the process was gone, to leave for in just under 3 minutes. */
    private fun dueJourney() = Clock.System.now().let { now ->
        journeyLeavingIn(40.minutes, startedAt = now - 37.minutes - 1.seconds).copy(alarmAt = now - 1.seconds)
    }

    private val journey get() = app.alarms.current.value as FollowedJourney?
    private fun notification(id: Int): Notification? = shadowOf(notificationManager).getNotification(id)
    private fun Notification.button(label: Int) = actions.single { it.title == app.getString(label) }
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a journey followed by a killed process sounds when due, and stopping that leaves the countdown on`() {
        store(dueJourney())
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        // Until the journey has been read, it only says to leave now.
        waitUntil { vibrates && notification(SOUNDING_ID)?.title == "Leave in 3 min" }
        assertTrue(app.alarmWakeLock.isHeld)

        tap(service, notification(SOUNDING_ID)!!.button(R.string.alarm_stop))
        waitUntil { !vibrates && notification(SOUNDING_ID) == null }
        passes(seconds = 60)
        assertFalse(vibrates)
        assertEquals(FollowedJourney.Sound.Stopped, journey?.sound)
        assertEquals("Leave in 3 min", notification(AlarmNotifications.COUNTDOWN_ID)!!.title)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `nobody stopping the sound of a journey, it falls silent after five minutes and the journey goes on`() {
        store(dueJourney())
        val service = service(Intent())
        waitUntil { vibrates }
        passes(seconds = 290)
        assertTrue(vibrates)

        waitUntil { !vibrates }
        // Stored on another thread, after the sound has stopped.
        waitUntil { journey?.sound == FollowedJourney.Sound.Unanswered }
        passes(seconds = 5)
        assertEquals(FollowedJourney.Sound.Unanswered, journey?.sound)
        assertNull(missedNotice)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `new times for a journey do not make its alarm sound for longer`() {
        store(dueJourney())
        val service = service(Intent())
        waitUntil { vibrates }
        repeat(7) {
            val startedAt = journey!!.startedAt
            change { changeJourney(startedAt) { it.copy(arrivesAt = it.arrivesAt + 1.minutes) } }
            passes(seconds = 60)
        }

        assertFalse(vibrates)
        assertEquals(FollowedJourney.Sound.Unanswered, journey?.sound)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a followed journey lets the phone sleep, and its notification says all there is to know and cancels it`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val followed = journeyLeavingIn(50.minutes, startedAt = Clock.System.now())
        runBlocking { assertTrue(app.alarms.start(followed)) }
        val service = service(Intent())
        waitUntil { !app.alarmWakeLock.isHeld }
        val countdown = notification(AlarmNotifications.COUNTDOWN_ID)!!
        assertEquals("Leave in 50 min", countdown.title)
        val text = countdown.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        val times = listOf(followed.arrivesAt, followed.leaveAt - 3.minutes).map { app.clockTime(it, london) }
        for (expected in times + "73" + "Work") assertTrue("$expected in $text", expected in text)

        tap(service, countdown.button(R.string.cancel))
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(vibrates)
        assertFalse(app.alarms.isStored)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `while Android refuses to wake the phone for a journey, the app keeps it awake`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        runBlocking { app.alarms.start(journeyLeavingIn(50.minutes, startedAt = Clock.System.now())) }
        val service = service(Intent())
        waitUntil { notification(AlarmNotifications.COUNTDOWN_ID) != null }
        // Longer than the lock that each start takes.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofHours(4))
        assertTrue(app.alarmWakeLock.isHeld)
        service.destroy()
        assertFalse(app.alarmWakeLock.isHeld)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a journey that nobody took up in time leaves a notification for where, without sounding`() {
        store(journeyLeavingIn(40.minutes, startedAt = Clock.System.now() - 50.minutes))
        val service = service(Intent())
        waitUntil { shadowOf(service.get()).isStoppedBySelf }

        assertEquals("Work", missedNotice?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertFalse(vibrates)
        assertFalse(app.alarms.isStored)
        service.destroy()
    }

    /** Waits for the real clock, which the service reads. */
    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a journey that nobody ends is over 5 minutes after the time to leave, with a notification for where`() {
        val endsAt = Clock.System.now() + 4.seconds
        val leaveAt = endsAt - 5.minutes
        store(journeyLeavingIn(40.minutes, leaveAt - 40.minutes).copy(sound = FollowedJourney.Sound.Unanswered))
        val service = service(Intent())
        waitUntil { journey != null }
        assertNull(missedNotice)

        Thread.sleep((endsAt - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0))
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertEquals("Work", missedNotice?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertFalse(app.alarms.isStored)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a journey whose sound the user stopped is not reported as missed`() {
        val over = journeyLeavingIn(40.minutes, startedAt = Clock.System.now() - 50.minutes)
        store(over.copy(sound = FollowedJourney.Sound.Stopped))
        val service = service(Intent())
        waitUntil { shadowOf(service.get()).isStoppedBySelf }

        assertNull(missedNotice)
        service.destroy()
    }

    /** To arrive by 19 minutes after it did when it was chosen, and followed for 40 minutes now. */
    private fun changed(kind: Change.Kind, change: FollowedJourney.() -> FollowedJourney = { this }): FollowedJourney {
        val start = Clock.System.now() - 40.minutes
        val chosen = journeyLeavingIn(92.minutes, start).let { it.withGoal(arriveBy = it.arrivesAt + 19.minutes) }
        val before = chosen.start(start)!!
        return before.copy(
            leaveAt = before.leaveAt - 20.minutes,
            checkedAt = Clock.System.now(),
            triedAt = Clock.System.now(),
            change = Change(kind, Cause(Cause.Kind.Stopped, "Victoria", "Suspended"), before.leaveAt),
        ).change()
    }

    private val changeAlert get() = notification(CHANGED_ID)
    private val Notification.text get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun clock(time: Instant) = app.clockTime(time, london)

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `Tube to bus alerts with what to take, when to leave and that it is in time, as loud as the phone allows`() {
        val journey = changed(Change.Kind.TakeOther)
        store(journey)
        val service = service(Intent())
        waitUntil { changeAlert != null }
        val alert = changeAlert!!

        assertEquals("Take the 73 instead", alert.title)
        assertTrue(alert.text, "Leave at ${clock(journey.leaveAt)}, not at ${clock(journey.leaveAt + 20.minutes)}" in alert.text)
        assertTrue(alert.text, "in time for ${clock(journey.arriveBy!!)}" in alert.text)
        assertTrue(alert.text, "Victoria: Suspended" in alert.text)
        val channel = notificationManager.getNotificationChannel(alert.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertTrue(channel.shouldVibrate())
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, channel.audioAttributes.usage)
        assertNotNull(channel.sound)
        assertFalse("not the alarm", vibrates)

        val opened = shadowOf(alert.button(R.string.journey_other_ways).actionIntent).savedIntent
        assertEquals(ACTION_OTHER_WAYS, opened.action)
        assertNull("no places in it", opened.extras)
        service.destroy()
        assertNull(changeAlert)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `Too late to arrive in time alerts to leave now, and how late that is`() {
        store(changed(Change.Kind.TakeOther) {
            copy(leaveAt = Clock.System.now() + 50.seconds, arrivesAt = arriveBy!! + 8.minutes)
        })
        val service = service(Intent())
        waitUntil { changeAlert != null }

        assertTrue(changeAlert!!.text, changeAlert!!.text.startsWith("Leave now"))
        assertTrue(changeAlert!!.text, "8 min late" in changeAlert!!.text)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `No way left is what the alert says, and the alarm too, which still sounds`() {
        val noWay = "No way left to get to Work"
        store(changed(Change.Kind.NoWay) { copy(noWay = true, alarmAt = Clock.System.now() - 1.seconds) })
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { changeAlert != null && vibrates && notification(SOUNDING_ID)?.title == noWay }

        assertEquals(noWay, changeAlert!!.title)
        assertEquals(noWay, notification(AlarmNotifications.COUNTDOWN_ID)!!.title)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `each change alerts once, also after the process is killed, and not again once it is dismissed`() {
        store(changed(Change.Kind.TakeOther))
        val service = service(Intent())
        waitUntil { journey?.change?.isTold == true && changeAlert != null }
        notificationManager.cancel(CHANGED_ID)
        val startedAt = journey!!.startedAt
        change { changeJourney(startedAt) { it.copy(arrivesAt = it.arrivesAt + 1.minutes) } }
        passes(seconds = 3)
        assertNull(changeAlert)

        val later = Change(Change.Kind.ArriveLate, Cause(Cause.Kind.Late, "73"), journey!!.leaveAt)
        change { changeJourney(startedAt) { it.copy(change = later) } }
        waitUntil { changeAlert?.title == "You will arrive late" && journey?.change?.isTold == true }
        service.destroy()

        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val stored = runBlocking { journeyStore(directory, (app as ReadableAlarmApplication).alarmCipher()).read() }
        assertEquals(later.copy(isTold = true), stored?.change)
        val next = service(Intent())
        passes(seconds = 3)
        assertNull(changeAlert)
        next.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `confirming a change takes its alert away, and a later change alerts again`() {
        store(changed(Change.Kind.TakeOther))
        val service = service(Intent())
        waitUntil { journey?.change?.isTold == true && changeAlert != null }
        val startedAt = journey!!.startedAt
        val seen = journey!!.change!!
        change { changeJourney(startedAt) { it.confirmed(seen) } }
        waitUntil { changeAlert == null }

        change { changeJourney(startedAt) { it.copy(change = Change(Change.Kind.ArriveLate, seen.cause, it.leaveAt)) } }
        waitUntil { changeAlert?.title == "You will arrive late" }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `confirming that there is no way takes its alert away, and other lines alert only once there is a way`() {
        val move = changed(Change.Kind.TakeOther).change
        store(changed(Change.Kind.NoWay) { copy(noWay = true, change = change!!.copy(after = move)) })
        val service = service(Intent())
        waitUntil { journey?.change?.isTold == true && changeAlert != null }
        val startedAt = journey!!.startedAt
        change { changeJourney(startedAt) { it.confirmed(it.change!!) } }
        waitUntil { changeAlert == null }

        change { changeJourney(startedAt) { it.copy(noWay = false) } }
        waitUntil { changeAlert?.title == "Take the 73 instead" }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `the alert that still shows takes new times, without alerting again`() {
        store(changed(Change.Kind.TakeOther))
        val service = service(Intent())
        waitUntil { journey?.change?.isTold == true && changeAlert != null }
        val leaveAt = journey!!.leaveAt + 5.minutes
        val startedAt = journey!!.startedAt
        change { changeJourney(startedAt) { it.copy(leaveAt = leaveAt) } }

        waitUntil { clock(leaveAt) in changeAlert!!.text }
        assertTrue(changeAlert!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `No network keeps the time to leave and tells when the journey was last checked, and the phone sleeps again`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val now = Clock.System.now()
        // As TfL's answers always fail here.
        val followed = journeyLeavingIn(62.minutes, startedAt = now - 12.minutes).withGoal().start(now - 12.minutes)!!
        store(followed)
        val service = service(Intent())
        waitUntil { journey?.lastCheckFailed == true && !app.alarmWakeLock.isHeld }

        waitUntil {
            val warnings = notification(AlarmNotifications.COUNTDOWN_ID)?.extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)
            warnings?.toString() == "Last checked 12 min ago"
        }
        assertEquals(followed.leaveAt, journey?.leaveAt)
        assertNull(changeAlert)
        val check = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.single { it.alarmClockInfo == null }
        assertTrue(check.triggerAtMs - now.toEpochMilliseconds() in 299_000..310_000)
        service.destroy()
    }
}
