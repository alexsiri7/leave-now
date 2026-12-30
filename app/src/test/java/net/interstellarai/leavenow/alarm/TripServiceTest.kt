package net.interstellarai.leavenow.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testSecretKey
import net.interstellarai.leavenow.tfl.LegPath
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.respondJson
import net.interstellarai.leavenow.ui.words
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.security.KeyStoreException
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

class TripApplication : LeaveNowApplication() {
    val key = testSecretKey()

    @Volatile var cipherAvailable = true

    @Volatile var readRefused = false
    val fixes = MutableSharedFlow<Fix>(replay = 1)

    public override fun alarmCipher() = StorageCipher {
        if (cipherAvailable) key else {
            readRefused = true
            throw KeyStoreException()
        }
    }

    /** How many more times reading the position ends at once, as when Play services fails. */
    var failingReads = 0

    override fun positions() = if (failingReads-- > 0) emptyFlow() else fixes

    /** By part of the path. Everything else is not available. */
    var answers = emptyMap<String, String>()
    val requests = CopyOnWriteArrayList<String>()

    override fun httpEngine() = MockEngine { request ->
        val url = request.url.toString().also(requests::add)
        answers.entries.find { (path, _) -> path in url }?.let { respondJson(it.value) }
            ?: respondError(HttpStatusCode.ServiceUnavailable)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TripApplication::class)
class TripServiceTest {
    private val app = ApplicationProvider.getApplicationContext<TripApplication>()
    private val notificationManager get() = app.getSystemService(NotificationManager::class.java)
    private val notifications get() = shadowOf(notificationManager)
    private val shownStep
        get() = notifications.getNotification(TripNotifications.TRIP_ID)?.extras?.getCharSequence(Notification.EXTRA_TITLE)

    private fun activeAlert(id: Int) = notificationManager.activeNotifications.find { it.id == id }?.notification

    private fun allowLocation() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

    /** As an earlier process left it. */
    private fun store(trip: ActiveTrip) = runBlocking {
        tripStore(app.createDeviceProtectedStorageContext().noBackupFilesDir, app.alarmCipher()).write(trip)
    }

    private fun service(): ServiceController<TripService> =
        Robolectric.buildService(TripService::class.java, Intent()).create().startCommand(0, 1)

    private fun ServiceController<TripService>.tap(label: Int) {
        val action = notifications.getNotification(TripNotifications.TRIP_ID).actions.single { it.title == app.getString(label) }
        get().onStartCommand(shadowOf(action.actionIntent).savedIntent, 0, 2)
    }

    @Test
    fun `a trip of a killed process goes on, and its notification moves it on and ends it`() {
        allowLocation()
        store(tripByBus(Clock.System.now()))
        val service = service()
        waitUntil { shownStep == "Walk to Angel, 5 min" }
        assertTrue(app.tripWakeLock.isHeld)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, service.get().foregroundServiceType)

        service.tap(R.string.trip_next_step)
        waitUntil { shownStep == "73, off at Victoria" }

        service.tap(R.string.trip_end)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(app.alarms.isStored)
        assertFalse(app.tripWakeLock.isHeld)
    }

    @Test
    fun `the step follows the position, and arriving ends the trip and forgets the position`() {
        allowLocation()
        store(tripByBus(Clock.System.now()))
        val service = service()
        waitUntil { app.alarms.current.value != null }
        app.fixes.tryEmit(Fix(metresAlong(0), Clock.System.now()))
        waitUntil { shownStep == "73, off at Victoria" }
        assertTrue(app.tripPosition.value != null)

        app.fixes.tryEmit(Fix(metresAlong(2_000), Clock.System.now()))
        waitUntil { shownStep == "Walk to Work, 4 min" }
        app.fixes.tryEmit(Fix(metresAlong(2_400), Clock.System.now()))
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(app.alarms.isStored)
        assertNull(app.tripPosition.value)
    }

    @Test
    fun `the position is read again after that failed`() {
        allowLocation()
        app.failingReads = 1
        store(tripByBus(Clock.System.now()))
        app.fixes.tryEmit(Fix(metresAlong(0), Clock.System.now()))
        val service = service()
        waitUntil { shownStep == "73, off at Victoria" }
        service.destroy()
    }

