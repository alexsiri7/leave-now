package net.interstellarai.leavenow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.map
import net.interstellarai.leavenow.alarm.AlarmService
import net.interstellarai.leavenow.alarm.AlarmStatus
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.missingAlarmPermissions
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.location.CurrentLocation
import net.interstellarai.leavenow.settings.SettingsScreen
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.stops.BoardViewModel
import net.interstellarai.leavenow.stops.StopsScreen
import net.interstellarai.leavenow.stops.StopsViewModel
import net.interstellarai.leavenow.stops.WalkRecordingViewModel
import net.interstellarai.leavenow.stops.bootClockTime
import net.interstellarai.leavenow.update.UpdateReady

class MainActivity : ComponentActivity() {
    private val app get() = application as LeaveNowApplication

    private val stops: StopsViewModel by viewModels {
        viewModelFactory { initializer { StopsViewModel(app.database.savedStops(), app.tfl) } }
    }

    private val board: BoardViewModel by viewModels {
        viewModelFactory {
            initializer { BoardViewModel(app.tfl::departures, CurrentLocation(app)::read, app.settings.settings) }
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
                val savedStops = stops.state.map { it.savedStops.orEmpty() }
                JourneyViewModel(app.tfl, CurrentLocation(app)::read, app.settings.settings, savedStops)
            }
        }
    }

    private val settings: SettingsViewModel by viewModels {
        viewModelFactory { initializer { SettingsViewModel(app.settings) } }
    }

    private val alarm: AlarmViewModel by viewModels {
        viewModelFactory {
            initializer { AlarmViewModel(app.alarms, app::missingAlarmPermissions) { AlarmService.start(app) } }
        }
    }

    /** Takes up an alarm that is stored but not running, such as after the app was force-stopped. */
    override fun onStart() {
        super.onStart()
        if (app.alarms.isStored) AlarmService.start(this)
    }

    /** An alarm matters more than an update, so nothing is asked while there is one. */
    override fun onResume() {
        super.onResume()
        app.appUpdate.check(this, mayAsk = !app.alarms.isStored)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val colors =
                if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = colors) {
                Scaffold { padding ->
                    Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
                        AlarmStatus(alarm)
                        val alarmSession by alarm.session.collectAsState()
                        if (alarmSession == null && !app.alarms.isStored) UpdateReady(app.appUpdate)
                        val form by settings.form.collectAsState()
                        val journeyState by journey.state.collectAsState()
                        val openForm = form
                        when {
                            openForm != null -> SettingsScreen(openForm, settings)
                            journeyState.screen != null ->
                                JourneyScreen(journeyState, journey, settings::open, alarm::start)
                            else ->
                                StopsScreen(stops, board, walkRecording, settings::open, alarm::start, journey::open)
                        }
                    }
                }
            }
        }
    }
}
