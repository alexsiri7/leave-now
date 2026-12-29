package net.interstellarai.leavenow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.Alarm
import net.interstellarai.leavenow.alarm.AlarmBar
import net.interstellarai.leavenow.alarm.AlarmProblem
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.FollowedJourneyScreen
import net.interstellarai.leavenow.alarm.TripMapViewModel
import net.interstellarai.leavenow.alarm.TripScreen
import net.interstellarai.leavenow.alarm.fillsScreen
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.tripAgain
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.settings.SettingsScreen
import net.interstellarai.leavenow.settings.SettingsViewModel
import kotlin.time.Clock

/** What decides which page is open. */
class AppPages(
    val journey: JourneyViewModel,
    val settings: SettingsViewModel,
    val alarm: AlarmViewModel,
    val tripMap: TripMapViewModel,
) {
    /** Plans the followed journey again, which goes on until the user chooses another way. */
    suspend fun openOtherWays() {
        // This process may have yet to read it.
        val followed = alarm.current.first { it != null } as? FollowedJourney
        val trip = followed?.tripAgain(Clock.System.now()) ?: return
        leaveOtherScreens()
        journey.open(trip)
    }

    fun leaveOtherScreens() {
        settings.back()
        // The user needs the button that stops the sound.
        if (alarm.current.value?.isSounding != true) alarm.leaveScreen()
    }
}

/** The alarm or the trip while it fills the screen, or else the rest of the app, below [notices]. */
@Composable
fun OpenPage(
    pages: AppPages,
    tripPosition: StateFlow<Fix?>,
    onOtherWays: () -> Unit,
    notices: @Composable ColumnScope.() -> Unit = {},
) {
    val alarm = pages.alarm
    val current by alarm.current.collectAsState()
    val left by alarm.left.collectAsState()
    val shownAlarm = current
    when (val filling = shownAlarm?.takeIf { it.fillsScreen(left) }) {
        null -> RestOfApp(pages, shownAlarm, notices)
        is FollowedJourney -> FollowedJourneyScreen(filling, alarm, pages.tripMap, onOtherWays)
        is ActiveTrip -> {
            val fix by tripPosition.collectAsState()
            TripScreen(filling, alarm, pages.tripMap, fix)
        }
    }
    AlarmProblem(alarm)
}

@Composable
private fun RestOfApp(pages: AppPages, shownAlarm: Alarm?, notices: @Composable ColumnScope.() -> Unit) {
    val mayBeLate by pages.alarm.mayBeLate.collectAsState()
    // Without the top, because the map of a journey goes on under the status bar.
    val insets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    Scaffold(contentWindowInsets = insets) { padding ->
        // Clipped, so that the panel over a map casts no shadow below itself.
        Column(Modifier.padding(padding).clipToBounds().consumeWindowInsets(padding).imePadding()) {
            Column(Modifier.belowStatusBar()) {
                shownAlarm?.let { AlarmBar(it, mayBeLate, pages.alarm::openScreen) }
                notices()
            }
            // The insets that are left there, which are none at the top when something is above it.
            Box(Modifier.fillMaxSize().recalculateWindowInsets()) { OpenScreen(pages) }
        }
    }
}

@Composable
private fun OpenScreen(pages: AppPages) {
    val form by pages.settings.form.collectAsState()
    val journeyState by pages.journey.state.collectAsState()
    val openForm = form
    when {
        openForm != null -> SettingsScreen(openForm, pages.settings, Modifier.statusBarsPadding())
        else -> JourneyScreen(journeyState, pages.journey, pages.settings::open, pages.alarm::start)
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
