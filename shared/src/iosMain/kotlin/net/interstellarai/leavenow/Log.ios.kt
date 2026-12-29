package net.interstellarai.leavenow

import platform.Foundation.NSLog

actual fun logWarning(tag: String, message: String, cause: Throwable?) {
    // NSLog reads a lone % as the start of a format.
    NSLog("$tag: $message ${cause?.stackTraceToString().orEmpty()}".replace("%", "%%"))
}
