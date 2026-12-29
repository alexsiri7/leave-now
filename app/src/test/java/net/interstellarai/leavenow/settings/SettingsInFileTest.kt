package net.interstellarai.leavenow.settings

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.storage.FileInMemory
import net.interstellarai.leavenow.storage.StorageCipherException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsInFileTest {
    private val file = FileInMemory()
    private val changed = Settings(
        metresPerSecond = mapOf(PaceProfile.Normal to 1.4, PaceProfile.Brisk to 1.8, PaceProfile.Leisurely to 1.1),
        activeProfile = PaceProfile.Brisk,
        bufferSeconds = 90,
        tflKey = TflKey("example"),
    )
    private val defaults = Settings(
        PaceProfile.entries.associateWith { it.defaultMetresPerSecond }, PaceProfile.Normal, DEFAULT_BUFFER_SECONDS, null,
    )

    private fun read() = runBlocking { SettingsInFile(file).settings.first() }

    @Test
    fun `settings are the defaults until they are saved, and then there when the app opens again`() {
        assertEquals(defaults, read())

        runBlocking { SettingsInFile(file).save(changed, keyChanged = true) }

        assertEquals(changed, read())
    }

    @Test
    fun `a key that was not changed stays, also when it could not be read before`() = runBlocking {
        SettingsInFile(file).save(changed, keyChanged = true)
        file.isBroken = true
        val settings = SettingsInFile(file)
        assertEquals(defaults, settings.settings.first())
        val refused = assertThrows(StorageCipherException::class.java) {
            runBlocking { settings.save(defaults, keyChanged = false) }
        }
        assertEquals(false, "example" in refused.stackTraceToString())

        file.isBroken = false
        settings.save(defaults, keyChanged = false)

        assertEquals(defaults.copy(tflKey = changed.tflKey), read())
        settings.save(defaults, keyChanged = true)
        assertEquals(defaults, read())
    }

    @Test
    fun `settings that cannot be written are not taken for saved`() = runBlocking {
        val settings = SettingsInFile(file)
        file.isBroken = true

        assertThrows(StorageCipherException::class.java) { runBlocking { settings.save(changed, keyChanged = true) } }

        file.isBroken = false
        assertEquals(defaults, settings.settings.first())
    }

    @Test
    fun `values that the app does not accept are the defaults`() {
        file.content = """{"metresPerSecond":{"normal":14.5,"other":1.0},"activePace":"none","bufferSeconds":-1,"new":1}"""

        assertEquals(defaults, read())
    }
}
