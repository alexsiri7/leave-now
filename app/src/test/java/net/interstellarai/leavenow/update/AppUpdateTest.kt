package net.interstellarai.leavenow.update

import android.app.Activity
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppUpdateTest {
    private val play = FakeAppUpdateManager(ApplicationProvider.getApplicationContext())
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val alarmIsSet = MutableStateFlow(false)
    private val update = AppUpdate(play, alarmIsSet)

    private fun check() {
        update.check(activity)
        settle()
    }

    private fun AppUpdate.isReadyNow() = runBlocking { isReady.first() }

    private fun download() {
        play.userAcceptsUpdate()
        play.downloadStarts()
        play.downloadCompletes()
        settle()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `nothing is offered while Play has no newer version`() {
        check()

        assertFalse(play.isConfirmationDialogVisible)
        assertFalse(update.isReadyNow())
    }

    @Test
    fun `a newer version is offered, downloaded and then installed when the user says so`() {
        play.setUpdateAvailable(2)
        check()
        assertTrue(play.isConfirmationDialogVisible)

        play.userAcceptsUpdate()
        play.downloadStarts()
        settle()
        assertFalse(update.isReadyNow())

        play.downloadCompletes()
        settle()
        assertTrue(update.isReadyNow())
        assertFalse(play.isInstallSplashScreenVisible)

        update.install()
        settle()
        assertTrue(play.isInstallSplashScreenVisible)
        assertTrue(update.isReadyNow())
    }

    @Test
    fun `a version that failed to install is no longer ready`() {
        play.setUpdateAvailable(2)
        check()
        download()
        update.install()
        settle()

        play.installFails()
        settle()

        assertFalse(update.isReadyNow())
    }

    @Test
    fun `a refused version is not offered again by the same process`() {
        play.setUpdateAvailable(2)
        check()
        play.userRejectsUpdate()
        settle()

        check()

        assertFalse(play.isConfirmationDialogVisible)
    }

    @Test
    fun `finding no newer version does not use up the question`() {
        check()
        play.setUpdateAvailable(2)

        check()

        assertTrue(play.isConfirmationDialogVisible)
    }

    @Test
    fun `nothing is asked while an alarm is set, and the question comes once it is over`() {
        play.setUpdateAvailable(2)
        alarmIsSet.value = true
        check()
        assertFalse(play.isConfirmationDialogVisible)

        alarmIsSet.value = false
        check()

        assertTrue(play.isConfirmationDialogVisible)
    }

    @Test
    fun `an alarm set while Play is answering holds the question back`() {
        play.setUpdateAvailable(2)
        update.check(activity)
        alarmIsSet.value = true
        settle()

        assertFalse(play.isConfirmationDialogVisible)
    }

    @Test
    fun `a downloaded version cannot be installed while an alarm is set`() {
        play.setUpdateAvailable(2)
        check()
        download()
        assertTrue(update.isReadyNow())

        alarmIsSet.value = true
        assertFalse(update.isReadyNow())
        update.install()
        settle()
        assertFalse(play.isInstallSplashScreenVisible)

        alarmIsSet.value = false
        assertTrue(update.isReadyNow())
    }

    @Test
    fun `a version downloaded by an earlier process is ready to install`() {
        play.setUpdateAvailable(2)
        check()
        play.userAcceptsUpdate()
        play.downloadStarts()
        play.downloadCompletes()

        val later = AppUpdate(play, alarmIsSet)
        later.check(activity)
        settle()

        assertTrue(later.isReadyNow())
    }
}
