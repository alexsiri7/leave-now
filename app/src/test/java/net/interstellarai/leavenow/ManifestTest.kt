package net.interstellarai.leavenow

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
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
}
