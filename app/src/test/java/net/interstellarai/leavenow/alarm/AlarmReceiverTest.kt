package net.interstellarai.leavenow.alarm

import android.content.Intent
import android.os.Looper
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testSecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.security.KeyStoreException
import java.util.concurrent.CountDownLatch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

class FlakyReceiverApplication : LeaveNowApplication() {
    val key = testSecretKey()

    @Volatile var cipherAvailable = true

    @Volatile var cipherGate: CountDownLatch? = null

    public override fun alarmCipher() = StorageCipher {
        cipherGate?.await()
        if (cipherAvailable) key else throw KeyStoreException()
    }

    override fun httpEngine() = MockEngine { respondError(HttpStatusCode.ServiceUnavailable) }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TripApplication::class)
class AlarmReceiverTest {
    private val app get() = ApplicationProvider.getApplicationContext<TripApplication>()
    private val directory get() = app.createDeviceProtectedStorageContext().noBackupFilesDir
    private val afterUnlock = listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)

    /** The service that receiving [action] starts, if any. */
    private fun startedBy(action: String): String? {
        AlarmReceiver().onReceive(app, Intent(action))
        return shadowOf(app).nextStartedService?.component?.className
    }

    @Test
    fun `a restart or an update starts the alarm service for a stored journey, also before the unlock`() {
        runBlocking {
            journeyStore(directory, app.alarmCipher()).write(journeyLeavingIn(40.minutes, Clock.System.now()))
        }

        for (action in afterUnlock + Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            assertEquals(action, AlarmService::class.java.name, startedBy(action))
        }
    }

    @Test
    fun `a stored trip waits for the unlock, and then starts the trip service`() {
        runBlocking { tripStore(directory, app.alarmCipher()).write(tripByBus(Clock.System.now())) }

        assertEquals(null, startedBy(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        for (action in afterUnlock) {
            assertEquals(action, TripService::class.java.name, startedBy(action))
        }
    }

    @Test
    fun `with nothing stored, a restart or an update starts no service`() {
        for (action in afterUnlock + Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            assertEquals(action, null, startedBy(action))
        }
    }

    private fun startedAsync(target: LeaveNowApplication = app, trigger: () -> Unit): String? {
        trigger()
        waitUntil { shadowOf(target).peekNextStartedService() != null }
        return shadowOf(target).nextStartedService?.component?.className
    }

    @Test
    fun `with an older trip and a newer journey both stored, a restart, update, check and app opening start the alarm service`() {
        val now = Clock.System.now()
        runBlocking {
            tripStore(directory, app.alarmCipher()).write(tripByBus(now))
            journeyStore(directory, app.alarmCipher()).write(journeyLeavingIn(40.minutes, now + 1.minutes))
        }

        for (action in afterUnlock + Intent.ACTION_LOCKED_BOOT_COMPLETED + ACTION_CHECK_DUE) {
            assertEquals(action, AlarmService::class.java.name, startedAsync { AlarmReceiver().onReceive(app, Intent(action)) })
        }
        assertEquals(AlarmService::class.java.name, startedAsync { resumeStored(app) })
    }

    @Test
    fun `with an older journey and a newer trip both stored, a restart waits for the unlock and then starts the trip service`() {
        val now = Clock.System.now()
        runBlocking {
            journeyStore(directory, app.alarmCipher()).write(journeyLeavingIn(40.minutes, now))
            tripStore(directory, app.alarmCipher()).write(tripByBus(now + 1.minutes))
        }

        // Locked boot runs first and must queue no service before unlock starts TripService.
        AlarmReceiver().onReceive(app, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        for (action in afterUnlock) {
            assertEquals(action, TripService::class.java.name, startedAsync { AlarmReceiver().onReceive(app, Intent(action)) })
        }
        assertEquals(TripService::class.java.name, startedAsync { resumeStored(app) })
    }

    @Test
    fun `when both files exist and cannot be read yet, locked boot starts the alarm service so it can retry`() {
        directory.resolve("trip").writeText("not a trip at all")
        directory.resolve("followed_journey").writeText("not a journey at all")

        assertEquals(AlarmService::class.java.name, startedAsync { AlarmReceiver().onReceive(app, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED)) })
    }

    @Test
    @Config(application = FlakyReceiverApplication::class)
    fun `when both files exist, the broadcast is held with goAsync until the service has been started`() {
        val flakyApp = ApplicationProvider.getApplicationContext<FlakyReceiverApplication>()
        val dir = flakyApp.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { flakyApp.key }
        val now = Clock.System.now()
        runBlocking {
            tripStore(dir, fileCipher).write(tripByBus(now))
            journeyStore(dir, fileCipher).write(journeyLeavingIn(40.minutes, now + 1.minutes))
        }
        val gate = CountDownLatch(1)
        flakyApp.cipherGate = gate
        @Suppress("DEPRECATION")
        val receiver = shadowOf(flakyApp).getReceiversForIntent(Intent(Intent.ACTION_BOOT_COMPLETED))
            .filterIsInstance<AlarmReceiver>()
            .single()

        flakyApp.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(receiver).wentAsync())
        val pending = shadowOf(shadowOf(receiver).originalPendingResult)
        assertFalse(pending.future.isDone)
        assertNull(shadowOf(flakyApp).peekNextStartedService())

        gate.countDown()
        waitUntil { pending.future.isDone }
        assertEquals(AlarmService::class.java.name, shadowOf(flakyApp).nextStartedService?.component?.className)
    }

    @Test
    @Config(application = FlakyReceiverApplication::class)
    fun `when both files cannot be read yet, a newer trip starts TripService once readable if unlocked`() {
        val flakyApp = ApplicationProvider.getApplicationContext<FlakyReceiverApplication>()
        val dir = flakyApp.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { flakyApp.key }
        val now = Clock.System.now()
        runBlocking {
            journeyStore(dir, fileCipher).write(journeyLeavingIn(40.minutes, now))
            tripStore(dir, fileCipher).write(tripByBus(now + 1.minutes))
        }
        flakyApp.cipherAvailable = false

        assertEquals(
            AlarmService::class.java.name,
            startedAsync(flakyApp) { AlarmReceiver().onReceive(flakyApp, Intent(Intent.ACTION_BOOT_COMPLETED)) },
        )
        val service = Robolectric.buildService(AlarmService::class.java, Intent()).create().startCommand(0, 1)
        flakyApp.cipherAvailable = true
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertEquals(TripService::class.java.name, shadowOf(flakyApp).nextStartedService?.component?.className)
        service.destroy()
    }

    @Test
    @Config(application = FlakyReceiverApplication::class)
    fun `when both files cannot be read at locked boot, a newer trip still waits for unlock before starting TripService`() {
        val flakyApp = ApplicationProvider.getApplicationContext<FlakyReceiverApplication>()
        val dir = flakyApp.createDeviceProtectedStorageContext().noBackupFilesDir
        val fileCipher = StorageCipher { flakyApp.key }
        val now = Clock.System.now()
        runBlocking {
            journeyStore(dir, fileCipher).write(journeyLeavingIn(40.minutes, now))
            tripStore(dir, fileCipher).write(tripByBus(now + 1.minutes))
        }
        val user = shadowOf(flakyApp.getSystemService(UserManager::class.java))
        user.setUserUnlocked(false)
        flakyApp.cipherAvailable = false

        assertEquals(
            AlarmService::class.java.name,
            startedAsync(flakyApp) { AlarmReceiver().onReceive(flakyApp, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED)) },
        )
        val service = Robolectric.buildService(AlarmService::class.java, Intent()).create().startCommand(0, 1)
        flakyApp.cipherAvailable = true
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertNull(shadowOf(flakyApp).peekNextStartedService())
        service.destroy()

        user.setUserUnlocked(true)
        assertEquals(
            TripService::class.java.name,
            startedAsync(flakyApp) { AlarmReceiver().onReceive(flakyApp, Intent(Intent.ACTION_BOOT_COMPLETED)) },
        )
    }
}
