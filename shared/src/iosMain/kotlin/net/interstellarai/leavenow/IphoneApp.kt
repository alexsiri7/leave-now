package net.interstellarai.leavenow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.window.ComposeUIViewController
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlace
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.location.readLocation
import net.interstellarai.leavenow.map.IphoneMaps
import net.interstellarai.leavenow.map.LocalMaps
import net.interstellarai.leavenow.settings.SettingsInFile
import net.interstellarai.leavenow.settings.SettingsScreen
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.stops.PlacesInFile
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.storage.ProtectedFile
import net.interstellarai.leavenow.storage.decodeStored
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.ui.LeaveNowTheme
import org.jetbrains.compose.resources.stringResource

@Suppress("unused", "FunctionName") // Called from Swift.
fun MainViewController(maps: IphoneMaps) = ComposeUIViewController {
    CompositionLocalProvider(LocalMaps provides maps) { LeaveNowTheme { Pages(IphoneApp) } }
}

/** What lives as long as the app does. */
private object IphoneApp {
    private val stored = SettingsInFile(ProtectedFile("settings.json"))

    /** The key is read for every request, so saving or removing it takes effect at once. */
    private val tfl = TflClient(Darwin.create()) { stored.settings.first().tflKey?.value }

    val settings = SettingsViewModel(stored)

    val journey = JourneyViewModel(
        tfl,
        ::readLocation,
        stored.settings,
        // The iPhone encrypts the file itself.
        SavedPlaces(PlacesInFile(ProtectedFile("saved_places.json"))) { true },
        recentPlaces(ProtectedFile("recent_places.json")),
        LineStatuses(tfl::disruptions),
    )

    private fun recentPlaces(file: ProtectedFile) = RecentPlaces(
        read = { file.read()?.let { decodeStored(ListSerializer(RecentPlace.serializer()), it) } },
        write = { file.write(Json.encodeToString(it)) },
    )
}

@Composable
private fun Pages(app: IphoneApp) {
    val form by app.settings.form.collectAsState()
    val state by app.journey.state.collectAsState()
    var cannotFollow by rememberSaveable { mutableStateOf(false) }
    // Without the top, because the map of a journey goes on under the status bar.
    val insets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    Scaffold(contentWindowInsets = insets) { padding ->
        // Clipped, so that the panel over a map casts no shadow below itself.
        Box(Modifier.padding(padding).clipToBounds().consumeWindowInsets(padding).imePadding()) {
            when (val openForm = form) {
                null -> JourneyScreen(state, app.journey, app.settings::open, onStartAlarm = { cannotFollow = true })
                else -> SettingsScreen(openForm, app.settings, Modifier.statusBarsPadding())
            }
        }
    }
    if (cannotFollow) {
        AlertDialog(
            onDismissRequest = { cannotFollow = false },
            text = { Text(stringResource(Res.string.not_on_iphone_yet)) },
            confirmButton = { TextButton({ cannotFollow = false }) { Text(stringResource(Res.string.close)) } },
        )
    }
}
