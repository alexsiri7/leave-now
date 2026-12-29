package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.interstellarai.leavenow.alarm.AlarmViewModel.Active
import net.interstellarai.leavenow.alarm.AlarmViewModel.Problem
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testCipher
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
            viewModel.start(session)
            viewModel.checkPermissions()

            assertEquals(Problem.NotAllowed(session, missing), viewModel.problem.value)
            assertNull(viewModel.current.value)
            assertFalse(alarms.isStored)
            assertEquals(0, serviceStarts)

            missing = emptySet()
            viewModel.checkPermissions()
            assertNull(viewModel.problem.value)
            assertEquals(session, viewModel.current.value)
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
        viewModel.start(session)
        viewModel.dismissProblem()
        missing = emptySet()
        viewModel.checkPermissions()

        assertNull(viewModel.current.value)
    }

    @Test
    fun `a request whose departure went before it was allowed starts nothing, and says so`() {
        val viewModel = viewModel(alarms())
        missing = setOf(AlarmPermission.ExactAlarms)
        viewModel.start(session)
        now += 60.minutes
        missing = emptySet()
        viewModel.checkPermissions()

        assertEquals(Problem.DepartureGone, viewModel.problem.value)
        assertNull(viewModel.current.value)
        assertEquals(0, serviceStarts)
    }

    @Test
    fun `an alarm that cannot be stored is reported and not shown as set`() {
        val viewModel = viewModel(alarms(StorageCipher { throw KeyStoreException() }))
        viewModel.start(session)

        assertEquals(Problem.NotStored(session), viewModel.problem.value)
        assertNull(viewModel.current.value)
        assertEquals(0, serviceStarts)
    }

    private val AlarmViewModel.alarmFillsScreen get() = current.value!!.fillsScreen(left.value)

    @Test
    fun `back leaves the alarm set, and a newer prediction does not bring its screen back, but opening it does`() =
        runTest {
            val alarms = alarms()
            val viewModel = viewModel(alarms)
            viewModel.start(session)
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
        viewModel.start(session)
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
        viewModel.start(session)
        viewModel.leaveScreen()
        viewModel.start(alarmDueIn(8.minutes, startedAt = alarmStart + 1.minutes))

        assertTrue(viewModel.alarmFillsScreen)
    }

    private val journey = journeyLeavingIn(40.minutes)
    private val AlarmViewModel.leaveAt
        get() = when (val alarm = current.value) {
            is AlarmSession -> alarm.leaveAt
            is FollowedJourney -> alarm.leaveAt
            is ActiveTrip, null -> null
        }

    @Test
    fun `following a journey asks before it replaces an alarm or a journey, and only agreeing replaces it`() {
        for ((active, replaced) in listOf(session to Active.Departure, journeyLeavingIn(20.minutes) to Active.Journey)) {
            val viewModel = viewModel(alarms())
            viewModel.start(active)
            val before = viewModel.current.value

            viewModel.start(journey)
            assertEquals(Problem.WouldReplace(journey, replaced), viewModel.problem.value)
            viewModel.dismissProblem()
            viewModel.replace()
            assertEquals(before, viewModel.current.value)

            viewModel.start(journey)
            viewModel.replace()
            assertNull(viewModel.problem.value)
            assertEquals(journey.leaveAt, viewModel.leaveAt)
            viewModel.end()
        }
    }

    @Test
    fun `an alarm for a departure asks before it replaces a journey, and not before it replaces another alarm`() {
        val viewModel = viewModel(alarms())
        viewModel.start(journey)
        viewModel.start(session)
        assertEquals(Problem.WouldReplace(session, Active.Journey), viewModel.problem.value)
        assertEquals(journey.leaveAt, viewModel.leaveAt)

        viewModel.replace()
        assertEquals(session.leaveAt, viewModel.leaveAt)
        viewModel.start(alarmDueIn(8.minutes))
        assertNull(viewModel.problem.value)
        assertEquals(alarmStart + 8.minutes, viewModel.leaveAt)
    }

    @Test
    fun `a trip asks before it replaces a journey, unless it goes on with that one, and anything asks before it replaces a trip`() {
        val viewModel = viewModel(alarms())
        val trip = tripByBus()
        viewModel.start(journey)
        viewModel.start(trip)
        assertEquals(Problem.WouldReplace(trip, Active.Journey), viewModel.problem.value)

        viewModel.dismissProblem()
        viewModel.goOn(trip)
        assertNull(viewModel.problem.value)
        assertEquals(trip, viewModel.current.value)
        for (other in listOf(session, journey, trip)) {
            viewModel.start(other)
            assertEquals(Problem.WouldReplace(other, Active.Trip), viewModel.problem.value)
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
    fun `a journey that has yet to be read is not replaced without asking`() {
        viewModel(alarms()).start(journey)

        val later = viewModel(alarms())
        later.start(session)
        assertEquals(Problem.WouldReplace(session, Active.Journey), later.problem.value)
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
