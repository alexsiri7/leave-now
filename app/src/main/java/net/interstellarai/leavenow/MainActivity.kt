package net.interstellarai.leavenow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import net.interstellarai.leavenow.settings.SettingsScreen
import net.interstellarai.leavenow.settings.SettingsStore
import net.interstellarai.leavenow.settings.SettingsViewModel
import net.interstellarai.leavenow.settings.settingsDataStore

class MainActivity : ComponentActivity() {
    private val settings: SettingsViewModel by viewModels {
        val store = SettingsStore(applicationContext.settingsDataStore)
        viewModelFactory { initializer { SettingsViewModel(store) } }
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
                    form?.let { SettingsScreen(it, settings, modifier) } ?: Home(settings::open, modifier)
                }
            }
        }
    }
}

@Composable
private fun Home(onOpenSettings: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        Button(onOpenSettings) { Text(stringResource(R.string.settings_title)) }
    }
}
