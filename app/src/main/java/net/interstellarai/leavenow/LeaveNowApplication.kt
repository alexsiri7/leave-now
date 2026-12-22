package net.interstellarai.leavenow

import android.app.Application
import io.ktor.client.engine.okhttp.OkHttp
import net.interstellarai.leavenow.stops.LeaveNowDatabase
import net.interstellarai.leavenow.tfl.TflClient

class LeaveNowApplication : Application() {
    val database by lazy { LeaveNowDatabase.open(this) }
    val tfl by lazy { TflClient(OkHttp.create()) }
}
