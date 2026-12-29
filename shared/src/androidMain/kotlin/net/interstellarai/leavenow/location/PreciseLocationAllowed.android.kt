package net.interstellarai.leavenow.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Approximate location does not count: it can be over a kilometre out, which makes a walk time meaningless. */
fun Context.hasPreciseLocation() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Composable
actual fun preciseLocationAllowed(): Boolean {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.hasPreciseLocation()) }
    LifecycleResumeEffect(Unit) {
        allowed = context.hasPreciseLocation()
        onPauseOrDispose {}
    }
    return allowed
}
