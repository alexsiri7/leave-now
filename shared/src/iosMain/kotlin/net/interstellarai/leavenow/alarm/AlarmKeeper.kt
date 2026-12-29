package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.toKotlinInstant
import kotlinx.datetime.toNSDate
import platform.Foundation.NSDate
import kotlin.coroutines.resume
import kotlin.time.Instant

/** The iPhone's alarms, which sound on silent and without the app. Made in Swift, because Kotlin cannot use AlarmKit itself. */
interface AlarmKeeper {
    val isAllowed: Boolean

    /** Whether the iPhone still shows its question. It does so once only. */
    val canAsk: Boolean

    fun ask(onAnswer: () -> Unit)

    /** Null when there is no alarm, as once the user has stopped it. */
    fun soundsAt(): NSDate?

    /** In place of the one there was. */
    fun set(at: NSDate, title: String, onDone: (isSet: Boolean) -> Unit)

    /** Also stops its sound. */
    fun end()
}

class IphoneAlarm(private val kit: AlarmKeeper) : PhoneAlarm {
    override val isAllowed: Boolean get() = kit.isAllowed
    override val at: Instant? get() = kit.soundsAt()?.toKotlinInstant()

    override suspend fun set(at: Instant, title: String): Boolean = suspendCancellableCoroutine { waiting ->
        kit.set(at.toNSDate(), title) { waiting.resume(it) }
    }

    override fun end() = kit.end()
}
