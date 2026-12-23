package net.interstellarai.leavenow.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.location.hasPreciseLocation
import net.interstellarai.leavenow.location.preciseLocationAllowed
import android.provider.Settings as AndroidSettings

@Composable
fun SettingsScreen(form: SettingsForm, viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    BackHandler(onBack = viewModel::back)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        TextButton(viewModel::back) { Text(stringResource(R.string.back)) }
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall)
        Paces(form, viewModel)
        Buffer(form, viewModel)
        Key(viewModel.key, form.keyNotStored)
        Save(refused = form.showErrors && form.toSettings(key = "") == null, viewModel::save)
        LocationAccess()
    }
}

@Composable
private fun Paces(form: SettingsForm, viewModel: SettingsViewModel) {
    SectionTitle(R.string.pace_title)
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(4.dp)) {
        PaceProfile.entries.forEach { profile ->
            val name = stringResource(profile.label)
            val active = profile == form.activeProfile
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(active, role = Role.RadioButton) { viewModel.activate(profile) }
                    .heightIn(min = 48.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                RadioButton(active, onClick = null)
                Text(name)
            }
            NumberField(
                value = form.metresPerSecond.getValue(profile),
                onValueChange = { viewModel.changeSpeed(profile, it) },
                label = stringResource(R.string.speed_label, name),
                error = stringResource(
                    R.string.speed_error,
                    ACCEPTED_METRES_PER_SECOND.start,
                    ACCEPTED_METRES_PER_SECOND.endInclusive,
                ).takeIf { form.showErrors && !form.speedIsValid(profile) },
                keyboardType = KeyboardType.Decimal,
            )
        }
    }
}

private val PaceProfile.label
    @StringRes get() = when (this) {
        PaceProfile.Normal -> R.string.pace_normal
        PaceProfile.Brisk -> R.string.pace_brisk
        PaceProfile.Leisurely -> R.string.pace_leisurely
    }

@Composable
private fun Buffer(form: SettingsForm, viewModel: SettingsViewModel) {
    SectionTitle(R.string.buffer_title)
    Text(stringResource(R.string.buffer_explanation))
    NumberField(
        value = form.bufferSeconds,
        onValueChange = viewModel::changeBuffer,
        label = stringResource(R.string.buffer_label),
        error = stringResource(
            R.string.buffer_error,
            ACCEPTED_BUFFER_SECONDS.first,
            ACCEPTED_BUFFER_SECONDS.last,
        ).takeIf { form.showErrors && !form.bufferIsValid },
        keyboardType = KeyboardType.Number,
    )
}

@Composable
private fun Key(state: TextFieldState, notStored: Boolean) {
    SectionTitle(R.string.key_title)
    Text(stringResource(R.string.key_explanation))
    OutlinedSecureTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.key_label)) },
        supportingText = if (notStored) { { Text(stringResource(R.string.key_not_stored)) } } else null,
        isError = notStored,
        // The default shows each character briefly as it is typed.
        textObfuscationMode = TextObfuscationMode.Hidden,
    )
}

/** The reason is beside the button, because the marked field can be scrolled out of view. */
@Composable
private fun Save(refused: Boolean, onSave: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onSave) { Text(stringResource(R.string.save)) }
        if (refused) Text(stringResource(R.string.settings_refused), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun LocationAccess() {
    val context = LocalContext.current
    val allowed = preciseLocationAllowed()
    var refused by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        refused = !context.hasPreciseLocation()
    }

    SectionTitle(R.string.location_title)
    if (allowed) {
        Text(stringResource(R.string.location_allowed))
        return
    }
    Text(stringResource(R.string.location_missing))
    Button({
        // Android ignores a request for precise location that does not also ask for approximate.
        request.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }) { Text(stringResource(R.string.location_allow)) }
    // Android stops showing the prompt after repeated refusals, leaving its settings as the only way.
    if (refused) TextButton(context::openAppSettings) { Text(stringResource(R.string.location_open_settings)) }
}

private fun Context.openAppSettings() = startActivity(
    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
)

@Composable
private fun SectionTitle(@StringRes text: Int) =
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium)

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    keyboardType: KeyboardType,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = error?.let { { Text(it) } },
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}
