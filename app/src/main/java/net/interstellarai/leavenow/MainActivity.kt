package net.interstellarai.leavenow

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.recalculateWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.alarm.ACTION_OTHER_WAYS
import net.interstellarai.leavenow.alarm.Alarm
import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.AlarmBar
import net.interstellarai.leavenow.alarm.AlarmProblem
import net.interstellarai.leavenow.alarm.AlarmScreen
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.AlarmWalkViewModel
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.FollowedJourneyScreen
import net.interstellarai.leavenow.alarm.TripMapViewModel
import net.interstellarai.leavenow.alarm.fillsScreen
import net.interstellarai.leavenow.alarm.TripScreen
import net.interstellarai.leavenow.alarm.missingAlarmPermissions
import net.interstellarai.leavenow.alarm.resumeStored
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.receivedPlace
import net.interstellarai.leavenow.journey.tripAgain
import net.interstellarai.leavenow.settings.SettingsScreen
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.stops.BoardViewModel
import net.interstellarai.leavenow.stops.HomeViewModel
import net.interstellarai.leavenow.stops.StopsScreen
import net.interstellarai.leavenow.stops.StopsViewModel
import net.interstellarai.leavenow.stops.WalkRecordingViewModel
import net.interstellarai.leavenow.stops.bootClockTime
import net.interstellarai.leavenow.ui.LeaveNowTheme
import net.interstellarai.leavenow.update.UpdateReady
import kotlin.time.Clock

class MainActivity : ComponentActivity() {
    private val app get() = application as LeaveNowApplication

    private val stops: StopsViewModel by viewModels {
        viewModelFactory { initializer { StopsViewModel(app.database.savedStops(), app.tfl) } }
    }

    private val home: HomeViewModel by viewModels {
        viewModelFactory {
            initializer {
                HomeViewModel(
                    app.tfl::departures,
                    app.tfl::requestsInLastMinute,
                    app::readLocation,
                    app.streetWalks.state,
                    app.settings.settings,
                )
            }
        }
    }

    private val board: BoardViewModel by viewModels {
        viewModelFactory {
            initializer {
                BoardViewModel(
                    app.tfl::departures,
                    app.tfl::lines,
                    app::readLocation,
                    app.streetWalks,
                    app.settings.settings,
                    app.lineStatuses,
                )
            }
        }
    }

    private val walkRecording: WalkRecordingViewModel by viewModels {
        viewModelFactory {
            initializer {
                val savedStops = stops.state.map { it.savedStops }
                WalkRecordingViewModel(app.walkRecording, app.database.savedStops(), savedStops) { bootClockTime(app) }
            }
        }
    }

    private val journey: JourneyViewModel by viewModels {
        viewModelFactory {
            initializer {
                JourneyViewModel(
                    app.tfl,
                    app::readLocation,
                    app.settings.settings,
                    savedStops = flowOf(emptyList()),
                    app.savedPlaces,
                    app.lineStatuses,
                    app.recentPlaces,
                )
            }
        }
    }

    private val settings: SettingsViewModel by viewModels {
        viewModelFactory { initializer { SettingsViewModel(app.settings) } }
    }

    private val alarm: AlarmViewModel by viewModels {
        viewModelFactory {
            initializer { AlarmViewModel(app.alarms, app::missingAlarmPermissions) { resumeStored(app) } }
        }
    }

    private val alarmWalk: AlarmWalkViewModel by viewModels {
        viewModelFactory {
            initializer {
                AlarmWalkViewModel(
                    app.database.savedStops()::find,
                    app.tfl::stopOptions,
                    app::readLocation,
                    app.streetWalks,
                )
            }
        }
    }

    private val tripMap: TripMapViewModel by viewModels {
        viewModelFactory {
            initializer {
                TripMapViewModel(
                    app.tfl::vehicleCalls,
                    app.tfl::routes,
                    app.tfl::requestsInLastMinute,
                    app::readLocation,
                )
            }
        }
    }

