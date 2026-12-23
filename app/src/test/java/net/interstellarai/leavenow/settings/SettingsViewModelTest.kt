package net.interstellarai.leavenow.settings

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testSecretKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.ProviderException

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val secretKey = testSecretKey()
    private var keystoreFailure: Exception? = null
    private lateinit var storage: Job
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var store: SettingsStore
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun start() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        launchApp()
    }

    @After
    fun stop() {
        quitApp()
        Dispatchers.resetMain()
    }

    private fun launchApp() {
        storage = Job()
        dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + storage)) {
            folder.root.resolve("settings.preferences_pb")
        }
        store = SettingsStore(dataStore, StorageCipher { keystoreFailure?.let { throw it } ?: secretKey })
        viewModel = SettingsViewModel(store)
    }

    private fun quitApp() = runBlocking {
        viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()
        storage.cancelAndJoin()
    }

    private fun restart() {
        quitApp()
        launchApp()
    }

    private fun open(): SettingsForm {
        viewModel.open()
        return runBlocking { withTimeout(5_000) { viewModel.form.first { it != null }!! } }
    }

    private fun save() {
        viewModel.save()
        // The form closes before the key is cleared, on a storage thread here, so wait for the whole save.
        runBlocking { withTimeout(5_000) { viewModel.viewModelScope.coroutineContext.job.children.toList().joinAll() } }
        assertNull(viewModel.form.value)
    }

    private fun stored() = runBlocking { store.settings.first() }

    @Test
    fun `changed settings are kept after a restart`() {
        open()
        viewModel.activate(PaceProfile.Brisk)
        viewModel.changeSpeed(PaceProfile.Leisurely, "1.05")
        viewModel.changeBuffer("120")
        viewModel.key.setTextAndPlaceCursorAtEnd("example")
        save()
        restart()

        assertEquals(1.75, stored().activeMetresPerSecond, 0.0)
        assertEquals(1.05, stored().metresPerSecond.getValue(PaceProfile.Leisurely), 0.0)
        assertEquals(120, stored().bufferSeconds)
        assertEquals(TflKey("example"), stored().tflKey)

        val form = open()
        assertEquals(PaceProfile.Brisk, form.activeProfile)
        assertEquals("1.05", form.metresPerSecond.getValue(PaceProfile.Leisurely))
        assertEquals("120", form.bufferSeconds)
        assertEquals("example", viewModel.key.text.toString())
    }

    @Test
    fun `emptying the key removes it`() {
        open()
        viewModel.key.setTextAndPlaceCursorAtEnd("example")
        save()
        open()
        viewModel.key.setTextAndPlaceCursorAtEnd("")
        save()

        assertNull(stored().tflKey)
    }

    @Test
    fun `an invalid field keeps settings open and stores nothing`() {
        open()
        viewModel.activate(PaceProfile.Brisk)
        viewModel.changeSpeed(PaceProfile.Normal, "145")
        viewModel.save()

        assertNotNull(viewModel.form.value)
        assertTrue(viewModel.form.value!!.showErrors)
        assertEquals(PaceProfile.Normal, stored().activeProfile)
    }

    @Test
    fun `going back discards the changes`() {
        open()
        viewModel.changeBuffer("120")
        viewModel.key.setTextAndPlaceCursorAtEnd("example")
        viewModel.back()

        assertEquals("60", open().bufferSeconds)
        assertEquals("", viewModel.key.text.toString())
    }

    @Test
    fun `a key that cannot be encrypted keeps settings open and stores nothing`() {
        keystoreFailure = ProviderException("Keystore failed")
        open()
        viewModel.changeBuffer("120")
        viewModel.key.setTextAndPlaceCursorAtEnd("example")
        viewModel.save()
        runBlocking { withTimeout(5_000) { viewModel.form.first { it!!.keyNotStored } } }

        assertEquals("example", viewModel.key.text.toString())
        assertEquals(60, stored().bufferSeconds)

        viewModel.key.setTextAndPlaceCursorAtEnd("")
        save()
        assertEquals(120, stored().bufferSeconds)
    }

    @Test
    fun `saving another setting keeps a key that could not be read when settings opened`() {
        open()
        viewModel.key.setTextAndPlaceCursorAtEnd("example")
        save()

        keystoreFailure = ProviderException("Keystore failed")
        open()
        assertEquals("", viewModel.key.text.toString())
        keystoreFailure = null
        viewModel.changeBuffer("120")
        save()

        assertEquals(120, stored().bufferSeconds)
        assertEquals(TflKey("example"), stored().tflKey)
    }

    @Test
    fun `another setting can be saved while the phone cannot encrypt a key from an earlier version`() {
        runBlocking { dataStore.edit { it[stringPreferencesKey("tfl_key")] = "example" } }
        keystoreFailure = ProviderException("Keystore failed")
        open()
        viewModel.changeBuffer("120")
        save()

        assertEquals(120, stored().bufferSeconds)
        assertEquals(TflKey("example"), stored().tflKey)
    }
}
