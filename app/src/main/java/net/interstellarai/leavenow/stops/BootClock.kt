package net.interstellarai.leavenow.stops

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import kotlin.time.Duration.Companion.milliseconds

fun bootClockTime(context: Context) = BootClockTime(
    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
    SystemClock.elapsedRealtime().milliseconds,
)
