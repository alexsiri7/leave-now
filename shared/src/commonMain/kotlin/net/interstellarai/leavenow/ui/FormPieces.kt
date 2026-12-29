package net.interstellarai.leavenow.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.back
import net.interstellarai.leavenow.cancel
import net.interstellarai.leavenow.failure_invalid_key
import net.interstellarai.leavenow.failure_rate_limited
import net.interstellarai.leavenow.failure_rate_limited_no_wait
import net.interstellarai.leavenow.failure_server_error
import net.interstellarai.leavenow.failure_unexpected
import net.interstellarai.leavenow.failure_unreachable
import net.interstellarai.leavenow.mode_bus
import net.interstellarai.leavenow.mode_dlr
import net.interstellarai.leavenow.mode_elizabeth_line
import net.interstellarai.leavenow.mode_overground
import net.interstellarai.leavenow.mode_tube
import net.interstellarai.leavenow.remove
import net.interstellarai.leavenow.search
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun SearchField(query: String, onQueryChange: (String) -> Unit, label: String, onSearch: () -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            defaultKeyboardAction(ImeAction.Done)
            onSearch()
        }),
    )
    Button(onSearch) { Text(stringResource(Res.string.search)) }
}

val TransportMode.label
    get() = when (this) {
        TransportMode.BUS -> Res.string.mode_bus
        TransportMode.TUBE -> Res.string.mode_tube
        TransportMode.OVERGROUND -> Res.string.mode_overground
        TransportMode.ELIZABETH_LINE -> Res.string.mode_elizabeth_line
        TransportMode.DLR -> Res.string.mode_dlr
    }

@Composable
fun RemoveButton(question: String, onRemove: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TextButton({ confirming = true }) { Text(stringResource(Res.string.remove)) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(question) },
            confirmButton = { TextButton(onRemove) { Text(stringResource(Res.string.remove)) } },
            dismissButton = {
                TextButton({ confirming = false }) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }
}

@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    keyboardType: KeyboardType = KeyboardType.Text,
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

@Composable
fun StopRow(
    name: String,
    details: List<String>,
    action: @Composable () -> Unit = {},
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 12.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        }
        action()
    }
    HorizontalDivider()
}

@Composable
fun Failure(failure: TflFailure) {
    val message = when (failure) {
        is TflFailure.RateLimited -> failure.retryAfterSeconds
            ?.let { pluralStringResource(Res.plurals.failure_rate_limited, it, written(it)) }
            ?: stringResource(Res.string.failure_rate_limited_no_wait)
        TflFailure.InvalidKey -> stringResource(Res.string.failure_invalid_key)
        TflFailure.ServerError -> stringResource(Res.string.failure_server_error)
        TflFailure.Unreachable -> stringResource(Res.string.failure_unreachable)
        TflFailure.Unexpected -> stringResource(Res.string.failure_unexpected)
    }
    Text(message, color = MaterialTheme.colorScheme.error)
}

@Composable
fun TitleWithBack(text: String, onBack: () -> Unit) {
    TextButton(onBack) { Text(stringResource(Res.string.back)) }
    Title(text)
}

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall)
