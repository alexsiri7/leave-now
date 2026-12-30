package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.toKotlinInstant
import kotlinx.datetime.toNSDate
import platform.Foundation.NSDate
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.ProtectedFile
import net.interstellarai.leavenow.storage.StorageException
import kotlin.coroutines.resume
import kotlin.time.Instant

/** The iPhone's alarms, which sound on silent and without the app. Made in Swift, because Kotlin cannot use AlarmKit itself. */
interface AlarmKeeper {
    val isAllowed: Boolean

    /** Whether the iPhone still shows its question. It does so once only. */
    val canAsk: Boolean

    fun ask(onAnswer: () -> Unit)

    /** Null when there is no alarm. */
    fun soundsAt(): NSDate?

    /** In place of the one there was. The button that stops it calls [StoppedAlarm.write] with the [id], a UUID. */
    fun set(id: String, at: NSDate, title: String, onDone: (isSet: Boolean) -> Unit)

    /** Also stops its sound. */
    fun end()
}

class IphoneAlarm(private val kit: AlarmKeeper) : PhoneAlarm {
    override val isAllowed: Boolean get() = kit.isAllowed
    override val at: Instant? get() = kit.soundsAt()?.toKotlinInstant()

    override val stopped: String? get() = StoppedAlarm.read()

    override suspend fun set(id: String, at: Instant, title: String): Boolean = suspendCancellableCoroutine { waiting ->
        kit.set(id, at.toNSDate(), title) { waiting.resume(it) }
    }

    override fun end() = kit.end()
}

/** The id of the last alarm that the user stopped on the iPhone, whose alarms do not tell that from one that is gone. */
object StoppedAlarm {
    private val file = ProtectedFile("stopped_alarm.txt")

    /** The iPhone runs the app for this if it does not run. */
    @Suppress("unused") // Called from Swift.
    fun write(id: String) = try {
        file.write(id)
    } catch (e: StorageException) {
        // The alarm then sounds again.
        logWarning("StoppedAlarm", "Not stored", e)
    }

    internal fun read(): String? = try {
        file.read()
    } catch (e: StorageException) {
        logWarning("StoppedAlarm", "Cannot be read", e)
        null
    }
}
