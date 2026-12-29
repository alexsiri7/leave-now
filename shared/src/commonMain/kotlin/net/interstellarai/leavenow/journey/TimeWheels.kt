package net.interstellarai.leavenow.journey

import androidx.compose.runtime.Composable
import kotlinx.datetime.LocalTime

/** The hour and the minute, each on a wheel to spin. */
@Composable
expect fun TimeWheels(time: LocalTime, onChange: (LocalTime) -> Unit)
