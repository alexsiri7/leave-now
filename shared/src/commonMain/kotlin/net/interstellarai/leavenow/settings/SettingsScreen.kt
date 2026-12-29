package net.interstellarai.leavenow.settings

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.back
import net.interstellarai.leavenow.buffer_error
import net.interstellarai.leavenow.buffer_explanation
import net.interstellarai.leavenow.buffer_label
import net.interstellarai.leavenow.buffer_title
import net.interstellarai.leavenow.key_explanation
import net.interstellarai.leavenow.key_label
import net.interstellarai.leavenow.key_not_stored
import net.interstellarai.leavenow.key_title
import net.interstellarai.leavenow.location.AllowLocation
import net.interstellarai.leavenow.location.locationAllowedText
import net.interstellarai.leavenow.location.preciseLocationAllowed
import net.interstellarai.leavenow.location_missing
import net.interstellarai.leavenow.location_title
import net.interstellarai.leavenow.pace_brisk
import net.interstellarai.leavenow.pace_leisurely
import net.interstellarai.leavenow.pace_normal
import net.interstellarai.leavenow.pace_title
import net.interstellarai.leavenow.save
import net.interstellarai.leavenow.settings_not_stored
import net.interstellarai.leavenow.settings_refused
import net.interstellarai.leavenow.settings_title
import net.interstellarai.leavenow.speed_error
import net.interstellarai.leavenow.speed_label
import net.interstellarai.leavenow.ui.BackHandler
import net.interstellarai.leavenow.ui.written
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun SettingsScreen(form: SettingsForm, viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    BackHandler(onBack = viewModel::back)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        TextButton(viewModel::back) { Text(stringResource(Res.string.back)) }
        Text(stringResource(Res.string.settings_title), style = MaterialTheme.typography.headlineSmall)
        Paces(form, viewModel)
        Buffer(form, viewModel)
        Key(viewModel.key, form.keyNotStored)
        val problem = when {
            form.showErrors && form.toSettings(key = "") == null -> Res.string.settings_refused
            form.notStored -> Res.string.settings_not_stored
            else -> null
        }
        Save(problem, viewModel::save)
        LocationAccess()
    }
}

@Composable
private fun Paces(form: SettingsForm, viewModel: SettingsViewModel) {
    SectionTitle(Res.string.pace_title)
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
                label = stringResource(Res.string.speed_label, name),
                error = stringResource(
                    Res.string.speed_error,
                    written(ACCEPTED_METRES_PER_SECOND.start),
                    written(ACCEPTED_METRES_PER_SECOND.endInclusive),
                ).takeIf { form.showErrors && !form.speedIsValid(profile) },
                keyboardType = KeyboardType.Decimal,
            )
        }
    }
}

private val PaceProfile.label
    get() = when (this) {
        PaceProfile.Normal -> Res.string.pace_normal
        PaceProfile.Brisk -> Res.string.pace_brisk
        PaceProfile.Leisurely -> Res.string.pace_leisurely
    }

@Composable
private fun Buffer(form: SettingsForm, viewModel: SettingsViewModel) {
    SectionTitle(Res.string.buffer_title)
    Text(stringResource(Res.string.buffer_explanation))
    NumberField(
        value = form.bufferSeconds,
        onValueChange = viewModel::changeBuffer,
        label = stringResource(Res.string.buffer_label),
        error = stringResource(
            Res.string.buffer_error,
            written(ACCEPTED_BUFFER_SECONDS.first),
            written(ACCEPTED_BUFFER_SECONDS.last),
        ).takeIf { form.showErrors && !form.bufferIsValid },
        keyboardType = KeyboardType.Number,
    )
}

@Composable
private fun Key(state: TextFieldState, notStored: Boolean) {
    SectionTitle(Res.string.key_title)
    Text(stringResource(Res.string.key_explanation))
    OutlinedSecureTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(Res.string.key_label)) },
        supportingText = if (notStored) { { Text(stringResource(Res.string.key_not_stored)) } } else null,
        isError = notStored,
        // The default shows each character briefly as it is typed.
        textObfuscationMode = TextObfuscationMode.Hidden,
    )
}

/** The reason is beside the button, because the marked field can be scrolled out of view. */
@Composable
private fun Save(problem: StringResource?, onSave: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onSave) { Text(stringResource(Res.string.save)) }
        if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun LocationAccess() {
    SectionTitle(Res.string.location_title)
    if (preciseLocationAllowed()) {
        Text(stringResource(locationAllowedText))
    } else {
        Text(stringResource(Res.string.location_missing))
        AllowLocation()
    }
}

@Composable
private fun SectionTitle(text: StringResource) =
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
