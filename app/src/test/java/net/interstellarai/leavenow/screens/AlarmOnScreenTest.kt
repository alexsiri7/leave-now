package net.interstellarai.leavenow.screens

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import net.interstellarai.leavenow.FakeTflSettings
import net.interstellarai.leavenow.MainActivity
import net.interstellarai.leavenow.tfl.london
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.time.LocalDateTime

/** Following a journey whose alarm is far enough ahead that it does not sound during the test. */
class AlarmOnScreenTest : OnScreen() {
    private val systemAlarms
        get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .filter { it.alarmClockInfo != null }

    /** A bus journey that must be left for in 20 minutes, with its alarm 3 minutes before. */
    private fun askForAlarm() {
        val now = LocalDateTime.now(london)
        tell(FakeTflSettings.WAY, FakeTflSettings.way("73", 240, now.plusMinutes(25), now.plusMinutes(55)))
        allowLocation(nearTestStop)
        open()
        goToStop("Other Stop")
        tap("Tell me when to leave")
    }

    private fun assertNoAlarm() {
        assertEquals(0, systemAlarms.size)
        assertFalse(app.alarms.isStored)
        assertFalse("Stop following" in words())
    }

    @Test
    fun `back shows the rest of the app, and every way back shows the alarm`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        askForAlarm()

        leaveAlarmScreen()
        find(SemanticsMatcher("opens alarm") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open the alarm" })
            .performSemanticsAction(SemanticsActions.OnClick)
        find("Stop following")

        // As from its notification, while the rest of the app is in front.
        leaveAlarmScreen()
        activity.onActivity {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, Intent(Intent.ACTION_MAIN))
        }
        find("Stop following")

        // As when the screen turns off and on, for which Android gives the app no new intent.
        leaveAlarmScreen()
        activity.moveToState(Lifecycle.State.CREATED)
        activity.moveToState(Lifecycle.State.RESUMED)
        find("Stop following")
    }

    private fun leaveAlarmScreen() {
        find("Stop following")
        goBack()
        find("Plan again")
        assertFalse("Stop following" in words())
        assertTrue(app.alarms.isStored)
        assertEquals(1, systemAlarms.size)
    }

    @Test
    fun `exact alarms not allowed - the setting is opened, and no alarm is set until they are`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        askForAlarm()
        find("That alarm is not set")
        findPart("Alarms are not allowed")
        assertNoAlarm()

        shadowOf(app).clearNextStartedActivities()
        tap("Open alarm settings")
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, shadowOf(app).nextStartedActivity?.action)
        activity.moveToState(Lifecycle.State.CREATED)
        assertNoAlarm()

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        activity.moveToState(Lifecycle.State.RESUMED)
        find("Stop following")
        assertEquals(1, systemAlarms.size)
    }

    @Test
    fun `notifications not allowed - the setting is opened once Android's prompt is refused, and no alarm is set`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        askForAlarm()
        find("That alarm is not set")
        assertNoAlarm()

        tap("Allow notifications")
        activity.onActivity { it.refuseNotifications() }
        find("Open notification settings")
        shadowOf(app).clearNextStartedActivities()
        tap("Open notification settings")
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(app).nextStartedActivity?.action)
        assertNoAlarm()
    }

    /** Robolectric leaves the prompt open. */
    @Suppress("DEPRECATION")
    private fun MainActivity.refuseNotifications() {
        val prompt = shadowOf(this).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), prompt.requestedPermissions.toList())
        val answer = intArrayOf(PackageManager.PERMISSION_DENIED)
        onRequestPermissionsResult(prompt.requestCode, prompt.requestedPermissions, answer)
    }
}
