package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit.SECONDS
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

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
        val (from, to) = listOf(first, last).map { it.toJavaInstant().atZone(london).toLocalDateTime() }
        // A train after midnight can belong to the day before.
        return setOf(from.toLocalDate().minusDays(1), from.toLocalDate(), to.toLocalDate()).flatMap { day ->
            val seconds = day.atStartOfDay().let { it.until(from, SECONDS)..it.until(to, SECONDS) }
            trains.filter { day.dayOfWeek in it.days && it.leavesAtMinute * 60L in seconds }
        }
    }
}

@Serializable
internal data class TimetableResponse(val timetable: Routes? = null) {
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

/** Names seen: `Monday - Thursday`, `Friday`, `Saturday (also Good Friday)`, `Sunday` and `Daily`. */
private fun daysOf(schedule: String): Set<DayOfWeek> {
    val name = schedule.substringBefore('(')
    val named = DayOfWeek.entries.filter { it.getDisplayName(TextStyle.FULL, Locale.ENGLISH) in name }
    // A name without a day could be for any.
    if (named.isEmpty()) return DayOfWeek.entries.toSet()
    return if ('-' in name) DayOfWeek.entries.filter { it in named.first()..named.last() }.toSet() else named.toSet()
}