    @Test
    fun `without precise location nothing is read, and the trip goes by the times`() {
        store(tripByBus(Clock.System.now() - 8.minutes))
        app.fixes.tryEmit(Fix(metresAlong(-400), Clock.System.now()))
        val service = service()
        waitUntil { shownStep == "73, off at Victoria" }

        assertNull(app.tripPosition.value)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.get().foregroundServiceType)
        service.destroy()
    }

    @Test
    fun `the next ride is looked up by its stop, and no request holds the position`() {
        allowLocation()
        val now = Clock.System.now()
        app.answers = mapOf(
            "StopPoint/490000001A" to """[{"lineName": "73", "lineId": "73", "vehicleId": "LTZ1505", "expectedArrival": "${now + 9.minutes}"}]""",
        )
        store(tripByBus(now))
        app.fixes.tryEmit(Fix(metresAlong(0), now))
        val service = service()
        waitUntil { (app.alarms.current.value as ActiveTrip?)?.live?.vehicleId == "LTZ1505" }
        service.destroy()

        assertTrue("${app.requests}", app.requests.none { "51.5" in it || "-0.1" in it })
    }

    /** As on the track that the Circle line shares. */
    @Test
    fun `a train listed under two lines is the next ride, by the routes of both`() {
        val now = Clock.System.now()
        fun route(vararg ids: String) = """{"orderedLineRoutes": [{"name": "There", "naptanIds": [${ids.joinToString { "\"$it\"" }}]}],
            "stopPointSequences": []}"""
        fun row(line: String) = """{"lineName": "$line", "lineId": "$line", "vehicleId": "201", "platformName": "Platform 1",
            "destinationNaptanId": "END", "destinationName": "END", "expectedArrival": "${now + 9.minutes}"}"""
        app.answers = mapOf(
            "Line/circle/Route" to route("490000001A", "490000002V", "END"),
            "Line/hammersmith-city/Route" to route("490000001A", "490000002V", "END"),
            "StopPoint/490000001A" to "[${row("circle")}, ${row("hammersmith-city")}]",
        )
        val circle = FollowedJourney.Ride("Circle", TransportMode.TUBE, "circle")
        store(tripByBus(now).let { trip -> trip.copy(steps = trip.steps.map { if (it.ride == null) it else it.copy(ride = circle) }) })
        val service = service()
        waitUntil { (app.alarms.current.value as ActiveTrip?)?.live?.departsAt == now + 9.minutes }
        service.destroy()
    }

    @Test
    fun `once the user allows the location during a trip it is read`() {
        store(tripByBus(Clock.System.now()))
        app.fixes.tryEmit(Fix(metresAlong(0), Clock.System.now()))
        val service = service()
        waitUntil { shownStep == "Walk to Angel, 5 min" }

        allowLocation()
        service.get().onStartCommand(Intent(), 0, 2)
        waitUntil { shownStep == "73, off at Victoria" }
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, service.get().foregroundServiceType)
        service.destroy()
    }

    @Test
    fun `a trip that cannot be read can be ended`() {
        app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve("trip")
            .writeBytes(app.alarmCipher().encrypt("not a trip".encodeToByteArray()))
        val service = service()
        service.get().onStartCommand(TripService.endIntent(app), 0, 2)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(app.alarms.isStored)
    }

    @Test
    fun `a journey that takes the place of the trip stops its service, and the alarm's own runs without ending a trip`() {
        store(tripByBus(Clock.System.now()))
        val alarmService = Robolectric.buildService(AlarmService::class.java, AlarmService.endIntent(app)).create().startCommand(0, 1)
        waitUntil { shadowOf(alarmService.get()).isStoppedBySelf }
        alarmService.destroy()
        assertEquals(Alarms.Kind.Trip, runBlocking { app.alarms.kind() })

        val service = service()
        runBlocking { app.alarms.start(journeyLeavingIn(40.minutes, Clock.System.now())) }
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertEquals(Alarms.Kind.Journey, runBlocking { app.alarms.kind() })
    }

    @Test
    fun `with an older trip left behind, ending the trip service does not end a newer journey`() {
        val now = Clock.System.now()
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        store(tripByBus(now))
        runBlocking { journeyStore(directory, app.alarmCipher()).write(journeyLeavingIn(40.minutes, now + 1.minutes)) }

        val service = Robolectric.buildService(TripService::class.java, TripService.endIntent(app)).create().startCommand(0, 1)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertEquals(Alarms.Kind.Journey, runBlocking { app.alarms.kind() })
        assertTrue(app.alarms.isStored)
    }

    @Test
    fun `with an older journey left behind, the trip goes on and clears the stale journey`() {
        val now = Clock.System.now()
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        runBlocking { journeyStore(directory, app.alarmCipher()).write(journeyLeavingIn(40.minutes, now)) }
        store(tripByBus(now + 1.minutes))

        val service = service()
        waitUntil { shownStep == "Walk to Angel, 5 min" }
        assertFalse(directory.resolve("followed_journey").exists())
        service.destroy()
    }

    @Test
    fun `when both files cannot be read yet, ending the trip service still ends a newer trip once readable`() {
        val now = Clock.System.now()
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { app.key }
        runBlocking { journeyStore(directory, fileCipher).write(journeyLeavingIn(40.minutes, now)) }
        runBlocking { tripStore(directory, fileCipher).write(tripByBus(now + 1.minutes)) }
        app.cipherAvailable = false

        val service = Robolectric.buildService(TripService::class.java, TripService.endIntent(app)).create().startCommand(0, 1)
        waitUntil { app.readRefused }
        assertTrue(app.alarms.isStored)

        app.cipherAvailable = true
        waitUntil { shadowOf(service.get()).isStoppedBySelf && !app.alarms.isStored }
        service.destroy()
    }

    @Test
    fun `when both files cannot be read yet, ending the trip service keeps a newer journey once readable`() {
        val now = Clock.System.now()
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { app.key }
        runBlocking { tripStore(directory, fileCipher).write(tripByBus(now)) }
        runBlocking { journeyStore(directory, fileCipher).write(journeyLeavingIn(40.minutes, now + 1.minutes)) }
        app.cipherAvailable = false

        val service = Robolectric.buildService(TripService::class.java, TripService.endIntent(app)).create().startCommand(0, 1)
        waitUntil { app.readRefused }
        assertTrue(app.alarms.isStored)

        app.cipherAvailable = true
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        val settled = MainScope().launch { app.alarms.kind() }
        waitUntil { settled.isCompleted }
        service.destroy()
        assertTrue(app.alarms.current.value is FollowedJourney)
        assertTrue(app.alarms.isStored)
    }

    @Test
    fun `an end tap waiting on unreadable files does not delete a replacement trip`() {
        val directory = app.createDeviceProtectedStorageContext().noBackupFilesDir
        directory.resolve("followed_journey").writeText("not a journey at all")
        store(tripByBus(Clock.System.now()))

        val service = Robolectric.buildService(TripService::class.java, TripService.endIntent(app)).create().startCommand(0, 1)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

        val replacement = tripByBus(Clock.System.now())
        val started = MainScope().launch { assertTrue(app.alarms.start(replacement)) }
        waitUntil { started.isCompleted }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

        assertTrue(app.alarms.current.value is ActiveTrip)
        assertTrue(app.alarms.isStored)
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    @Test
    fun `a bus trip fetches its routes, alerts once on its own vibrating channel, and clears on ending`() {
        allowLocation()
        val now = Clock.System.now()
        val before = metresAlong(1_500)
        val start = metresAlong(0)
        val end = metresAlong(2_000)
        app.answers = mapOf(
            "Line/73/Route" to """{
                "orderedLineRoutes": [{"name": "73", "naptanIds": ["490000001A", "BEFORE", "490000002V"]}],
                "stopPointSequences": [{"stopPoint": [
                    {"id": "490000001A", "name": "Angel", "lat": ${start.latitude}, "lon": ${start.longitude}},
                    {"id": "BEFORE", "name": "Before", "lat": ${before.latitude}, "lon": ${before.longitude}},
                    {"id": "490000002V", "name": "Victoria", "lat": ${end.latitude}, "lon": ${end.longitude}}
                ]}]
            }""",
        )
        store(tripByBus(now))
        app.fixes.tryEmit(Fix(metresAlong(0), now))
        val service = service()
        waitUntil { shownStep == "73, off at Victoria" && app.requests.any { "Line/73/Route" in it } }
        app.fixes.tryEmit(Fix(metresAlong(1_200), now))
        waitUntil { (app.alarms.current.value as? ActiveTrip)?.isRiding == true }
        assertNull(activeAlert(TripNotifications.GET_OFF_ID))

        app.fixes.tryEmit(Fix(metresAlong(1_450), now))
        waitUntil { activeAlert(TripNotifications.GET_OFF_ID) != null }
        val alert = activeAlert(TripNotifications.GET_OFF_ID)!!
        assertEquals("Get off next at Victoria", alert.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(0, alert.flags and Notification.FLAG_ONGOING_EVENT)
        val channel = notificationManager.getNotificationChannel(alert.channelId)
        assertEquals(GET_OFF_CHANNEL, channel.id)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNull(channel.sound)
        assertTrue(channel.shouldVibrate())
        assertArrayEquals(longArrayOf(0, 800), channel.vibrationPattern)

        app.fixes.tryEmit(Fix(metresAlong(1_600), now))
        waitUntil { app.tripPosition.value?.position == metresAlong(1_600) }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertSame(alert, activeAlert(TripNotifications.GET_OFF_ID))

        service.tap(R.string.trip_end)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertNull(activeAlert(TripNotifications.GET_OFF_ID))
    }

    @Test
    fun `a restarted service finds a shown alert and does not post it again`() {
        allowLocation()
        val now = Clock.System.now()
        val trip = tripByBus(now - 8.minutes).copy(current = 1, isRiding = true)
        TripNotifications(app).showAlert(trip, ActiveTrip.Alert(ActiveTrip.Alert.Moment.GetOff, 1))
        val shown = activeAlert(TripNotifications.GET_OFF_ID)!!
        store(trip)
        app.fixes.tryEmit(Fix(metresAlong(1_900), now))

        val service = service()
        waitUntil {
            (app.alarms.current.value as? ActiveTrip)?.alerts?.contains(
                ActiveTrip.Alert(ActiveTrip.Alert.Moment.GetOff, 1),
            ) == true && app.tripPosition.value?.position == metresAlong(1_900)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertSame(shown, activeAlert(TripNotifications.GET_OFF_ID))
        service.destroy()
    }

    @Test
    fun `a change alerts for the next ride on its own channel and clears once boarded`() {
        val now = Clock.System.now()
        val ride1 = FollowedJourney.Ride("Victoria", TransportMode.TUBE, "victoria")
        val ride2 = FollowedJourney.Ride("73", TransportMode.BUS, "73")
        fun path(from: Int, to: Int) = listOf(LegPath(listOf(metresAlong(from), metresAlong(to)), isTfls = true))
        val steps = listOf(
            FollowedJourney.Step(null, now - 10.minutes, now - 6.minutes, null, "King's Cross", path(-400, 0)),
            FollowedJourney.Step(ride1, now - 6.minutes, now - 1.minutes, "King's Cross", "Oxford Circus", path(0, 1_000), listOf("TUBE0"), listOf("TUBE1")),
            FollowedJourney.Step(ride2, now + 1.minutes, now + 11.minutes, "Oxford Circus", "Victoria", path(1_000, 2_000), listOf("490000001A"), listOf("490000002V")),
        )
        store(ActiveTrip(now - 10.minutes, "Victoria", metresAlong(2_000), steps, startsAtUser = true, current = 2))
        val service = service()
        waitUntil { activeAlert(TripNotifications.NEXT_RIDE_ID) != null }

        val alert = activeAlert(TripNotifications.NEXT_RIDE_ID)!!
        assertEquals("73 is coming", alert.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Leaves Oxford Circus at ${app.words().clockTime(now + 1.minutes)}", alert.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(0, alert.flags and Notification.FLAG_ONGOING_EVENT)
        val channel = notificationManager.getNotificationChannel(alert.channelId)
        assertEquals(NEXT_RIDE_CHANNEL, channel.id)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNull(channel.sound)
        assertTrue(channel.shouldVibrate())
        assertArrayEquals(longArrayOf(0, 200, 200, 200), channel.vibrationPattern)

        // Boarding hides the next-ride alert.
        runBlocking { app.alarms.changeTrip(now - 10.minutes) { it.copy(isRiding = true) } }
        waitUntil { activeAlert(TripNotifications.NEXT_RIDE_ID) == null }
        service.destroy()
    }
}
