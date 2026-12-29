package net.interstellarai.leavenow.settings

import android.Manifest
import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.ui.ShownTexts
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    /** "Reading the explanation" of `openspec/specs/on-device-data/spec.md`. */
    @Test
    fun `the explanation of location says when TfL gets the position`() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val texts = shownSettings()
        val sentence = texts.flatMap { it.split(". ") }.single { it.startsWith("TfL gets") }
        for (use in listOf("a journey from or to where you are", "again while you follow such a journey")) {
            assertTrue("$use in $sentence", use in sentence)
        }
        val trip = texts.flatMap { it.split(". ") }.single { "during a trip" in it }
        assertTrue(trip, "with the screen off" in trip && "until the trip ends" in trip)
    }

    @Test
    @Config(qualifiers = "de-rDE-w360dp-h800dp-xhdpi")
    fun `the speeds that are accepted have the decimal sign of the phone's language`() {
        val texts = shownSettings { it.copy(metresPerSecond = it.metresPerSecond.mapValues { "" }, showErrors = true) }

        assertTrue("$texts", "Enter a speed from 0,5 to 3,0 m/s." in texts)
    }

    private fun shownSettings(change: (SettingsForm) -> SettingsForm = { it }): Set<String> {
        val store = PreferenceDataStoreFactory.create { folder.root.resolve("settings.preferences_pb") }
        val settings = SettingsViewModel(SettingsStore(store, testCipher()))
        val form = SettingsForm(
            Settings(PaceProfile.entries.associateWith { it.defaultMetresPerSecond }, PaceProfile.Normal, 60, tflKey = null),
        )
        return shown { SettingsScreen(change(form), settings) }.keys
    }
}
