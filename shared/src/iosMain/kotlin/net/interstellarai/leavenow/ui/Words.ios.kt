package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.toNSDate
import kotlinx.datetime.toNSTimeZone
import net.interstellarai.leavenow.tfl.londonZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import platform.Foundation.NSDateFormatter
import kotlin.time.Instant

@Composable
actual fun words(): Words = IphoneWords

object IphoneWords : Words {
    /** Only reads a small file of the app, the first time. */
    override fun text(text: StringResource, vararg values: Any): String = runBlocking {
        getString(text, *values.map(::shown).toTypedArray())
    }

    override fun clockTime(time: Instant) = writtenTime(time, londonZone)

    override fun weekdayAndDate(time: Instant): String = NSDateFormatter().run {
        timeZone = londonZone.toNSTimeZone()
        setLocalizedDateFormatFromTemplate("EEEMMMd")
        stringFromDate(time.toNSDate())
    }

    private fun shown(value: Any): Any = when (value) {
        is Int -> written(value)
        is Long -> written(value)
        else -> value
    }
}
