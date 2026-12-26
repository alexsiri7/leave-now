package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.BoardState.ToLeave
import net.interstellarai.leavenow.stops.BoardState.Walk
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class BoardStateTest {
    private val now = Instant.parse("2026-12-22T07:20:00Z")
    private val settings = Settings(
        mapOf(PaceProfile.Normal to 1.45, PaceProfile.Brisk to 1.75, PaceProfile.Leisurely to 1.15),
        PaceProfile.Normal,
        bufferSeconds = 60,
        tflKey = null,
    )
    private val exact = SavedStop("490013766E", "Home", 51.5, -0.1, TransportMode.BUS, 200, 0)
    private val measured = exact.copy(exactWalkSeconds = null, entryOverheadSeconds = 30)

    /** One thousandth of a degree of latitude, which is 111.19 m, or 139 m by street. */
    private val nearby = LocationResult.Found(Coordinates(51.501, -0.1))

    private fun departure(away: Duration, status: Departure.Status = Departure.Status.Expected) =
        Departure(listOf("87"), "Aldwych", emptyList(), now + away, status)

    private fun board(vararg departures: Departure, stop: SavedStop = exact) =
        BoardState(stop, BoardState.Loaded(departures.toList(), now), settings = settings)

    private fun BoardState.verdicts() = rows(now).map { it.catchable }

    @Test
    fun `with a 200 second walk and a 60 second buffer, 260 seconds away is catchable and 259 is not`() {
        val board = board(departure(259.seconds), departure(259_900.milliseconds), departure(260.seconds))

        assertEquals(listOf(259L, 259L, 260L), board.rows(now).map { it.secondsLeft })
        assertEquals(listOf(false, false, true), board.verdicts())
    }

    @Test
    fun `the lines are those of the departures, then the others that serve the stop`() {
        val withDepartures = Line(TransportMode.BUS, "87", "87")
        val without = Line(TransportMode.BUS, "3", "3")
        val board = board(departure(10.minutes).copy(lineIds = listOf("87")))

        assertEquals(listOf(withDepartures, without), board.copy(served = listOf(without, withDepartures)).lines)
    }

    @Test
    fun `the countdown runs on between answers, and falls below zero as soon as the time passes`() {
        val board = board(departure(260.seconds))

        assertEquals(listOf(false), board.rows(now + 1.seconds).map { it.catchable })
        assertEquals(listOf(-1L), board.rows(now + 260_500.milliseconds).map { it.secondsLeft })
    }

    @Test
    fun `a larger buffer judges the same departure again`() {
        val board = board(departure(260.seconds))

        assertEquals(listOf(false), board.copy(settings = settings.copy(bufferSeconds = 120)).verdicts())
    }

    @Test
    fun `the active pace changes a measured walk, but not an exact one`() {
        val brisk = settings.copy(activeProfile = PaceProfile.Brisk)
        val board = board(stop = measured).copy(location = nearby)

        assertEquals(Walk.Known(96 + 30), board.walk)
        assertEquals(Walk.Known(80 + 30), board.copy(settings = brisk).walk)
        assertEquals(Walk.Known(200), board(stop = exact).copy(settings = brisk).walk)
    }

    @Test
    fun `without location an exact walk time is still judged, and any other stop says what is missing`() {
        val departure = departure(10.minutes)

        assertEquals(listOf(true), board(departure).copy(location = LocationResult.Refused).verdicts())
        val missing = mapOf(
            null to Walk.WorkingOut,
            LocationResult.Refused to Walk.LocationRefused,
            LocationResult.Unavailable to Walk.LocationUnavailable,
        )
        for ((location, walk) in missing) {
            val board = board(departure, stop = measured).copy(location = location)
            assertEquals(walk, board.walk)
            assertEquals(listOf(null), board.verdicts())
        }
    }

    @Test
    fun `with location refused, an alarm can be started at a stop with an exact walk time`() {
        val departure = departure(10.minutes)
        val alarm = board(departure).copy(location = LocationResult.Refused).alarmFor(departure, now + 20.seconds)

        assertEquals(now + 10.minutes - 260.seconds, alarm?.leaveAt)
        assertEquals(20.seconds, alarm?.predictionAge(now + 20.seconds))
    }

    @Test
    fun `no alarm is offered without a time to leave`() {
        val expected = departure(10.minutes)

        for (departure in listOf(
            departure(10.minutes, Departure.Status.Cancelled),
            departure(10.minutes, Departure.Status.NoEstimate),
            departure((-1).seconds),
        )) {
            assertEquals("$departure", null, board(departure).alarmFor(departure, now))
        }
        assertEquals(null, board(expected, stop = measured).alarmFor(expected, now))
        assertEquals(null, board(expected).copy(settings = null).alarmFor(expected, now))
    }

    @Test
    fun `cancelled trains and trains without an estimate stay listed and are never catchable`() {
        val board = board(
            departure(20.minutes, Departure.Status.Cancelled),
            departure(20.minutes, Departure.Status.NoEstimate),
        )

        assertEquals(listOf(false, false), board.verdicts())
        assertEquals(listOf(null, null), board.rows(now).map { it.secondsLeft })
    }

    @Test
    fun `the time to leave is that of the next departure that can be caught, in whole minutes`() {
        val gone = departure(4.minutes)
        val next = departure(7.minutes + 50.seconds)
        val board = board(gone, next, departure(20.minutes), stop = exact.copy(exactWalkSeconds = 240))

        assertEquals(ToLeave.In(2, next), board.toLeave(now))
        assertEquals(ToLeave.In(0, next), board.toLeave(now + 2.minutes))
    }

    @Test
    fun `without a time to leave, a stop says why`() {
        val board = board(departure(10.minutes))
        val unasked = board.copy(loaded = null)
        val failure = TflFailure.ServerError

        assertEquals(ToLeave.Loading, unasked.toLeave(now))
        assertEquals(ToLeave.Unread(failure), unasked.copy(failure = failure).toLeave(now))
        assertEquals(ToLeave.NoDepartures, board().toLeave(now))
        assertEquals(ToLeave.NoneCatchable, board(departure(1.minutes)).toLeave(now))

        val away = board(departure(10.minutes), stop = measured)
        assertEquals(ToLeave.Loading, away.toLeave(now))
        assertEquals(ToLeave.LocationRefused, away.copy(location = LocationResult.Refused).toLeave(now))
        assertEquals(ToLeave.LocationUnavailable, away.copy(location = LocationResult.Unavailable).toLeave(now))
    }

    @Test
    fun `departures from before a failure, or over 150 seconds old, give their age in place of a time to leave`() {
        val departure = departure(20.minutes)
        val board = board(departure)

        assertEquals(
            ToLeave.Old(40.seconds),
            board.copy(failure = TflFailure.Unreachable).toLeave(now + 40.seconds),
        )
        assertEquals(ToLeave.In(13, departure), board.toLeave(now + 150.seconds))
        assertEquals(ToLeave.Old(151.seconds), board.toLeave(now + 151.seconds))
    }

    @Test
    fun `another station, or the same one under another mode, starts without the old departures`() {
        val station = exact.copy(naptanId = "910GLIVST", mode = TransportMode.OVERGROUND)
        val board = board(departure(10.minutes), stop = station)

        for (other in listOf(
            station.copy(naptanId = "910GHGHI"),
            station.copy(mode = TransportMode.ELIZABETH_LINE),
        )) {
            assertEquals(BoardState(other), board.showing(other))
        }
    }

    private val corner = Coordinates(51.501, -0.0995)
    private val streetWalk = StreetWalk(nearby.coordinates, metres = 290.0, listOf(corner, Coordinates(51.5001, -0.0995)))

    @Test
    fun `a street distance is used as it is, but not in place of an exact walk time`() {
        val board = board(stop = measured).copy(location = nearby, streetWalk = streetWalk)

        assertEquals(Walk.Known(200 + 30), board.walk)
        assertEquals(Walk.Known(200), board.copy(stop = exact).walk)
    }

    @Test
    fun `a street walk counts only within 50 metres of where it starts`() {
        fun boardAt(latitude: Double) = board(stop = measured)
            .copy(location = LocationResult.Found(Coordinates(latitude, -0.1)), streetWalk = streetWalk)

        // 44 m and 56 m further north.
        assertEquals(Walk.Known(200 + 30), boardAt(51.5014).walk)
        assertEquals(Walk.Known(144 + 30), boardAt(51.5015).walk)
        assertEquals(false, boardAt(51.5015).drawnWalk?.followsStreets)
    }

    @Test
    fun `the walk drawn joins the user to the stop, straight unless TfL gives its path`() {
        val board = board().copy(location = nearby)
        val stop = Coordinates(51.5, -0.1)
        val straight = BoardState.DrawnWalk(listOf(nearby.coordinates, stop), followsStreets = false)

        assertEquals(straight, board.drawnWalk)
        assertEquals(straight, board.copy(streetWalk = streetWalk.copy(path = emptyList())).drawnWalk)
        assertEquals(
            BoardState.DrawnWalk(listOf(nearby.coordinates) + streetWalk.path + stop, followsStreets = true),
            board.copy(streetWalk = streetWalk).drawnWalk,
        )
        assertNull(board.copy(location = LocationResult.Refused, streetWalk = streetWalk).drawnWalk)
    }

    @Test
    fun `only a departure that can be caught has minutes to leave`() {
        val board = board(
            departure(259.seconds),
            departure(260.seconds),
            departure(10.minutes),
            departure(10.minutes, Departure.Status.Cancelled),
        )

        assertEquals(listOf(null, 0L, 5L, null), board.rows(now).map { it.minutesToLeave })
    }
}
