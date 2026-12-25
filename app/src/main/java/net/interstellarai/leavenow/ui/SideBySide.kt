package net.interstellarai.leavenow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** [end] takes the width it needs and [start] the rest. With large text, where that is too little, [end] goes below. */
@Composable
internal fun SideBySide(
    modifier: Modifier = Modifier,
    start: @Composable ColumnScope.() -> Unit,
    end: @Composable ColumnScope.() -> Unit,
) {
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(modifier, Arrangement.spacedBy(8.dp)) {
            Column(content = start)
            Column(content = end)
        }
    } else {
        Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), content = start)
            Column(horizontalAlignment = Alignment.End, content = end)
        }
    }
}
