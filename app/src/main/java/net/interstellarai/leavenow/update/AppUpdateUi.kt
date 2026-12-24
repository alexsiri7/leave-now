package net.interstellarai.leavenow.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R

/** Offers to restart on a downloaded version. Show it only while no alarm is set, because installing ends the app. */
@Composable
fun UpdateReady(update: AppUpdate) {
    val isReady by update.isReady.collectAsState()
    if (!isReady) return
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.update_ready), Modifier.weight(1f))
            Button(update::install) { Text(stringResource(R.string.update_restart)) }
        }
    }
}
