package net.interstellarai.leavenow.update

import android.app.Activity
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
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
    private val update = AppUpdate(play)

    private fun check(mayAsk: Boolean = true) {
        update.check(activity, mayAsk)
        settle()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `nothing is offered while Play has no newer version`() {
        check()

        assertFalse(play.isConfirmationDialogVisible)
        assertFalse(update.isReady.value)
    }

    @Test
    fun `a newer version is offered, downloaded and then installed when the user says so`() {
        play.setUpdateAvailable(2)
        check()
        assertTrue(play.isConfirmationDialogVisible)

        play.userAcceptsUpdate()
        play.downloadStarts()
        settle()
        assertFalse(update.isReady.value)

        play.downloadCompletes()
        settle()
        assertTrue(update.isReady.value)
        assertFalse(play.isInstallSplashScreenVisible)

        update.install()
        settle()
        assertTrue(play.isInstallSplashScreenVisible)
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
    fun `nothing is asked while an alarm is set, and the question comes once it is over`() {
        play.setUpdateAvailable(2)
        check(mayAsk = false)
        assertFalse(play.isConfirmationDialogVisible)

        check()

        assertTrue(play.isConfirmationDialogVisible)
    }

    @Test
    fun `a version downloaded by an earlier process is ready to install`() {
        play.setUpdateAvailable(2)
        check()
        play.userAcceptsUpdate()
        play.downloadStarts()
        play.downloadCompletes()

        val later = AppUpdate(play)
        later.check(activity, mayAsk = true)
        settle()

        assertTrue(later.isReady.value)
    }
}
