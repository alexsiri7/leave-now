package net.interstellarai.leavenow

/** In the phone's own log. Do not pass anything that shows where the user is. */
expect fun logWarning(tag: String, message: String, cause: Throwable? = null)
