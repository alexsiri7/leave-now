package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.interstellarai.leavenow.alarm.Alarms.Kind
import net.interstellarai.leavenow.alarm.AlarmViewModel.Problem
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.storage.testSecretKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyStoreException
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val session = alarmDueIn(6.minutes)
    private val trackedJourney = session.toJourney()
    private var missing = emptySet<AlarmPermission>()
    private var now = alarmStart
    private var serviceStarts = 0

    @Before
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMain() = Dispatchers.resetMain()

    private fun alarms(cipher: StorageCipher = testCipher()) =
        Alarms(alarmStore(folder.root, cipher), journeyStore(folder.root, cipher), tripStore(folder.root, cipher), { true }, { now })

    private fun viewModel(alarms: Alarms) = AlarmViewModel(alarms, { missing }, { serviceStarts++ })

    @Test
    fun `with either permission missing no alarm is set, and it starts once both are allowed`() {
        for (permission in AlarmPermission.entries) {
            val alarms = alarms()
            val viewModel = viewModel(alarms)
            serviceStarts = 0
            missing = setOf(permission)
            viewModel.start(trackedJourney)
            viewModel.checkPermissions()

            assertEquals(Problem.NotAllowed(trackedJourney, missing), viewModel.problem.value)
            assertNull(viewModel.current.value)
            assertFalse(alarms.isStored)
            assertEquals(0, serviceStarts)

            missing = emptySet()
            viewModel.checkPermissions()
            assertNull(viewModel.problem.value)
            assertEquals(session, alarms.session)
            assertEquals(1, serviceStarts)
            viewModel.end()
        }
    }

    @Test
    fun `a confirmed change stays confirmed for a later process, with the rest of the journey as it was`() = runTest {
        val cipher = testCipher()
        val alarms = alarms(cipher)
        val change = Change(Change.Kind.TakeOther, Cause(Cause.Kind.Late, "Victoria"), alarmStart + 60.minutes)
        alarms.start(journeyLeavingIn(40.minutes).copy(change = change))
        val changed = alarms.current.value as FollowedJourney
        viewModel(alarms).confirmChange(changed, change)

        val later = alarms(cipher)
        later.restore()
        assertEquals(changed.copy(change = null), later.current.value)
    }

    @Test
    fun `a dismissed request does not start later`() {
        val viewModel = viewModel(alarms())
        missing = setOf(AlarmPermission.ExactAlarms)
        viewModel.start(trackedJourney)
        viewModel.dismissProblem()
        missing = emptySet()
        viewModel.checkPermissions()

        assertNull(viewModel.current.value)
    }

    @Test
    fun `an alarm that cannot be stored is reported and not shown as set`() {
        val viewModel = viewModel(alarms(StorageCipher { throw KeyStoreException() }))
        viewModel.start(trackedJourney)

        assertEquals(Problem.NotStored(trackedJourney), viewModel.problem.value)
        assertNull(viewModel.current.value)
        assertEquals(0, serviceStarts)
    }

    private val AlarmViewModel.alarmFillsScreen get() = current.value!!.fillsScreen(left.value)

    @Test
    fun `back leaves the alarm set, and a newer prediction does not bring its screen back, but opening it does`() =
        runTest {
            val alarms = alarms()
            val viewModel = viewModel(alarms)
            viewModel.start(trackedJourney)
            assertTrue(viewModel.alarmFillsScreen)

            viewModel.leaveScreen()
            assertFalse(viewModel.alarmFillsScreen)
            assertTrue(alarms.isStored)

            alarms.refreshed(session.startedAt, listOf(session.arrivingLater(by = 1.minutes)))
            assertFalse(viewModel.alarmFillsScreen)

            viewModel.openScreen()
            assertTrue(viewModel.alarmFillsScreen)
        }

    @Test
    fun `after back, the alarm fills the screen again once it triggers, until the user goes back again`() = runTest {
        val alarms = alarms()
        val viewModel = viewModel(alarms)
        viewModel.start(trackedJourney)
        viewModel.leaveScreen()
        now += 6.minutes
        alarms.tick()
        assertTrue(viewModel.alarmFillsScreen)

        viewModel.leaveScreen()
        assertFalse(viewModel.alarmFillsScreen)
    }

    @Test
    fun `after back, a new alarm fills the screen`() {
        val viewModel = viewModel(alarms())
        viewModel.start(trackedJourney)
        viewModel.leaveScreen()
        now += 1.minutes
        viewModel.start(alarmDueIn(8.minutes, startedAt = now).toJourney())
        viewModel.replace()

        assertTrue(viewModel.alarmFillsScreen)
    }

    private val journey = journeyLeavingIn(40.minutes)
    private val AlarmViewModel.leaveAt get() = (current.value as? FollowedJourney)?.leaveAt

    @Test
    fun `following a journey asks before it replaces a journey, and only agreeing replaces it`() {
        val viewModel = viewModel(alarms())
        viewModel.start(journeyLeavingIn(20.minutes))
        val before = viewModel.current.value

        viewModel.start(journey)
        assertEquals(Problem.WouldReplace(journey, Kind.Journey), viewModel.problem.value)
        viewModel.dismissProblem()
        viewModel.replace()
        assertEquals(before, viewModel.current.value)

        viewModel.start(journey)
        viewModel.replace()
        assertNull(viewModel.problem.value)
        assertEquals(journey.leaveAt, viewModel.leaveAt)
    }

    @Test
    fun `a trip asks before it replaces a journey, unless it goes on with that one, and anything asks before it replaces a trip`() {
        val viewModel = viewModel(alarms())
        val trip = tripByBus()
        viewModel.start(journey)
        viewModel.start(trip)
        assertEquals(Problem.WouldReplace(trip, Kind.Journey), viewModel.problem.value)

        viewModel.dismissProblem()
        viewModel.goOn(trip)
        assertNull(viewModel.problem.value)
        assertEquals(trip, viewModel.current.value)
        for (other in listOf(journey, trip)) {
            viewModel.start(other)
            assertEquals(Problem.WouldReplace(other, Kind.Trip), viewModel.problem.value)
        }
    }

    @Test
    fun `a trip needs notifications, and not exact alarms`() {
        val viewModel = viewModel(alarms())
        val trip = tripByBus()
        missing = AlarmPermission.entries.toSet()
        viewModel.start(trip)
        assertEquals(Problem.NotAllowed(trip, setOf(AlarmPermission.Notifications)), viewModel.problem.value)

        missing = setOf(AlarmPermission.ExactAlarms)
        viewModel.checkPermissions()
        assertEquals(trip, viewModel.current.value)
    }

    @Test
    fun `a journey that has yet to be read is not replaced without asking`() = runTest {
        viewModel(alarms()).start(journey)

        val later = viewModel(alarms())
        later.start(trackedJourney)
        assertEquals(Problem.WouldReplace(trackedJourney, Kind.Journey), later.problem.value)

        // Also an alarm for a departure that an earlier version stored.
        folder.root.listFiles()?.forEach { it.delete() }
        alarmStore(folder.root).write(session)
        val afterUpdate = viewModel(alarms())
        afterUpdate.start(journey)
        assertEquals(Problem.WouldReplace(journey, Kind.Journey), afterUpdate.problem.value)
    }

    @Test
    fun `with both a journey and a trip stored, a new request names the newer one as what it would replace`() = runTest {
        val cipher = testCipher()
        tripStore(folder.root, cipher).write(tripByBus(alarmStart))
        journeyStore(folder.root, cipher).write(journeyLeavingIn(40.minutes, alarmStart + 1.minutes))

        val journeyNewer = viewModel(alarms(cipher))
        journeyNewer.start(tripByBus(alarmStart + 2.minutes))
        assertEquals(Kind.Journey, (journeyNewer.problem.value as Problem.WouldReplace).active)

        tripStore(folder.root, cipher).write(tripByBus(alarmStart + 2.minutes))
        val tripNewer = viewModel(alarms(cipher))
        tripNewer.start(journeyLeavingIn(40.minutes, alarmStart + 3.minutes))
        assertEquals(Kind.Trip, (tripNewer.problem.value as Problem.WouldReplace).active)
    }

    @Test
    fun `with both stored files unreadable, a new request still asks before replacing`() = runTest {
        val secretKey = testSecretKey()
        var available = true
        val flaky = StorageCipher { if (available) secretKey else throw KeyStoreException() }
        val fileCipher = StorageCipher { secretKey }
        tripStore(folder.root, fileCipher).write(tripByBus(alarmStart))
        journeyStore(folder.root, fileCipher).write(journeyLeavingIn(40.minutes, alarmStart + 1.minutes))
        available = false

        val viewModel = viewModel(alarms(flaky))
        val replacement = journeyLeavingIn(30.minutes, alarmStart + 2.minutes)
        viewModel.start(replacement)
        assertEquals(Problem.WouldReplace(replacement, null), viewModel.problem.value)

        // Once writing succeeds, agreeing to replace overwrites what was unreadable.
        available = true
        viewModel.replace()
        assertNull(viewModel.problem.value)
        assertEquals(replacement.start(now), viewModel.current.value)

        // When writing still fails after agreeing, it reports NotStored instead.
        tripStore(folder.root, fileCipher).write(tripByBus(alarmStart + 3.minutes))
        journeyStore(folder.root, fileCipher).write(journeyLeavingIn(40.minutes, alarmStart + 4.minutes))
        available = false
        val blocked = viewModel(alarms(flaky))
        blocked.start(replacement)
        assertEquals(Problem.WouldReplace(replacement, null), blocked.problem.value)
        blocked.replace()
        assertEquals(Problem.NotStored(replacement), blocked.problem.value)
    }

    @Test
    fun `a journey still publishing in restore is not replaced without asking`() = runTest {
        val cipher = testCipher()
        journeyStore(folder.root, cipher).write(journeyLeavingIn(40.minutes))
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val alarms = Alarms(
            alarmStore(folder.root, cipher),
            journeyStore(folder.root, cipher),
            tripStore(folder.root, cipher),
            {
                entered.complete(Unit)
                gate.await()
                true
            },
            { now },
        )
        val restoring = async { alarms.restore() }
        entered.await()

        val viewModel = viewModel(alarms)
        val trip = tripByBus()
        viewModel.start(trip)
        assertNull(viewModel.problem.value)

        gate.complete(Unit)
        restoring.await()
        assertEquals(Problem.WouldReplace(trip, Kind.Journey), viewModel.problem.value)
        assertTrue(alarms.current.value is FollowedJourney)
    }

    @Test
    fun `with a permission missing no journey is followed until it is allowed, or once it is too late to leave`() {
        val viewModel = viewModel(alarms())
        missing = setOf(AlarmPermission.ExactAlarms)
        viewModel.start(journey)
        assertEquals(Problem.NotAllowed(journey, missing), viewModel.problem.value)
        assertNull(viewModel.current.value)

        missing = emptySet()
        now += 60.minutes
        viewModel.checkPermissions()
        assertEquals(Problem.TimeToLeavePassed, viewModel.problem.value)
        assertNull(viewModel.current.value)

        viewModel.start(journeyLeavingIn(20.minutes, startedAt = now))
        assertEquals(1, serviceStarts)
    }

    @Test
    fun `after back, a journey fills the screen again when it sounds, and not when the sound stops`() = runTest {
        val alarms = alarms()
        val viewModel = viewModel(alarms)
        viewModel.start(journeyLeavingIn(7.minutes))
        viewModel.leaveScreen()
        assertFalse(viewModel.alarmFillsScreen)
        now += 4.minutes
        alarms.tick()
        assertTrue(viewModel.alarmFillsScreen)

        viewModel.leaveScreen()
        viewModel.silence()
        assertFalse(viewModel.alarmFillsScreen)
    }
}
