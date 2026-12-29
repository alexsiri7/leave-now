package net.interstellarai.leavenow.ui

import androidx.annotation.StringRes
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode

@Composable
internal fun SearchField(query: String, onQueryChange: (String) -> Unit, label: String, onSearch: () -> Unit) {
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
    Button(onSearch) { Text(stringResource(R.string.search)) }
}

internal val TransportMode.label
    @StringRes get() = when (this) {
        TransportMode.BUS -> R.string.mode_bus
        TransportMode.TUBE -> R.string.mode_tube
        TransportMode.OVERGROUND -> R.string.mode_overground
        TransportMode.ELIZABETH_LINE -> R.string.mode_elizabeth_line
        TransportMode.DLR -> R.string.mode_dlr
    }

@Composable
internal fun RemoveButton(question: String, onRemove: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TextButton({ confirming = true }) { Text(stringResource(R.string.remove)) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(question) },
            confirmButton = { TextButton(onRemove) { Text(stringResource(R.string.remove)) } },
            dismissButton = {
                TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun Field(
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
internal fun StopRow(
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
internal fun Failure(failure: TflFailure) {
    val message = when (failure) {
        is TflFailure.RateLimited -> failure.retryAfterSeconds
            ?.let { pluralStringResource(R.plurals.failure_rate_limited, it, it) }
            ?: stringResource(R.string.failure_rate_limited_no_wait)
        TflFailure.InvalidKey -> stringResource(R.string.failure_invalid_key)
        TflFailure.ServerError -> stringResource(R.string.failure_server_error)
        TflFailure.Unreachable -> stringResource(R.string.failure_unreachable)
        TflFailure.Unexpected -> stringResource(R.string.failure_unexpected)
    }
    Text(message, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun TitleWithBack(text: String, onBack: () -> Unit) {
    TextButton(onBack) { Text(stringResource(R.string.back)) }
    Title(text)
}

@Composable
internal fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall)
