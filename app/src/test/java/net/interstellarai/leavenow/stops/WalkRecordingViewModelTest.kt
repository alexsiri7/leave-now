package net.interstellarai.leavenow.stops

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.interstellarai.leavenow.stops.WalkRecordingViewModel.State
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.storage.testSecretKey
import net.interstellarai.leavenow.tfl.TransportMode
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
import java.security.ProviderException
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WalkRecordingViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val secretKey = testSecretKey()
    private var keystoreFails = false
    private val cipher = StorageCipher { if (keystoreFails) throw ProviderException("Keystore failed") else secretKey }
    private var now = BootClockTime(bootCount = 7, sinceBoot = 2.hours)
    private lateinit var database: LeaveNowDatabase
    private val dao get() = database.savedStops()
    private lateinit var viewModel: WalkRecordingViewModel

    private val home = SavedStop("490000129D", "Home", 51.5, -0.1, TransportMode.BUS, 200, 15)
    private val work = SavedStop("940GZZLUCYF", "Work", 51.5, -0.02, TransportMode.TUBE, null, 90)

    @Before
    fun start() {
        Dispatchers.setMain(main)
        database = LeaveNowDatabase.open(ApplicationProvider.getApplicationContext(), testCipher()) { CopyWithoutEncrypting }
        runBlocking {
            dao.save(home)
            dao.save(work)
        }
        startProcess()
    }

    @After
    fun stop() {
        killProcess()
        database.close()
        Dispatchers.resetMain()
        main.close()
    }

    private fun startProcess(savedStops: Flow<List<SavedStop>?> = dao.observeAll()) {
        val file = EncryptedFile("walk_recording", WalkRecording.serializer(), { folder.root }, cipher)
        viewModel = WalkRecordingViewModel(file, dao, savedStops) { now }
    }

    private fun killProcess() = runBlocking { viewModel.viewModelScope.coroutineContext.job.cancelAndJoin() }

    private fun restartProcess(savedStops: Flow<List<SavedStop>?> = dao.observeAll()) {
        killProcess()
        startProcess(savedStops)
    }

    private fun walk(time: Duration) {
        now = now.copy(sinceBoot = now.sinceBoot + time)
    }

    private fun restartPhone() {
        now = BootClockTime(now.bootCount + 1, now.sinceBoot + 1.minutes)
        restartProcess()
    }

    private fun act(action: WalkRecordingViewModel.() -> Unit) =
        runBlocking { withContext(Dispatchers.Main) { viewModel.action() } }

    private inline fun <reified S : State> await(crossinline condition: (S) -> Boolean = { true }): S =
        runBlocking { withTimeout(10_000) { viewModel.state.first { it is S && condition(it) } as S } }

    private fun startTiming(stop: SavedStop = home, walkSeconds: Int? = 200): State.Shown {
        await<State.None>()
        act { start(stop, walkSeconds) }
        return await()
    }

    private fun stopTiming(): State.Shown {
        await<State.Shown>()
        act { stop() }
        return await { it.recording.recordedSeconds != null }
    }

    private fun stored(stop: SavedStop) = runBlocking { dao.find(stop.naptanId) }

    @Test
    fun `screen off - a walk started 4 minutes ago by an earlier process is recorded as 4 minutes`() {
        startTiming()
        restartProcess()
        walk(4.minutes)

        val shown = stopTiming()

        assertEquals(240, shown.recording.recordedSeconds)
        assertEquals(200, shown.currentWalkSeconds)
        assertEquals(home, stored(home))
    }

    @Test
    fun `a stop without an exact walk time is compared with the walk time shown at the start`() {
        startTiming(work, walkSeconds = 310)
        walk(4.minutes)

        assertEquals(310, stopTiming().currentWalkSeconds)
    }

    @Test
    fun `accepting sets only the exact walk time, and ends the recording for later processes too`() {
        startTiming()
        walk(4.minutes)
        stopTiming()
        runBlocking { dao.save(home.copy(name = "Home, southbound")) }

        act { accept() }

        await<State.None>()
        assertEquals(home.copy(name = "Home, southbound", exactWalkSeconds = 240), stored(home))
        restartProcess()
        await<State.None>()
    }

    @Test
    fun `stopped for coffee - discarding a recording that is far too long leaves the stop unchanged`() {
        startTiming()
        walk(50.minutes)
        stopTiming()

        act { discard() }

        await<State.None>()
        assertEquals(home, stored(home))
    }

    @Test
    fun `a recording longer than any exact walk time cannot be accepted`() {
        startTiming()
        walk(3601.seconds)
        val shown = stopTiming()

        act { accept() }
        act { discard() }

        await<State.None>()
        assertFalse(shown.recording.canBeAccepted)
        assertEquals(home, stored(home))
    }

    @Test
    fun `a stopped recording is still offered after the phone restarts`() {
        startTiming()
        walk(4.minutes)
        val shown = stopTiming()

        restartPhone()

        assertEquals(shown, await<State.Shown>())
        act { accept() }
        await<State.None>()
        assertEquals(240, stored(home)?.exactWalkSeconds)
    }

    @Test
    fun `a restart while timing leaves nothing to accept, and another walk can start once it is discarded`() {
        startTiming()
        restartPhone()
        val interrupted = await<State.Shown>()
        assertNull(viewModel.elapsed(interrupted.recording))

        act {
            stop()
            accept()
        }
        assertEquals(interrupted, await<State.Shown>())
        act { discard() }

        startTiming(work)
        assertEquals(home, stored(home))
    }

    @Test
    fun `a second start changes nothing while a recording is running or undecided`() {
        val running = startTiming()
        walk(1.minutes)
        act { start(work, null) }
        restartProcess()
        assertEquals(running, await<State.Shown>())

        val undecided = stopTiming()
        act { start(work, null) }
        restartProcess()
        assertEquals(undecided, await<State.Shown>())
    }

    @Test
    fun `removing the stop drops its recording, and another walk can start`() {
        startTiming()

        runBlocking { dao.remove(home.naptanId) }

        await<State.None>()
        startTiming(work)
    }

    @Test
    fun `a recording is kept and not shown while the saved stops are not loaded`() {
        startTiming()
        val savedStops = MutableStateFlow<List<SavedStop>?>(null)
        restartProcess(savedStops)
        act { start(work, null) }
        assertEquals(State.Loading, viewModel.state.value)

        savedStops.value = listOf(home, work)

        assertEquals(home, await<State.Shown>().stop)
    }

    @Test
    fun `a recording that cannot be read is reported and kept until it is discarded`() {
        val running = startTiming()
        keystoreFails = true
        restartProcess()
        await<State.Unreadable>()
        keystoreFails = false
        act { start(work, null) }
        restartProcess()
        assertEquals(running, await<State.Shown>())

        keystoreFails = true
        restartProcess()
        await<State.Unreadable>()
        act { discard() }
        await<State.None>()
        restartProcess()
        await<State.None>()
    }

    @Test
    fun `a walk is still recorded and can be accepted when storing its end fails`() {
        startTiming()
        walk(4.minutes)
        keystoreFails = true

        assertEquals(240, stopTiming().recording.recordedSeconds)
        act { accept() }

        await<State.None>()
        assertEquals(240, stored(home)?.exactWalkSeconds)
    }

    @Test
    fun `a recording that cannot be stored is reported and not shown as running`() {
        await<State.None>()
        keystoreFails = true

        act { start(home, 200) }

        runBlocking { withTimeout(10_000) { viewModel.notStored.first { it } } }
        assertEquals(State.None, viewModel.state.value)
        assertTrue(folder.root.walk().none { it.isFile })
    }
}
