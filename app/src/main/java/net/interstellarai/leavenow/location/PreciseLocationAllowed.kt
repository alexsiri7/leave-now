package net.interstellarai.leavenow.location

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Checked again on every resume, so it follows a change made in Android's prompt or settings. */
@Composable
fun preciseLocationAllowed(): Boolean {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.hasPreciseLocation()) }
    LifecycleResumeEffect(Unit) {
        allowed = context.hasPreciseLocation()
        onPauseOrDispose {}
    }
    return allowed
}
