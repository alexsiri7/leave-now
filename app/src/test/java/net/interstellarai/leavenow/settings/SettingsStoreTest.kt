package net.interstellarai.leavenow.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create { folder.root.resolve("settings.preferences_pb") }
    }

    @Test
    fun `a fresh install has normal active at 1,45 with a 60 second buffer and no key`() = runTest {
        val settings = SettingsStore(dataStore).settings.first()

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
        assertEquals(expected, SettingsStore(dataStore).settings.first())
    }

    @Test
    fun `a stored speed or buffer out of range reads as its default and the rest is kept`() = runTest {
        dataStore.edit {
            it[doublePreferencesKey("pace_normal_metres_per_second")] = 0.0
            it[doublePreferencesKey("pace_brisk_metres_per_second")] = -1.0
            it[doublePreferencesKey("pace_leisurely_metres_per_second")] = 1.1
            it[intPreferencesKey("buffer_seconds")] = -1
        }

        val settings = SettingsStore(dataStore).settings.first()

        assertEquals(
            mapOf(PaceProfile.Normal to 1.45, PaceProfile.Brisk to 1.75, PaceProfile.Leisurely to 1.1),
            settings.metresPerSecond,
        )
        assertEquals(60, settings.bufferSeconds)
    }

    @Test
    fun `printing settings does not reveal the key`() = runTest {
        val settings = SettingsStore(dataStore).settings.first().copy(tflKey = TflKey("example"))

        assertFalse("example" in settings.toString())
    }
}
