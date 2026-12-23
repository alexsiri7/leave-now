package net.interstellarai.leavenow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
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
import net.interstellarai.leavenow.location.CurrentLocation
import net.interstellarai.leavenow.settings.SettingsScreen
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.stops.BoardViewModel
import net.interstellarai.leavenow.stops.StopsScreen
import net.interstellarai.leavenow.stops.StopsViewModel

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

    private val settings: SettingsViewModel by viewModels {
        viewModelFactory { initializer { SettingsViewModel(app.settings) } }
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
                    val modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding()
                    val form by settings.form.collectAsState()
                    form?.let { SettingsScreen(it, settings, modifier) }
                        ?: StopsScreen(stops, board, settings::open, modifier)
                }
            }
        }
    }
}
