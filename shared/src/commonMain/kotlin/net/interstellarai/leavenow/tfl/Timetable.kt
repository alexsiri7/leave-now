package net.interstellarai.leavenow.tfl

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The trains that TfL's timetable has leaving one station, in one direction. */
data class Timetable(val trains: List<Train>) {
    data class Train(
        val days: Set<DayOfWeek>,
        /** Since the start of the day. Over 24 hours for one after midnight that still belongs to the day before. */
        val leavesAtMinute: Int,
        /** By station ID, how many minutes after leaving. Without the stations that it runs past. */
        val calls: Map<String, Int>,
    )

    /** Both ends included. */
    fun leavingBetween(first: Instant, last: Instant): List<Train> {
        val (from, to) = listOf(first, last).map { it.toLondonTime() }
        // A train after midnight can belong to the day before.
        return setOf(from.date.minus(1, DateTimeUnit.DAY), from.date, to.date).flatMap { day ->
            val seconds = day.secondsUntil(from)..day.secondsUntil(to)
            trains.filter { day.dayOfWeek in it.days && it.leavesAtMinute * 60L in seconds }
        }
    }

    /** About how often one that calls at [to] leaves around [time]. Null when there are too few to tell. */
    fun everyMinutes(to: Stop, time: Instant): Int? {
        // Without its last minute, so that it does not count one too many.
        val leaving = leavingBetween(time - AROUND, time + AROUND - 1.minutes)
            .filter { train -> to.ids.any { it in train.calls } }
            .size
        if (leaving < 2) return null
        return ((AROUND * 2).inWholeMinutes.toDouble() / leaving).roundToInt().coerceAtLeast(1)
    }
}

/** So that it covers an hour. */
private val AROUND = 30.minutes

private const val SECONDS_IN_DAY = 24 * 60 * 60L

/** From the start of this day, by the clock. */
private fun LocalDate.secondsUntil(time: LocalDateTime): Long =
    (time.date.toEpochDays() - toEpochDays()) * SECONDS_IN_DAY + time.time.toSecondOfDay()

@Serializable
data class TimetableResponse(val timetable: Routes? = null) {
    @Serializable
    data class Routes(val routes: List<Route>)

    @Serializable
    data class Route(val stationIntervals: List<StationIntervals>, val schedules: List<Schedule>)

    @Serializable
    data class StationIntervals(val id: Int, val intervals: List<Interval>)

    @Serializable
    data class Interval(val stopId: String, val timeToArrival: Double)

    @Serializable
    data class Schedule(val name: String, val knownJourneys: List<KnownJourney>)

    @Serializable
    data class KnownJourney(val hour: Int, val minute: Int, val intervalId: Int)

    fun toTimetable() = Timetable(
        timetable?.routes.orEmpty().flatMap { route ->
            val calls = route.stationIntervals.associate { run ->
                run.id to run.intervals.associate { it.stopId to it.timeToArrival.toInt() }
            }
            route.schedules.flatMap { schedule ->
                val days = daysOf(schedule.name)
                schedule.knownJourneys.map {
                    Timetable.Train(days, it.hour * 60 + it.minute, calls[it.intervalId].orEmpty())
                }
            }
        },
    )
}

/**
 * Names seen: `Monday - Thursday`, `Monday to Friday`, `Friday`, `Saturday (also Good Friday)`, `Sunday` and `Daily`, and
 * for night buses `Mo-Th Nights/Tu-Fr Morning` and `Sunday Night/Monday Morning`. Those belong to the day that the night
 * begins on, with hours over 24.
 */
private fun daysOf(schedule: String): Set<DayOfWeek> {
    val name = schedule.substringBefore('(').substringBefore('/')
    val named = DAY.findAll(name).map { found ->
        DayOfWeek.entries.first { it.name.startsWith(found.groupValues[1], ignoreCase = true) }
    }.toList()
    // A name without a day could be for any.
    if (named.isEmpty()) return DayOfWeek.entries.toSet()
    if ('-' !in name && " to " !in name) return named.toSet()
    // Which can go over the end of the week, as from Sunday to Thursday.
    val from = named.first().ordinal
    val length = (named.last().ordinal - from).mod(DayOfWeek.entries.size)
    return (0..length).map { DayOfWeek.entries[(from + it) % DayOfWeek.entries.size] }.toSet()
}

/** In full or as its first two letters. */
private val DAY = Regex("""\b(Mo|Tu|We|Th|Fr|Sa|Su)(?:[a-z]*day)?s?\b""")
