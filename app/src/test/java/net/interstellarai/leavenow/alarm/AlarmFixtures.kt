package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.Dispatchers
import net.interstellarai.leavenow.alarm.AlarmSession.Sighting
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LegPath
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.toLondonTime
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

/** As [alarmStore]. */
fun tripStore(directory: File, cipher: StorageCipher = testCipher()) =
    EncryptedFile("trip", ActiveTrip.serializer(), { directory }, cipher, Dispatchers.Unconfined)

/** By the 73 to Work, arriving 30 minutes after it must be left for. */
fun journeyLeavingIn(leaveIn: Duration, startedAt: Instant = alarmStart, timeToGetOut: Duration = 3.minutes) =
    FollowedJourney(
        startedAt,
        "Work",
        leaveAt = startedAt + leaveIn,
        arrivesAt = startedAt + leaveIn + 30.minutes,
        alarmAt = startedAt + leaveIn - timeToGetOut,
        walkSeconds = 240,
        rides = listOf(FollowedJourney.Ride("73", TransportMode.BUS)),
    )

/** As one that the app can check, to arrive by [arriveBy] if given. */
fun FollowedJourney.withGoal(timeToGetOut: Duration = 3.minutes, arriveBy: Instant? = null) = copy(
    goal = FollowedJourney.Goal(
        startName = null,
        start = Coordinates(51.4975, -0.104),
        end = Coordinates(51.5140, -0.1390),
        arriveBy?.let { ChosenTime(ChosenTime.Kind.ArriveBy, it.toLondonTime()) },
        timeToGetOut.inWholeSeconds.toInt(),
    ),
    planned = FollowedJourney.Planned(
        startsAt = leaveAt - 2.minutes,
        arrivesAt,
        FollowedJourney.PlannedRide(leaveAt + 5.minutes, leaveAt + 5.minutes),
    ),
    checkedAt = startedAt,
)

/** On one straight street, east to west. */
fun metresAlong(metres: Int) = Coordinates(51.53, -0.12 - metres / 69_170.0)

/**
 * To Work: a walk of 5 minutes, the 73 from Angel to Victoria for 10 minutes from a minute later, and a walk of 4 minutes.
 * They are 400, 2000 and 400 metres long.
 */
fun tripByBus(startedAt: Instant = alarmStart): ActiveTrip {
    fun path(from: Int, to: Int) = listOf(LegPath(listOf(metresAlong(from), metresAlong(to)), isTfls = true))
    val ride = FollowedJourney.Ride("73", TransportMode.BUS, "73")
    val steps = listOf(
        FollowedJourney.Step(null, startedAt, startedAt + 5.minutes, null, "Angel", path(-400, 0)),
        FollowedJourney.Step(ride, startedAt + 6.minutes, startedAt + 16.minutes, "Angel", "Victoria", path(0, 2_000), listOf("490000001A"), listOf("490000002V")),
        FollowedJourney.Step(null, startedAt + 16.minutes, startedAt + 20.minutes, "Victoria", null, path(2_000, 2_400)),
    )
    return ActiveTrip(startedAt, "Work", metresAlong(2_400), steps, startsAtUser = true)
}

/** Finds no bus and no position. */
fun emptyTripMap() = TripMapViewModel({ emptyList() }, { emptyList() }, { 0 }, { LocationResult.Unavailable })

/** What the tests of an alarm for a departure are about. */
val Alarms.session get() = current.value as AlarmSession?
