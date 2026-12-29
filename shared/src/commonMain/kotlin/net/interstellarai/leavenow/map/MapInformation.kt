package net.interstellarai.leavenow.map

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.close
import net.interstellarai.leavenow.ic_information
import net.interstellarai.leavenow.map_credit
import net.interstellarai.leavenow.map_information
import net.interstellarai.leavenow.ui.RoundMapButton
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The button at the corner of a map, and the credit for its data that it opens. */
@Composable
internal fun BoxScope.MapInformation(coveredBelow: Dp) {
    val modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = coveredBelow).padding(informationMargin)
    var open by rememberSaveable { mutableStateOf(false) }
    RoundMapButton(painterResource(Res.drawable.ic_information), stringResource(Res.string.map_information), { open = true }, modifier)
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(Res.string.map_information)) },
            text = {
                val credit = stringResource(Res.string.map_credit)
                Text(
                    buildAnnotatedString {
                        withLink(LinkAnnotation.Url("https://www.openstreetmap.org/copyright")) { append(credit) }
                    },
                )
            },
            confirmButton = { TextButton({ open = false }) { Text(stringResource(Res.string.close)) } },
        )
    }
}