    /**
     * Takes up what is stored but not running, such as after the app was force-stopped. Also after Android's question
     * about the location, which a running trip can then read.
     */
    override fun onResume() {
        super.onResume()
        resumeStored(this)
        app.appUpdate.check(this)
    }

    /** The next opening of the app shows the alarm again, but not a rotation. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) alarm.openScreen()
    }

    /** Opened again while in front, such as from the alarm's notification. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        alarm.openScreen()
        open(intent)
    }

    /** What [intent] asks for beyond opening the app, if anything. */
    private fun open(intent: Intent) {
        intent.receivedPlace()?.let {
            leaveOtherScreens()
            journey.open(it)
        }
        if (intent.action == ACTION_OTHER_WAYS && app.alarms.isStored) lifecycleScope.launch { openOtherWays() }
    }

    /** Plans the followed journey again, which goes on until the user chooses another way. */
    private suspend fun openOtherWays() {
        // This process may have yet to read it.
        val followed = app.alarms.current.first { it != null } as? FollowedJourney
        val trip = followed?.tripAgain(Clock.System.now()) ?: return
        leaveOtherScreens()
        journey.open(trip)
    }

    private fun leaveOtherScreens() {
        settings.back()
        stops.close()
        // The user needs the button that stops the sound.
        if (alarm.current.value?.isSounding != true) alarm.leaveScreen()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not again when Android recreates the screen, or the user returns to it from the recent apps.
        val isFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !isFromHistory) open(intent)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { app.noteWhereUserIs() } }
        enableEdgeToEdge()
        setContent {
            LeaveNowTheme {
                val current by alarm.current.collectAsState()
                val left by alarm.left.collectAsState()
                val shownAlarm = current
                when (val filling = shownAlarm?.takeIf { it.fillsScreen(left) }) {
                    null -> RestOfApp(shownAlarm)
                    is AlarmSession -> AlarmScreen(filling, alarm, alarmWalk)
                    is FollowedJourney ->
                        FollowedJourneyScreen(filling, alarm, tripMap) { lifecycleScope.launch { openOtherWays() } }
                    is ActiveTrip -> {
                        val fix by app.tripPosition.collectAsState()
                        TripScreen(filling, alarm, tripMap, fix)
                    }
                }
                AlarmProblem(alarm)
            }
        }
    }

    @Composable
    private fun RestOfApp(shownAlarm: Alarm?) {
        val mayBeLate by alarm.mayBeLate.collectAsState()
        // Without the top, because the map of the saved stops goes on under the status bar.
        val insets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        Scaffold(contentWindowInsets = insets) { padding ->
            Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
                Column(Modifier.belowStatusBar()) {
                    shownAlarm?.let { AlarmBar(it, mayBeLate, alarm::openScreen) }
                    UpdateReady(app.appUpdate)
                }
                // The insets that are left there, which are none at the top when something is above it.
                Box(Modifier.fillMaxSize().recalculateWindowInsets()) { OpenScreen() }
            }
        }
    }

    @Composable
    private fun OpenScreen() {
        val form by settings.form.collectAsState()
        val journeyState by journey.state.collectAsState()
        val stopsState by stops.state.collectAsState()
        val openForm = form
        when {
            openForm != null -> SettingsScreen(openForm, settings, Modifier.statusBarsPadding())
            stopsState.screen != null ->
                StopsScreen(stops, home, board, walkRecording, settings::open, alarm::start, onPlanJourney = stops::back)
            else -> JourneyScreen(journeyState, journey, settings::open, alarm::start)
        }
    }
}

/** Starts below the status bar, but has no height while it is empty. */
@Composable
private fun Modifier.belowStatusBar(): Modifier {
    val statusBar = WindowInsets.statusBars
    return layout { measurable, constraints ->
        val top = statusBar.getTop(this)
        val content = measurable.measure(constraints.offset(vertical = -top))
        val height = if (content.height == 0) 0 else top + content.height
        layout(content.width, height) { content.place(0, top) }
    }
}
