package net.interstellarai.leavenow.ui

import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterRoundHalfUp

actual fun written(number: Long): String = format(NSNumber(longLong = number), decimals = 0u)

actual fun written(number: Double): String = format(NSNumber(double = number), decimals = 1u)

private fun format(number: NSNumber, decimals: ULong): String = NSNumberFormatter().run {
    minimumIntegerDigits = 1u
    minimumFractionDigits = decimals
    maximumFractionDigits = decimals
    roundingMode = NSNumberFormatterRoundHalfUp
    stringFromNumber(number).orEmpty()
}
