package net.interstellarai.leavenow.location

import androidx.compose.runtime.Composable

/** The button that asks for precise location, and the way to the phone's settings once that is refused. */
@Composable
expect fun AllowLocation()

/** Checked again whenever the app comes back to the front, so it follows a change made in the phone's settings. */
@Composable
expect fun preciseLocationAllowed(): Boolean
