package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.Dispatchers
import net.interstellarai.leavenow.alarm.AlarmSession.Sighting
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TransportMode
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val alarmStart = Instant.parse("2026-12-22T07:20:00Z")

/** The 73 to Victoria, with 5 minutes of walk time and buffer. */
fun alarmDueIn(leaveIn: Duration, startedAt: Instant = alarmStart) = AlarmSession(
    startedAt,
    "490000129D",
    TransportMode.BUS,
    Sighting(
        Departure(listOf("73"), "Victoria", emptyList(), startedAt + leaveIn + 5.minutes, vehicleId = "LTZ1505"),
        startedAt,
    ),
    walkSeconds = 240,
    bufferSeconds = 60,
)

fun AlarmSession.arrivingLater(by: Duration) = followed.departure.copy(time = followed.departure.time + by)

/** An alarm as [alarmDueIn] whose bus has dropped, with the next one 14 and a half minutes away. */
fun droppedAlarmDueIn(leaveIn: Duration, startedAt: Instant = alarmStart) = alarmDueIn(leaveIn, startedAt).let {
    it.copy(state = AlarmSession.State.Dropped(Sighting(it.nextBus(), startedAt)))
}

fun AlarmSession.nextBus() =
    followed.departure.copy(vehicleId = "LTZ1484", time = startedAt + 14.minutes + 30.seconds)

/** Works on the caller's thread, so that a test in virtual time does not run ahead of it. */
fun alarmStore(directory: File, cipher: StorageCipher = testCipher()) =
    EncryptedFile("alarm", AlarmSession.serializer(), { directory }, cipher, Dispatchers.Unconfined)

/** As [alarmStore]. */
fun journeyStore(directory: File, cipher: StorageCipher = testCipher()) =
    EncryptedFile("followed_journey", FollowedJourney.serializer(), { directory }, cipher, Dispatchers.Unconfined)

/** By the 73 to Work, arriving 30 minutes after it must be left for. */
fun journeyLeavingIn(leaveIn: Duration, startedAt: Instant = alarmStart, timeToGetOut: Duration = 3.minutes) =
    FollowedJourney(
        startedAt,
        "Work",
        leaveAt = startedAt + leaveIn,
        arrivesAt = startedAt + leaveIn + 30.minutes,
        timeToGetOutSeconds = timeToGetOut.inWholeSeconds.toInt(),
        walkSeconds = 240,
        rides = listOf(FollowedJourney.Ride("73", TransportMode.BUS)),
    )

/** What the tests of an alarm for a departure are about. */
val Alarms.session get() = current.value as AlarmSession?
