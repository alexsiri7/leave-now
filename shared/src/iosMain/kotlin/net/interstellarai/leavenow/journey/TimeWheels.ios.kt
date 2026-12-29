package net.interstellarai.leavenow.journey

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.datetime.LocalTime
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.journey_time
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.NSSelectorFromString
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneForSecondsFromGMT
import platform.UIKit.UIControlEventValueChanged
import platform.UIKit.UIDatePicker
import platform.UIKit.UIDatePickerMode
import platform.UIKit.UIDatePickerStyle
import platform.darwin.NSObject

/** The iPhone's own wheels, which VoiceOver can use too. */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun TimeWheels(time: LocalTime, onChange: (LocalTime) -> Unit) = Column {
    val currentOnChange by rememberUpdatedState(onChange)
    Text(stringResource(Res.string.journey_time), style = MaterialTheme.typography.bodySmall)
    // A control does not keep what it tells about its changes.
    val listener = remember { WheelListener { currentOnChange(it) } }
    UIKitView(
        factory = {
            UIDatePicker().apply {
                datePickerMode = UIDatePickerMode.UIDatePickerModeTime
                preferredDatePickerStyle = UIDatePickerStyle.UIDatePickerStyleWheels
                // Any fixed zone, because only the hour and the minute count. The locale is for a clock of 24 hours.
                timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
                locale = NSLocale("en_GB")
                addTarget(listener, NSSelectorFromString("changed:"), UIControlEventValueChanged)
            }
        },
        modifier = Modifier.size(width = 160.dp, height = 132.dp),
        update = { if (it.time != time) it.setDate(time.toDate(), animated = false) },
    )
}

@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
private class WheelListener(private val onChange: (LocalTime) -> Unit) : NSObject() {
    @ObjCAction
    fun changed(sender: UIDatePicker) = onChange(sender.time)
}

private val UIDatePicker.time: LocalTime
    get() {
        val minutes = (date.timeIntervalSince1970.toLong() / 60).mod(24 * 60)
        return LocalTime(minutes / 60, minutes % 60)
    }

private fun LocalTime.toDate() = NSDate.dateWithTimeIntervalSince1970((hour * 60 + minute) * 60.0)
