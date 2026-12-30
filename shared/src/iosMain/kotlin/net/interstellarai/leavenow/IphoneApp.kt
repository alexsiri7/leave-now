package net.interstellarai.leavenow

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toNSDate
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.alarm.AcceptedAlarm
import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.AlarmKeeper
import net.interstellarai.leavenow.alarm.AlarmOfPhone
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.IphoneAlarm
import net.interstellarai.leavenow.alarm.IphoneNotifications
import net.interstellarai.leavenow.alarm.IphonePermissions
import net.interstellarai.leavenow.alarm.LocalPermissions
import net.interstellarai.leavenow.alarm.TripAlerts
import net.interstellarai.leavenow.alarm.TripFollower
import net.interstellarai.leavenow.alarm.TripMapViewModel
import net.interstellarai.leavenow.alarm.follow
import net.interstellarai.leavenow.alarm.refresh
import net.interstellarai.leavenow.alarm.track
import net.interstellarai.leavenow.journey.JourneyChecker
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlace
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.awaitDueCheck
import net.interstellarai.leavenow.journey.keepChecking
import net.interstellarai.leavenow.journey.noteWhereUserIs
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.location.positions
import net.interstellarai.leavenow.location.readLocation
import net.interstellarai.leavenow.map.IphoneMaps
import net.interstellarai.leavenow.map.LocalMaps
import net.interstellarai.leavenow.settings.SettingsInFile
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.stops.PlacesInFile
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.storage.ProtectedFile
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.ValueInFile
import net.interstellarai.leavenow.storage.decodeStored
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.ui.IphoneWords
import net.interstellarai.leavenow.ui.LeaveNowTheme
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSError
import platform.UIKit.UIViewController
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What the iPhone runs [IphoneApp.checkInBackground] for. It must also be among those that iphone/project.yml permits. */
const val BACKGROUND_CHECK = "net.interstellarai.leavenow.check"

/** What lives as long as the app does. Make it, in Swift, before the app has finished launching. */
@Suppress("unused") // Called from Swift.
class IphoneApp(private val maps: IphoneMaps, alarmKeeper: AlarmKeeper) {
    private val scope = MainScope()
    private val stored = SettingsInFile(ProtectedFile("settings.json"))

    /** The key is read for every request, so saving or removing it takes effect at once. */
    private val tfl = TflClient(Darwin.create()) { stored.settings.first().tflKey?.value }
    private val checker = JourneyChecker(tfl, stored.settings)

    private val permissions = IphonePermissions(alarmKeeper)
    private val notifications = IphoneNotifications(IphoneWords) { scope.launch { pages.openOtherWays() } }
    private val phoneAlarm = AlarmOfPhone(
        IphoneAlarm(alarmKeeper),
        IphoneWords,
        ValueInFile(ProtectedFile("phone_alarm.json"), AcceptedAlarm.serializer()),
        showMissed = notifications::showMissed,
    )

    private val alarms = Alarms(
        sessions = null,
        ValueInFile(ProtectedFile("followed_journey.json"), FollowedJourney.serializer()),
        ValueInFile(ProtectedFile("trip.json"), ActiveTrip.serializer()),
        phoneAlarm::follow,
    )

    /** The last one that a trip has read. Kept in memory only. */
    private val tripPosition = MutableStateFlow<Fix?>(null)

    private val pages: AppPages = AppPages(
        JourneyViewModel(
            tfl,
            ::readLocation,
            stored.settings,
            // The iPhone encrypts the file itself.
            SavedPlaces(PlacesInFile(ProtectedFile("saved_places.json"))) { true },
            recentPlaces(ProtectedFile("recent_places.json")),
            LineStatuses(tfl::disruptions),
        ),
        SettingsViewModel(stored),
        // What follows a journey or a trip runs already.
        AlarmViewModel(alarms, { permissions.answers.value.missing }, startService = {}),
        TripMapViewModel(tfl::vehicleCalls, tfl::routes, tfl::requestsInLastMinute, ::readLocation),
    )

    init {
        permissions.read()
        // While the iPhone suspends the app, all of these stand still. It does not while a trip reads the location.
        scope.launch {
            phoneAlarm.restore(alarms)
            launch { phoneAlarm.keepUp(alarms) }
            launch { track(alarms, tfl::departures) }
            launch { keepChecking(alarms, checker::check) }
            launch { notifications.follow(alarms, { IphoneWords }) }
            launch { followTrip() }
            launch { keepTripPosition() }
        }
        scope.launch { permissions.answers.collect { pages.alarm.checkPermissions() } }
    }

    private fun recentPlaces(file: ProtectedFile) = RecentPlaces(
        read = { file.read()?.let { decodeStored(ListSerializer(RecentPlace.serializer()), it) } },
        write = { file.write(Json.encodeToString(it)) },
    )

    private suspend fun followTrip() = coroutineScope {
        val alerts = TripAlerts(notifications)
        // First, or a new alert could count as one of an earlier process.
        alerts.takeUp(alarms)
        launch { TripFollower(alarms, tfl, tripPosition).run() }
        alarms.current.map { it as? ActiveTrip }.distinctUntilChanged().collect(alerts::show)
    }

    private suspend fun keepTripPosition() = alarms.current.map { it is ActiveTrip }.distinctUntilChanged()
        .collectLatest { isOnTrip ->
            tripPosition.value = null
            if (isOnTrip) positions().collect { tripPosition.value = it }
        }

    fun makePages(): UIViewController = ComposeUIViewController {
        CompositionLocalProvider(LocalMaps provides maps, LocalPermissions provides permissions) {
            LifecycleResumeEffect(Unit) {
                permissions.read()
                onPauseOrDispose {}
            }
            LifecycleStartEffect(Unit) {
                onStopOrDispose {
                    // The next opening of the app shows the alarm again.
                    pages.alarm.openScreen()
                    scope.launch(Dispatchers.Main.immediate) { askToCheck() }
                }
            }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    // Its last answer can be from before the app was suspended.
                    launch { refresh(alarms, tfl::departures) }
                    noteWhereUserIs(alarms, ::readLocation)
                }
            }
            LeaveNowTheme { OpenPage(pages, tripPosition, { scope.launch { pages.openOtherWays() } }) }
        }
    }

    /** Asks the iPhone to run [checkInBackground], which it does when it sees fit, if at all. */
    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private suspend fun askToCheck() {
        val journey = alarms.current.value as? FollowedJourney
        val now = Clock.System.now()
        // One that cannot be read yet may be due.
        val followsJourney = try { alarms.kind() == Alarms.Kind.Journey } catch (_: StorageException) { true }
        val checkAt = if (journey == null && followsJourney) now else journey?.nextCheckAt(now)
        if (checkAt == null) return BGTaskScheduler.sharedScheduler.cancelTaskRequestWithIdentifier(BACKGROUND_CHECK)
        val request = BGAppRefreshTaskRequest(BACKGROUND_CHECK)
        request.earliestBeginDate = maxOf(checkAt, now + 1.minutes).toNSDate()
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            if (!BGTaskScheduler.sharedScheduler.submitTaskRequest(request, error.ptr)) {
                // As a simulator always does.
                logWarning("IphoneApp", "The iPhone refuses to check: ${error.value?.domain} ${error.value?.code}")
            }
        }
    }

    /** The iPhone gives this about half a minute. */
    suspend fun checkInBackground() {
        withTimeoutOrNull(20.seconds) {
            phoneAlarm.restore(alarms)
            refresh(alarms, tfl::departures)
            awaitDueCheck(alarms)
        }
        askToCheck()
    }
}
