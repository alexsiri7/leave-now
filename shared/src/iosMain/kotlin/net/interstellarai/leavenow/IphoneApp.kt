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
import kotlinx.cinterop.ExperimentalForeignApi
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
import net.interstellarai.leavenow.alarm.TripFollower
import net.interstellarai.leavenow.alarm.TripMapViewModel
import net.interstellarai.leavenow.alarm.changeAlert
import net.interstellarai.leavenow.alarm.refresh
import net.interstellarai.leavenow.alarm.track
import net.interstellarai.leavenow.journey.JourneyChecker
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlace
import net.interstellarai.leavenow.journey.RecentPlaces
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
import net.interstellarai.leavenow.storage.ValueInFile
import net.interstellarai.leavenow.storage.decodeStored
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.ui.IphoneWords
import net.interstellarai.leavenow.ui.LeaveNowTheme
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.UIKit.UIViewController
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What the iPhone runs [IphoneApp.checkInBackground] for. Also in iphone/project.yml. */
private const val CHECK = "net.interstellarai.leavenow.check"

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
            alarms.restoreWhenReadable()
            launch { phoneAlarm.keepUp(alarms) }
            launch { track(alarms, tfl::departures) }
            launch { keepChecking(alarms, checker::check) }
            launch { showChange() }
            launch { showTripAlerts() }
            launch { keepTripPosition() }
        }
        scope.launch { permissions.answers.collect { pages.alarm.checkPermissions() } }
    }

    private fun recentPlaces(file: ProtectedFile) = RecentPlaces(
        read = { file.read()?.let { decodeStored(ListSerializer(RecentPlace.serializer()), it) } },
        write = { file.write(Json.encodeToString(it)) },
    )

    /** Once for each change, also across processes. */
    private suspend fun showChange(): Nothing = alarms.current.collect { alarm ->
        val journey = alarm as? FollowedJourney
        val change = journey?.changeToConfirm ?: return@collect notifications.hideChanged()
        if (change.isTold) return@collect
        journey.changeAlert(IphoneWords, Clock.System.now())?.let(notifications::showChanged)
        alarms.changeJourney(journey.startedAt) { latest ->
            if (latest.change == change) latest.copy(change = change.copy(isTold = true)) else latest
        }
    }

    private suspend fun showTripAlerts() = coroutineScope {
        // Keep alerts that outlived an earlier process from firing again.
        (alarms.current.value as? ActiveTrip)?.let { trip ->
            val shown = notifications.shownAlerts(trip)
            alarms.changeTrip(trip.startedAt) { it.copy(alerts = it.alerts + shown) }
        }
        var alerted = alarms.current.value as? ActiveTrip
        launch { TripFollower(alarms, tfl, tripPosition).run() }
        alarms.current.map { it as? ActiveTrip }.distinctUntilChanged().collect { trip ->
            val previous = alerted?.takeIf { it.startedAt == trip?.startedAt }?.alerts.orEmpty()
            trip?.run { alerts - previous }?.forEach { notifications.showAlert(trip, it) }
            alerted = trip
            notifications.hideAlertsExcept(trip)
        }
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
                    askToCheck()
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
    @OptIn(ExperimentalForeignApi::class)
    private fun askToCheck() {
        val journey = alarms.current.value as? FollowedJourney
        val now = Clock.System.now()
        val checkAt = journey?.takeUnless { it.goal == null }?.nextCheckAt(now)
        if (checkAt == null) return BGTaskScheduler.sharedScheduler.cancelTaskRequestWithIdentifier(CHECK)
        val request = BGAppRefreshTaskRequest(CHECK)
        request.earliestBeginDate = maxOf(checkAt, now + 1.minutes).toNSDate()
        // A simulator refuses it.
        BGTaskScheduler.sharedScheduler.submitTaskRequest(request, error = null)
    }

    /** The iPhone gives this about half a minute. */
    suspend fun checkInBackground() {
        val began = Clock.System.now()
        withTimeoutOrNull(20.seconds) {
            alarms.restoreWhenReadable()
            refresh(alarms, tfl::departures)
            // Which the running check does, if it is due.
            alarms.current.first { alarm ->
                val next = (alarm as? FollowedJourney)?.nextCheckAt(Clock.System.now())
                next == null || next > began
            }
        }
        askToCheck()
    }
}
