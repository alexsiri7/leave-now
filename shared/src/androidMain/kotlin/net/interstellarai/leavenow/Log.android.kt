package net.interstellarai.leavenow

import android.util.Log

actual fun logWarning(tag: String, message: String, cause: Throwable?) {
    Log.w(tag, message, cause)
}
