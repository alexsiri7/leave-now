package net.interstellarai.leavenow

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManifestTest {
    /** Reads the merged manifest, so a permission that a library adds counts too. */
    @Test
    fun `background location is never declared`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val declared = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()

        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in declared)
        assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in declared)
    }

    @Test
    fun `opening the app from a notification returns to the screen it was on`() {
        val activity = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .resolveActivityInfo(ApplicationProvider.getApplicationContext<Application>().packageManager, 0)

        // Otherwise Android opens a second copy, because the launcher's intent differs from the notification's.
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, activity.launchMode)
    }

    @Test
    fun `Android offers the app for a location in another app or a browser, and for selected text`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val location = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=10+Downing+Street"))
        for (intent in listOf(
            location,
            Intent(location).addCategory(Intent.CATEGORY_BROWSABLE),
            Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"),
        )) {
            val offered = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            assertEquals("$intent", listOf(MainActivity::class.java.name), offered.map { it.activityInfo.name })
        }
    }
}
