package net.interstellarai.leavenow.stops

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testSecretKey
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.ProviderException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EncryptedDatabaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val plainFile = context.getDatabasePath("leave-now.db")
    private val encryptedFile = context.getDatabasePath("leave-now-encrypted.db")
    private val home = SavedStop("a", "Home", 51.5, -0.1, TransportMode.BUS, 200, 0)

    private val secretKey = testSecretKey()
    private var keystoreFails = false
    private val cipher = StorageCipher { if (keystoreFails) throw ProviderException("Keystore failed") else secretKey }

    @Test
    fun `stops of an earlier version are moved out of the plain database`() {
        saveInPlainDatabase(home)

        assertEquals(listOf(home), storedStops())

        assertFalse(plainFile.exists())
        assertEquals(listOf(home), storedStops())
    }

    @Test
    fun `a conversion that was interrupted is started again`() {
        saveInPlainDatabase(home)
        context.getDatabasePath("leave-now-encrypted.db.new").writeText("half a copy")

        assertEquals(listOf(home), storedStops())

        assertFalse(plainFile.exists())
    }

    @Test
    fun `the plain database stays in use until the phone can encrypt it`() {
        saveInPlainDatabase(home)
        val work = home.copy(naptanId = "b", name = "Work")

        keystoreFails = true
        withDatabase { it.save(work) }
        assertEquals(listOf(home, work), storedStops())
        assertTrue(plainFile.exists())

        keystoreFails = false
        assertEquals(listOf(home, work), storedStops())
        assertFalse(plainFile.exists())
    }

    @Test
    fun `stops that cannot be unlocked are back once the phone can unlock them`() {
        withDatabase { it.save(home) }

        keystoreFails = true
        assertThrows(DatabaseLockedException::class.java) { storedStops() }

        keystoreFails = false
        assertEquals(listOf(home), storedStops())
    }

    @Test
    fun `a new install that cannot encrypt stores nothing`() {
        keystoreFails = true

        assertThrows(DatabaseLockedException::class.java) { withDatabase { it.save(home) } }

        assertFalse(plainFile.exists())
        assertFalse(encryptedFile.exists())
    }

    private fun storedStops() = withDatabase { it.observeAll().first() }

    private fun <T> withDatabase(use: suspend (SavedStopDao) -> T): T =
        LeaveNowDatabase.open(context, cipher) { CopyWithoutEncrypting }.useStops(use)

    private fun saveInPlainDatabase(stop: SavedStop) =
        Room.databaseBuilder(context, LeaveNowDatabase::class.java, plainFile.name).build().useStops { it.save(stop) }

    private fun <T> LeaveNowDatabase.useStops(use: suspend (SavedStopDao) -> T): T = try {
        runBlocking { use(savedStops()) }
    } finally {
        close()
    }
}
