package net.interstellarai.leavenow.journey

import android.R.style
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.widget.NumberPicker
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.datetime.LocalTime
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.journey_hour
import net.interstellarai.leavenow.journey_minute
import net.interstellarai.leavenow.journey_time
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun TimeWheels(time: LocalTime, onChange: (LocalTime) -> Unit) = Column {
    val shown by rememberUpdatedState(time)
    Text(stringResource(Res.string.journey_time), style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Wheel(0..23, time.hour, stringResource(Res.string.journey_hour)) { onChange(LocalTime(it, shown.minute)) }
        Text(":", style = MaterialTheme.typography.titleLarge)
        Wheel(0..59, time.minute, stringResource(Res.string.journey_minute)) { onChange(LocalTime(shown.hour, it)) }
    }
}

@Composable
private fun Wheel(values: IntRange, value: Int, description: String, onChange: (Int) -> Unit) {
    val currentOnChange by rememberUpdatedState(onChange)
    val dark = isSystemInDarkTheme()
    val colour = MaterialTheme.colorScheme.onSurface.toArgb()
    // Its theme is fixed when it is made.
    key(dark) {
        AndroidView(
            factory = { context -> WheelView(context, dark, values) { currentOnChange(it) } },
            modifier = Modifier.size(width = 64.dp, height = 132.dp),
            update = {
                it.textColor = colour
                it.contentDescription = description
                it.show(value)
            },
        )
    }
}

/** Android's own spinner, which a screen reader can use too. */
private class WheelView(context: Context, dark: Boolean, values: IntRange, onChange: (Int) -> Unit) : NumberPicker(
    ContextThemeWrapper(context, if (dark) style.Theme_Material else style.Theme_Material_Light),
) {
    private var isSpinning = false

    init {
        minValue = values.first
        maxValue = values.last
        wrapSelectorWheel = true
        setFormatter { "%02d".format(it) }
        // Or a tap would open a keyboard over it.
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        setOnScrollListener { _, state -> isSpinning = state != OnScrollListener.SCROLL_STATE_IDLE }
        setOnValueChangedListener { _, _, new -> onChange(new) }
    }

    /** Not while the user spins it, because [shown] can be a value that it has passed. */
    fun show(shown: Int) {
        if (!isSpinning && value != shown) value = shown
    }
}
