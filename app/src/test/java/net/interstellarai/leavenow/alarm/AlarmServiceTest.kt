package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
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
        assertEquals(session.nextBus(), app.alarms.session.value?.followed?.departure)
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

        val moved = app.alarms.session.value!!
        val third = moved.arrivingLater(5.minutes).copy(vehicleId = "LTZ1999")
        change { repeat(2) { refreshed(moved.startedAt, listOf(third)) } }
        waitUntil { dropAlert != null }
        tap(service, dropAlert!!.actions.first())
        waitUntil { app.alarms.session.value?.followed?.departure == third }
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
        assertTrue(app.alarms.session.value!!.isActive)
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `following the next bus works from a process that has yet to read the alarm`() {
        val session = droppedAlarmDueIn(6.minutes, startedAt = Clock.System.now())
        val earlierProcess = Alarms(
            alarmStore(
                app.createDeviceProtectedStorageContext().noBackupFilesDir,
                (app as ReadableAlarmApplication).alarmCipher(),
            ),
            { true },
        )
        runBlocking { earlierProcess.start(session) }

        val service = service(AlarmService.followNextIntent(app))
        waitUntil { app.alarms.session.value?.followed?.departure == session.nextBus() }
        service.destroy()
    }
}
