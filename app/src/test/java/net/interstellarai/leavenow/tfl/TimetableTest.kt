package net.interstellarai.leavenow.tfl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Instant

class TimetableTest {
    private val junctionRoad = Stop(listOf("B"), "Junction Road")

    /** Every 10 minutes, to B or, in [branch], to elsewhere. */
    private fun schedule(days: String, hours: IntRange, branch: Int = 0) = TimetableResponse.Schedule(
        days,
        hours.flatMap { hour -> (2..52 step 10).map { TimetableResponse.KnownJourney(hour, it, branch) } },
    )

    private fun timetable(vararg schedules: TimetableResponse.Schedule): Timetable {
        val intervals = listOf("B", "C").mapIndexed { id, stop ->
            TimetableResponse.StationIntervals(id, listOf(TimetableResponse.Interval(stop, 9.0)))
        }
        return TimetableResponse(
            TimetableResponse.Routes(listOf(TimetableResponse.Route(intervals, schedules.toList()))),
        ).toTimetable()
    }

    /** A Wednesday. */
    private val noon = Instant.parse("2026-12-30T12:30:00Z")

    @Test
    fun `buses come as often as the timetable has them in the hour around the ride, on that day`() {
        val weekdays = timetable(schedule("Monday to Friday", 5..23), schedule("Saturday", 5..23, branch = 1))
        assertEquals(10, weekdays.everyMinutes(junctionRoad, noon))
        // A Saturday, when they go elsewhere.
        assertNull(weekdays.everyMinutes(junctionRoad, Instant.parse("2027-01-02T12:30:00Z")))
    }

    @Test
    fun `those that go elsewhere do not count, and one alone does not tell`() {
        assertEquals(10, timetable(schedule("Daily", 5..23), schedule("Daily", 5..23, branch = 1)).everyMinutes(junctionRoad, noon))
        assertNull(timetable(schedule("Daily", 5..23, branch = 1)).everyMinutes(junctionRoad, noon))
        assertNull(timetable(schedule("Daily", 13..13)).everyMinutes(junctionRoad, Instant.parse("2026-12-30T14:20:00Z")))
    }
}
