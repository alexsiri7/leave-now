package net.interstellarai.leavenow.ui

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import kotlinx.datetime.toJavaZoneId
import net.interstellarai.leavenow.tfl.londonZone
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Instant

@Composable
actual fun words(): Words = LocalContext.current.words()

fun Context.words(): Words = ContextWords(this)

private class ContextWords(private val context: Context) : Words {
    /** From the app's copy as Android's own resources, which can be read before the phone is unlocked. */
    @SuppressLint("DiscouragedApi")
    override fun text(text: StringResource, vararg values: Any): String {
        val id = context.resources.getIdentifier(text.key, "string", context.packageName)
        return context.getString(id, *values)
    }

    override fun clockTime(time: Instant) = context.clockTime(time, london)

    override fun weekdayAndDate(time: Instant) = context.weekdayAndDate(time, london)
}

private val london = londonZone.toJavaZoneId()
