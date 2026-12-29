package net.interstellarai.leavenow

import android.app.Application
import android.os.PowerManager
import android.os.UserManager
import android.util.Log
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.SystemAlarm
import net.interstellarai.leavenow.journey.JourneyChecker
import net.interstellarai.leavenow.journey.keepChecking
import net.interstellarai.leavenow.journey.noteWhereUserIs
import net.interstellarai.leavenow.location.CurrentLocation
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.SettingsStore
import net.interstellarai.leavenow.settings.keystoreTflKeyCipher
import net.interstellarai.leavenow.settings.settingsDataStore
import net.interstellarai.leavenow.stops.DatabaseLockedException
import net.interstellarai.leavenow.stops.LeaveNowDatabase
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.StreetWalks
import net.interstellarai.leavenow.stops.WalkRecording
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.keystoreCipher
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.update.AppUpdate

/** After a restart, only an alarm or a followed journey can be read until the user unlocks the phone. */
open class LeaveNowApplication : Application() {
    val database by lazy { openDatabase() }
    val savedPlaces by lazy { SavedPlaces(database.savedPlaces(), database::isEncrypted) }
    val settings by lazy { SettingsStore(settingsDataStore, keystoreTflKeyCipher) }
    val tfl by lazy { tflClient(httpEngine(), settings) }
    val lineStatuses by lazy { LineStatuses(tfl::disruptions) }

    val streetWalks by lazy { StreetWalks(tfl::walk) }

    private val currentLocation by lazy { CurrentLocation(this) }

    val appUpdate by lazy { AppUpdate(AppUpdateManagerFactory.create(this), alarms.isSet) }

    val alarms by lazy {
        // Out of device-protected storage, so that an alarm does not wait for the phone to be unlocked.
        val directory = { createDeviceProtectedStorageContext().noBackupFilesDir }
        val cipher = alarmCipher()
        Alarms(
            EncryptedFile("alarm", AlarmSession.serializer(), directory, cipher),
            EncryptedFile("followed_journey", FollowedJourney.serializer(), directory, cipher),
            EncryptedFile("trip", ActiveTrip.serializer(), directory, cipher),
            SystemAlarm(this)::set,
            setCheckAlarm = SystemAlarm(this)::setCheck,
        )
    }

    val walkRecording by lazy {
        val name = "walk_recording"
        EncryptedFile(name, WalkRecording.serializer(), { noBackupFilesDir }, walkCipher())
    }

    /** Keeps the phone awake for an alarm. A foreground service alone does not. */
    val alarmWakeLock: PowerManager.WakeLock by lazy { wakeLock("leavenow:alarm") }

    /** As [alarmWakeLock], for a trip. Their services can overlap. */
    val tripWakeLock: PowerManager.WakeLock by lazy { wakeLock("leavenow:trip") }

    private fun wakeLock(tag: String) = getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    /** The last one that a running trip has read. Kept in memory only. */
    val tripPosition = MutableStateFlow<Fix?>(null)

    suspend fun departuresForAlarm(naptanId: String, mode: TransportMode): List<Departure> {
        requireUnlocked()
        return tfl.departures(naptanId, mode)
    }

    private val journeyChecker by lazy { JourneyChecker(tfl, settings.settings, ::savedStopsForAlarm) }

    /** Until cancelled. */
    suspend fun keepCheckingJourney() = keepChecking(alarms, { journey ->
        requireUnlocked()
        journeyChecker.check(journey)
    })

    /** Only while the user is using the app. */
    suspend fun noteWhereUserIs() = noteWhereUserIs(alarms, ::readLocation)

    /** None when they cannot be read, as when planning a journey. */
    private suspend fun savedStopsForAlarm(): List<SavedStop> = try {
        database.savedStops().observeAll().first()
    } catch (e: DatabaseLockedException) {
        Log.w("LeaveNowApplication", "Saved stops cannot be unlocked", e)
        emptyList()
    }

    /** Until then, the TfL key cannot be read. */
    private fun requireUnlocked() {
        if (!getSystemService(UserManager::class.java).isUserUnlocked) throw TflException(TflFailure.Unreachable)
    }

    open suspend fun readLocation(): LocationResult = currentLocation.read()

    /** Only for a trip. */
    open fun positions(): Flow<Fix> = currentLocation.updates()

    protected open fun alarmCipher(): StorageCipher = keystoreCipher("alarm")

    protected open fun walkCipher(): StorageCipher = keystoreCipher("walk_recording")

    protected open fun openDatabase(): LeaveNowDatabase = LeaveNowDatabase.open(this)

    protected open fun httpEngine(): HttpClientEngine = OkHttp.create()
}

/** The key is read for every request, so saving or removing it takes effect at once. */
fun tflClient(engine: HttpClientEngine, settings: SettingsStore) =
    TflClient(engine) { settings.settings.first().tflKey?.value }
