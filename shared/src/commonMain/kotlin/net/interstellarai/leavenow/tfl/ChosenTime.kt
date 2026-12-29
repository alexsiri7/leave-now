package net.interstellarai.leavenow.tfl

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** When the user wants to travel. [at] is London time, to the minute. */
@Serializable
data class ChosenTime(val kind: Kind, @Serializable(IsoText::class) val at: LocalDateTime) {
    @Serializable
    enum class Kind { LeaveAt, ArriveBy }

    val instant: Instant get() = at.toLondonInstant()

    /** Not before its minute is over. */
    fun hasPassed(now: Instant) = now >= instant + 1.minutes

    private object IsoText : KSerializer<LocalDateTime> {
        override val descriptor = PrimitiveSerialDescriptor("LocalDateTime", PrimitiveKind.STRING)
        override fun serialize(encoder: Encoder, value: LocalDateTime) = encoder.encodeString(value.toString())
        override fun deserialize(decoder: Decoder): LocalDateTime = LocalDateTime.parse(decoder.decodeString())
    }
}

fun Instant.toLondonTime(): LocalDateTime = toLocalDateTime(londonZone)

fun LocalDateTime.toLondonInstant(): Instant = toInstant(londonZone)

private val londonZone = TimeZone.of("Europe/London")
