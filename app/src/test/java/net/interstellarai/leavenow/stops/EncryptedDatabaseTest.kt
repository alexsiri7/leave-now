package net.interstellarai.leavenow.stops

import android.app.Application
import android.content.Context
import android.database.SQLException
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
import java.io.File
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
    private var encryption: DatabaseEncryption = CopyWithoutEncrypting

    @Test
    fun `stops of an earlier version are moved out of the plain database`() {
        saveInPlainDatabase(home)

        assertEquals(listOf(home), storedStops())

        assertFalse(plainFile.exists())
        assertTrue(encryptedFile.exists())
        assertEquals(listOf(home), storedStops())
    }

    @Test
    fun `a conversion that was interrupted is started again`() {
        saveInPlainDatabase(home)
        val copy = context.getDatabasePath("leave-now-encrypted.db.new").apply { writeText("half a copy") }

        assertEquals(listOf(home), storedStops())

        assertFalse(plainFile.exists())
        assertFalse(copy.exists())
    }

    @Test
    fun `a copy that fails halfway leaves the plain database in use until one succeeds`() {
        saveInPlainDatabase(home)

        encryption = object : DatabaseEncryption by CopyWithoutEncrypting {
            override fun copyEncrypted(plain: File, encrypted: File, key: ByteArray) {
                encrypted.writeText("half a copy")
                throw SQLException("Disk full")
            }
        }
        assertEquals(listOf(home), storedStops())
        assertFalse(encryptedFile.exists())

        encryption = CopyWithoutEncrypting
        assertEquals(listOf(home), storedStops())
        assertFalse(plainFile.exists())
    }

    @Test
    fun `the plain database stays in use until its key can be stored`() {
        saveInPlainDatabase(home)
        val keyFile = File(context.noBackupFilesDir, "leave-now.key")

        // A file cannot be renamed over a directory that is not empty.
        File(keyFile, "obstacle").mkdirs()
        assertEquals(listOf(home), storedStops())
        assertTrue(plainFile.exists())
        assertFalse(encryptedFile.exists())

        keyFile.deleteRecursively()
        assertEquals(listOf(home), storedStops())
        assertFalse(plainFile.exists())
        assertEquals(listOf(home), storedStops())
    }

    @Test
    fun `a plain database left behind by an interrupted deletion does not replace the encrypted one`() {
        val work = home.copy(naptanId = "b", name = "Work")
        withDatabase { it.save(work) }
        saveInPlainDatabase(home)

        assertEquals(listOf(work), storedStops())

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
    fun `a place is saved only once the database is encrypted`() {
        saveInPlainDatabase(home)
        val work = home.copy(naptanId = "b", name = "Work")
        val gym = SavedPlace("1", "Gym", "56 MOCK LANE", 51.4613, -0.1157)
        fun saveGym() = openDatabase().use { it.placesAfterSaving(gym) }

        keystoreFails = true
        assertEquals(SaveResult.NotEncrypted to emptyList<SavedPlace>(), saveGym())
        withDatabase { it.save(work) }

        keystoreFails = false
        assertEquals(SaveResult.Saved to listOf(gym), saveGym())
        assertEquals(listOf(home, work), storedStops())
    }

    private suspend fun LeaveNowDatabase.placesAfterSaving(place: SavedPlace) =
        SavedPlaces(savedPlaces(), ::isEncrypted).save(place) to savedPlaces().all()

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
        openDatabase().use { use(it.savedStops()) }

    private fun openDatabase() = LeaveNowDatabase.open(context, cipher) { encryption }

    private fun saveInPlainDatabase(stop: SavedStop) =
        Room.databaseBuilder(context, LeaveNowDatabase::class.java, plainFile.name).build()
            .use { it.savedStops().save(stop) }

    private fun <T> LeaveNowDatabase.use(use: suspend (LeaveNowDatabase) -> T): T = try {
        runBlocking { use(this@use) }
    } finally {
        close()
    }
}
