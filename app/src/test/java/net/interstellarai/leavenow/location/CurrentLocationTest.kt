package net.interstellarai.leavenow.location

import android.Manifest
import android.app.Application
import android.location.Location
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Status
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Proxy
import com.google.android.gms.location.LocationResult as LocationUpdate

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CurrentLocationTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val fix = Location("test").apply {
        latitude = 51.5
        longitude = -0.1
    }
    private var readings = 0

    private suspend fun read(answer: Task<Location?>): LocationResult {
        val type = FusedLocationProviderClient::class.java
        val client = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            check(method.name == "getCurrentLocation") { "Unexpected call to ${method.name}" }
            readings++
            answer
        }
        return CurrentLocation(application, client as FusedLocationProviderClient).read()
    }

    @Test
    fun `without permission nothing is read`() = runTest {
        assertEquals(LocationResult.Refused, read(Tasks.forResult(fix)))
        assertEquals(0, readings)
    }

    @Test
    fun `approximate location alone counts as refused`() = runTest {
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)

        assertEquals(LocationResult.Refused, read(Tasks.forResult(fix)))
        assertEquals(0, readings)
    }

    @Test
    fun `precise location gives one reading`() = runTest {
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        assertEquals(LocationResult.Found(Coordinates(51.5, -0.1)), read(Tasks.forResult(fix)))
        assertEquals(1, readings)
    }

    @Test
    fun `the updates for a trip leave out what is too far out to tell a step, and stop with the trip`() = runTest {
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val type = FusedLocationProviderClient::class.java
        var callback: LocationCallback? = null
        val client = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments ->
            callback = if (method.name == "requestLocationUpdates") arguments[1] as LocationCallback else null
            Tasks.forResult<Void>(null)
        }
        val fixes = mutableListOf<Fix>()
        val updates = CurrentLocation(application, client as FusedLocationProviderClient).updates()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { updates.toList(fixes) }
        for ((metres, north) in listOf(500f to 51.6, 20f to 51.7)) {
            val location = Location(fix).apply { latitude = north; accuracy = metres }
            callback!!.onLocationResult(LocationUpdate.create(listOf(location)))
        }

        assertEquals(listOf(Coordinates(51.7, -0.1)), fixes.map { it.position })
        job.cancel()
        testScheduler.runCurrent()
        assertEquals(null, callback)
    }

    @Test
    fun `no fix and a Play services failure are both unavailable`() = runTest {
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        assertEquals(LocationResult.Unavailable, read(Tasks.forResult(null)))
        val failure = ApiException(Status.RESULT_INTERNAL_ERROR)
        assertEquals(LocationResult.Unavailable, read(Tasks.forException(failure)))
    }
}
