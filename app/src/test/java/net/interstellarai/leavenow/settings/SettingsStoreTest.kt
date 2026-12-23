package net.interstellarai.leavenow.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.storage.testSecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.ProviderException

class SettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create { folder.root.resolve("settings.preferences_pb") }
    }

    @Test
    fun `a fresh install has normal active at 1,45 with a 60 second buffer and no key`() = runTest {
        val settings = SettingsStore(dataStore, testCipher()).settings.first()

        assertEquals(PaceProfile.Normal, settings.activeProfile)
        assertEquals(1.45, settings.activeMetresPerSecond, 0.0)
        assertEquals(1.75, settings.metresPerSecond.getValue(PaceProfile.Brisk), 0.0)
        assertEquals(1.15, settings.metresPerSecond.getValue(PaceProfile.Leisurely), 0.0)
        assertEquals(60, settings.bufferSeconds)
        assertNull(settings.tflKey)
    }

    @Test
    fun `settings stored by an installed version are read after an update`() = runTest {
        dataStore.edit {
            it[doublePreferencesKey("pace_normal_metres_per_second")] = 1.5
            it[doublePreferencesKey("pace_brisk_metres_per_second")] = 1.8
            it[doublePreferencesKey("pace_leisurely_metres_per_second")] = 1.1
            it[stringPreferencesKey("active_pace")] = "leisurely"
            it[intPreferencesKey("buffer_seconds")] = 90
            it[stringPreferencesKey("tfl_key")] = "example"
        }

        val expected = Settings(
            mapOf(PaceProfile.Normal to 1.5, PaceProfile.Brisk to 1.8, PaceProfile.Leisurely to 1.1),
            PaceProfile.Leisurely,
            bufferSeconds = 90,
            TflKey("example"),
        )
        assertEquals(expected, SettingsStore(dataStore, testCipher()).settings.first())
    }

    @Test
    fun `a stored speed or buffer out of range reads as its default and the rest is kept`() = runTest {
        dataStore.edit {
            it[doublePreferencesKey("pace_normal_metres_per_second")] = 0.0
            it[doublePreferencesKey("pace_brisk_metres_per_second")] = -1.0
            it[doublePreferencesKey("pace_leisurely_metres_per_second")] = 1.1
            it[intPreferencesKey("buffer_seconds")] = -1
        }

        val settings = SettingsStore(dataStore, testCipher()).settings.first()

        assertEquals(
            mapOf(PaceProfile.Normal to 1.45, PaceProfile.Brisk to 1.75, PaceProfile.Leisurely to 1.1),
            settings.metresPerSecond,
        )
        assertEquals(60, settings.bufferSeconds)
    }

    @Test
    fun `printing settings does not reveal the key`() = runTest {
        val settings = SettingsStore(dataStore, testCipher()).settings.first().copy(tflKey = TflKey("example"))

        assertFalse("example" in settings.toString())
    }

    @Test
    fun `a saved key is not in the file as plain text`() = runTest {
        val store = SettingsStore(dataStore, testCipher())
        store.save(store.settings.first().copy(tflKey = TflKey("example")), keyChanged = true)

        assertEquals(TflKey("example"), store.settings.first().tflKey)
        assertFalse("example" in file.readText(Charsets.ISO_8859_1))
    }

    @Test
    fun `a plain-text key from an earlier version is encrypted once the phone can`() = runTest {
        val secretKey = testSecretKey()
        withReopened { it.edit { stored -> stored[stringPreferencesKey("tfl_key")] = "example" } }
        assertTrue("example" in file.readText(Charsets.ISO_8859_1))

        val failing = StorageCipher { throw ProviderException("Keystore failed") }
        withReopened(EncryptStoredTflKey(failing)) {
            assertEquals(TflKey("example"), SettingsStore(it, failing).settings.first().tflKey)
        }

        val working = StorageCipher { secretKey }
        withReopened(EncryptStoredTflKey(working)) {
            assertEquals(TflKey("example"), SettingsStore(it, working).settings.first().tflKey)
        }
        assertFalse("example" in file.readText(Charsets.ISO_8859_1))
    }

    @Test
    fun `replacing or removing a key that was never encrypted leaves no plain text`() = runTest {
        val store = SettingsStore(dataStore, testCipher())
        listOf(TflKey("replacement"), null).forEach { newKey ->
            dataStore.edit { it[stringPreferencesKey("tfl_key")] = "example" }

            store.save(store.settings.first().copy(tflKey = newKey), keyChanged = true)

            assertEquals(newKey, store.settings.first().tflKey)
            assertFalse("example" in file.readText(Charsets.ISO_8859_1))
        }
    }

    @Test
    fun `a key that can no longer be decrypted reads as none and the rest is kept`() = runTest {
        val store = SettingsStore(dataStore, testCipher())
        store.save(store.settings.first().copy(bufferSeconds = 90, tflKey = TflKey("example")), keyChanged = true)

        val settings = SettingsStore(dataStore, testCipher()).settings.first()

        assertNull(settings.tflKey)
        assertEquals(90, settings.bufferSeconds)
    }

    private val file get() = folder.root.resolve("settings.preferences_pb")

    /** DataStore migrates only when it opens the file, and allows one open store per file. */
    private suspend fun withReopened(
        vararg migrations: DataMigration<Preferences>,
        use: suspend (DataStore<Preferences>) -> Unit,
    ) {
        val storage = Job()
        use(
            PreferenceDataStoreFactory.create(
                migrations = migrations.toList(),
                scope = CoroutineScope(Dispatchers.IO + storage),
            ) { file },
        )
        storage.cancelAndJoin()
    }
}
