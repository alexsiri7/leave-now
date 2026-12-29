package net.interstellarai.leavenow.ui

import java.util.Locale

// As Android's own resources do.

actual fun written(number: Long): String = "%d".format(Locale.getDefault(), number)

actual fun written(number: Double): String = "%.1f".format(Locale.getDefault(), number)
