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
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testSecretKey
import net.interstellarai.leavenow.ui.words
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
import java.security.KeyStoreException
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Robolectric has no Android Keystore. */
class ReadableAlarmApplication : LeaveNowApplication() {
    val key = testSecretKey()

    @Volatile var cipherAvailable = true

    @Volatile var readRefused = false

    public override fun alarmCipher() = StorageCipher {
        if (cipherAvailable) key else {
            readRefused = true
            throw KeyStoreException()
        }
    }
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
    fun `an alarm for a departure from an earlier version sounds when Android's own goes off`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        runBlocking {
            alarmStore(directory, (app as ReadableAlarmApplication).alarmCipher())
                .write(alarmDueIn(0.minutes, startedAt = Clock.System.now()))
        }
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { vibrates }
        waitUntil { notification(SOUNDING_ID)?.text?.contains("Victoria") == true }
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
        runBlocking { app.alarms.start(alarmDueIn(6.minutes, startedAt = Clock.System.now()).toJourney()) }
        val service = service(Intent())
        assertTrue(shadowOf(service.get()).lastForegroundNotification.warns())
        passes(seconds = 5)
        assertTrue(countdownWarns())

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        waitUntil { !countdownWarns() }
        service.destroy()
    }

    /**
     * For while the service runs. Blocking the main thread would deadlock if the service is halfway through a change,
     * since it needs that thread to finish.
     */
    private fun change(change: suspend Alarms.() -> Unit) {
        val job = MainScope().launch { app.alarms.change() }
        waitUntil { job.isCompleted }
    }

    private fun tap(service: ServiceController<AlarmService>, action: Notification.Action) {
        service.get().onStartCommand(shadowOf(action.actionIntent).savedIntent, 0, 2)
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
        val times = listOf(followed.arrivesAt, followed.leaveAt - 3.minutes).map { app.words().clockTime(it) }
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

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `a journey that nobody ends is over 5 minutes after the time to leave, with a notification for where`() {
        // 4 minutes past the time to leave.
        val followed = journeyLeavingIn(40.minutes, startedAt = Clock.System.now() - 44.minutes)
        store(followed.copy(sound = FollowedJourney.Sound.Unanswered))
        val service = service(Intent())
        waitUntil { journey != null }
        passes(seconds = 3)
        assertNull(missedNotice)
        assertFalse(shadowOf(service.get()).isStoppedBySelf)

        // As the real clock would get there, a minute later.
        val startedAt = journey!!.startedAt
        change { changeJourney(startedAt) { it.copy(leaveAt = Clock.System.now() - UNANSWERED_FOR) } }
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
    private fun clock(time: Instant) = app.words().clockTime(time)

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

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `with an older trip left behind, a due journey still sounds and can be cancelled`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val cipher = (app as ReadableAlarmApplication).alarmCipher()
        val due = dueJourney()
        runBlocking { tripStore(directory, cipher).write(tripByBus(due.startedAt - 1.minutes)) }
        store(due)

        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { vibrates && journey != null }
        assertFalse(directory.resolve("trip").exists())

        service.get().onStartCommand(AlarmService.endIntent(app), 0, 2)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(app.alarms.isStored)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `with an older trip left behind, an over journey leaves the missed notification`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val cipher = (app as ReadableAlarmApplication).alarmCipher()
        val over = journeyLeavingIn(40.minutes, startedAt = Clock.System.now() - 50.minutes)
        runBlocking { tripStore(directory, cipher).write(tripByBus(over.startedAt - 1.minutes)) }
        store(over)

        val service = service(Intent())
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertEquals("Work", missedNotice?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertFalse(app.alarms.isStored)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `with an older trip left behind, cancelling the alarm service ends a newer journey`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val cipher = (app as ReadableAlarmApplication).alarmCipher()
        val now = Clock.System.now()
        runBlocking { tripStore(directory, cipher).write(tripByBus(now)) }
        store(journeyLeavingIn(40.minutes, startedAt = now + 1.minutes))

        val service = service(AlarmService.endIntent(app))
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(app.alarms.isStored)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `when both files cannot be read yet, cancelling the alarm service keeps a newer trip once readable`() {
        val readable = app as ReadableAlarmApplication
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { readable.key }
        val now = Clock.System.now()
        store(journeyLeavingIn(40.minutes, startedAt = now))
        runBlocking { tripStore(directory, fileCipher).write(tripByBus(now + 1.minutes)) }
        readable.cipherAvailable = false

        val service = service(AlarmService.endIntent(app))
        waitUntil { readable.readRefused }
        assertTrue(directory.resolve("trip").exists())

        readable.cipherAvailable = true
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        change { }
        service.destroy()
        assertTrue(app.alarms.current.value is ActiveTrip)
        assertTrue(app.alarms.isStored)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `when both files cannot be read yet, cancelling the alarm service ends a newer journey once readable`() {
        val readable = app as ReadableAlarmApplication
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { readable.key }
        val now = Clock.System.now()
        runBlocking { tripStore(directory, fileCipher).write(tripByBus(now)) }
        store(journeyLeavingIn(40.minutes, startedAt = now + 1.minutes))
        readable.cipherAvailable = false

        val service = service(AlarmService.endIntent(app))
        waitUntil { readable.readRefused }
        assertTrue(app.alarms.isStored)

        readable.cipherAvailable = true
        waitUntil { shadowOf(service.get()).isStoppedBySelf && !app.alarms.isStored }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `after handing over to a trip, a surviving alarm service still sounds a newly followed journey`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        directory.resolve("alarm").delete()
        val cipher = (app as ReadableAlarmApplication).alarmCipher()
        runBlocking { tripStore(directory, cipher).write(tripByBus(Clock.System.now())) }

        val service = service(Intent())
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertEquals(TripService::class.java.name, shadowOf(app).nextStartedService?.component?.className)

        change { assertTrue(start(journeyLeavingIn(3.minutes, startedAt = Clock.System.now() + 1.seconds))) }
        service.get().onStartCommand(Intent(), 0, 2)
        waitUntil { vibrates && journey != null }
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `an end tap waiting on unreadable files does not delete a replacement journey`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        directory.resolve("trip").writeText("not a trip at all")
        store(journeyLeavingIn(40.minutes, startedAt = Clock.System.now()))

        val service = service(AlarmService.endIntent(app))
        passes(seconds = 2)

        val replacement = journeyLeavingIn(30.minutes, startedAt = Clock.System.now())
        change { assertTrue(start(replacement)) }
        passes(seconds = 2)

        assertTrue(app.alarms.current.value is FollowedJourney)
        assertTrue(app.alarms.isStored)
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }
}
