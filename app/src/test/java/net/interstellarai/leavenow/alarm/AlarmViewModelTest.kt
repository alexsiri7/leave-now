package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
        Alarms(alarmStore(folder.root, cipher), { true }, { now })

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
            assertNull(viewModel.session.value)
            assertFalse(alarms.isStored)
            assertEquals(0, serviceStarts)

            missing = emptySet()
            viewModel.checkPermissions()
            assertNull(viewModel.problem.value)
            assertEquals(session, viewModel.session.value)
            assertEquals(1, serviceStarts)
            viewModel.end()
        }
    }

    @Test
    fun `a dismissed request does not start later`() {
        val viewModel = viewModel(alarms())
        missing = setOf(AlarmPermission.ExactAlarms)
        viewModel.start(session)
        viewModel.dismissProblem()
        missing = emptySet()
        viewModel.checkPermissions()

        assertNull(viewModel.session.value)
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
        assertNull(viewModel.session.value)
        assertEquals(0, serviceStarts)
    }

    @Test
    fun `an alarm that cannot be stored is reported and not shown as set`() {
        val viewModel = viewModel(alarms(StorageCipher { throw KeyStoreException() }))
        viewModel.start(session)

        assertEquals(Problem.NotStored, viewModel.problem.value)
        assertNull(viewModel.session.value)
        assertEquals(0, serviceStarts)
    }

    private val AlarmViewModel.alarmFillsScreen get() = session.value!!.fillsScreen(left.value)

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
}
