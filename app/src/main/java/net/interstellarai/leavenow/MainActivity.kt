package net.interstellarai.leavenow

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.alarm.ACTION_OTHER_WAYS
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.TripMapViewModel
import net.interstellarai.leavenow.alarm.missingAlarmPermissions
import net.interstellarai.leavenow.alarm.resumeStored
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.receivedPlace
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.ui.LeaveNowTheme
import net.interstellarai.leavenow.update.UpdateReady

class MainActivity : ComponentActivity() {
    private val app get() = application as LeaveNowApplication

    private val journey: JourneyViewModel by viewModels {
        viewModelFactory {
            initializer {
                JourneyViewModel(
                    app.tfl,
                    app::readLocation,
                    app.settings.settings,
                    app.savedPlaces,
                    app.recentPlaces,
                    app.lineStatuses,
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
            pages.leaveOtherScreens()
            journey.open(it)
        }
        if (intent.action == ACTION_OTHER_WAYS && app.alarms.isStored) openOtherWays()
    }

    private val pages by lazy { AppPages(journey, settings, alarm, tripMap) }

    private fun openOtherWays() {
        lifecycleScope.launch { pages.openOtherWays() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not again when Android recreates the screen, or the user returns to it from the recent apps.
        val isFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !isFromHistory) open(intent)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { app.noteWhereUserIs() } }
        enableEdgeToEdge()
        setContent {
            LeaveNowTheme { OpenPage(pages, app.tripPosition, ::openOtherWays) { UpdateReady(app.appUpdate) } }
        }
    }
}
