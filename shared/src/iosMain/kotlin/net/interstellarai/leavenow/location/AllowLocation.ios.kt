package net.interstellarai.leavenow.location

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.location_allow
import net.interstellarai.leavenow.location_allowed_iphone
import net.interstellarai.leavenow.location_open_iphone_settings
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.NSObject

@Composable
actual fun AllowLocation() {
    // The question goes away with its manager, so that has to stay.
    val manager = remember { CLLocationManager() }
    val canAsk = observed { it.canAsk }
    if (canAsk) {
        Button(manager::requestWhenInUseAuthorization, Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(Res.string.location_allow))
        }
    } else {
        Button(::openAppSettings, Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(Res.string.location_open_iphone_settings))
        }
    }
}

private fun openAppSettings() {
    val settings = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
    UIApplication.sharedApplication.openURL(settings, emptyMap<Any?, Any>(), completionHandler = null)
}

@Composable
actual fun preciseLocationAllowed(): Boolean = observed { it.isPreciseAllowed }

/** Read again whenever the user changes what they allow, also in the iPhone's settings. */
@Composable
private fun observed(read: (CLLocationManager) -> Boolean): Boolean {
    val manager = remember { CLLocationManager() }
    var value by remember { mutableStateOf(read(manager)) }
    DisposableEffect(manager) {
        // Kept by this effect, because the manager does not keep its delegate.
        val listener = AuthorizationListener { value = read(manager) }
        manager.delegate = listener
        onDispose { if (manager.delegate === listener) manager.delegate = null }
    }
    return value
}

private class AuthorizationListener(private val onChange: () -> Unit) :
    NSObject(), CLLocationManagerDelegateProtocol {
    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = onChange()
}

actual val locationAllowedText: StringResource get() = Res.string.location_allowed_iphone
