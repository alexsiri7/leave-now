package net.interstellarai.leavenow.tfl

import kotlinx.datetime.toJavaZoneId
import kotlinx.datetime.toKotlinLocalDateTime
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Instant

// For the code that is not shared with the iPhone yet, which has its times from Java.

internal val london: ZoneId = londonZone.toJavaZoneId()

internal fun LocalDateTime.toLondonInstant(): Instant = toKotlinLocalDateTime().toLondonInstant()

@Suppress("FunctionName") // Reads like the constructor.
internal fun ChosenTime(kind: ChosenTime.Kind, at: LocalDateTime) = ChosenTime(kind, at.toKotlinLocalDateTime())
