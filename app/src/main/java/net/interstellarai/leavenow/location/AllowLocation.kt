package net.interstellarai.leavenow.location

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R

/** The button that asks for precise location, and the way to Android's settings once that is refused. */
@Composable
fun AllowLocation() {
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        refused = !context.hasPreciseLocation()
    }
    Button({
        // Android ignores a request for precise location that does not also ask for approximate.
        request.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.location_allow)) }
    // Android stops showing the prompt after repeated refusals, leaving its settings as the only way.
    if (refused) TextButton(context::openAppSettings) { Text(stringResource(R.string.location_open_settings)) }
}

private fun Context.openAppSettings() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
)
