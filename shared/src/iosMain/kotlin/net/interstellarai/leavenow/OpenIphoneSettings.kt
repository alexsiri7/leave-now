package net.interstellarai.leavenow

import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

/** Those of this app. */
fun openIphoneSettings() {
    val settings = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
    UIApplication.sharedApplication.openURL(settings, emptyMap<Any?, Any>(), completionHandler = null)
}
