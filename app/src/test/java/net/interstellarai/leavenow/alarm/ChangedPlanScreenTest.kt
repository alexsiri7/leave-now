package net.interstellarai.leavenow.alarm

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.SemanticsNode
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.FollowedJourney.Ride
import net.interstellarai.leavenow.alarm.FollowedJourney.Sound
import net.interstellarai.leavenow.alarm.FollowedJourney.Step
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.press
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** "Tube to bus" of `openspec/specs/look-and-feel/spec.md`, and the rest of its requirement. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangedPlanScreenTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    private val now = Clock.System.now()
    private val app get() = RuntimeEnvironment.getApplication()
    private val alarms by lazy { Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { now }) }
    private val alarm by lazy { AlarmViewModel(alarms, { emptySet() }, {}) }
    private val current get() = alarms.current.value as FollowedJourney

    private val gotIt = app.getString(R.string.change_got_it)
    private val stop = app.getString(R.string.alarm_stop_alarm)
    private val buttons = listOf(
        gotIt,
        app.getString(R.string.journey_other_ways),
        stop,
        app.getString(R.string.alarm_stop_following),
        app.getString(R.string.alarm_done),
    )

    private fun clock(time: Instant) = app.clockTime(time, london)

    private val suspended = Cause(Cause.Kind.Stopped, "Victoria", "Suspended")

    /** By the Victoria line, to leave in 52 minutes and to arrive by 6 minutes after it does. */
    private val tube = journeyLeavingIn(52.minutes, now).copy(rides = listOf(Ride("Victoria", TransportMode.TUBE, "victoria")))
        .let { it.withGoal(arriveBy = it.arrivesAt + 6.minutes) }.start(now)!!

    private val bus = Ride("73", TransportMode.BUS, "73")

    /** To leave 20 minutes earlier than [tube], and to arrive a minute later. */
    private fun byBus(leaveAt: Instant = tube.leaveAt - 20.minutes, arrivesAt: Instant = tube.arrivesAt + 1.minutes): Found.Way {
        val rideAt = leaveAt + 4.minutes
        return Found.Way(
            listOf(bus),
            walkSeconds = 240,
            leaveAt,
            FollowedJourney.Planned(leaveAt, arrivesAt, FollowedJourney.PlannedRide(rideAt, rideAt)),
            tracked = null,
            steps = listOf(
                Step(null, leaveAt, rideAt, null, "A"),
                Step(bus, rideAt, arrivesAt - 5.minutes, "A", "B"),
                Step(null, arrivesAt - 5.minutes, arrivesAt, null, null),
            ),
        )
    }

    private fun FollowedJourney.found(way: Found.Way?, cause: Cause = suspended) = checked(Found(way, cause, emptyList()), now, now)

    private val movedToBus = tube.found(byBus())

    private fun show(journey: FollowedJourney): Map<String, SemanticsNode> = shown { FollowedJourneyScreen(journey, alarm, emptyTripMap()) }

    private fun follow(journey: FollowedJourney) = runBlocking {
        alarms.start(tube)
        alarms.changeJourney(tube.startedAt) { journey }
    }

    private fun assertShows(texts: Map<String, SemanticsNode>, vararg expected: String) =
        assertTrue("${texts.keys}", texts.keys.containsAll(expected.toList()))

    private fun assertButtons(texts: Map<String, SemanticsNode>, vararg expected: String) =
        assertEquals(expected.toList(), buttons.filter { it in texts })

    @Test
    fun `Tube to bus fills the screen with what to take and when to leave, until the user confirms it`() {
        follow(movedToBus)
        val (old, new) = clock(tube.leaveAt) to clock(tube.leaveAt - 20.minutes)

        val texts = show(current)
        assertShows(texts, "Victoria: Suspended", "Take the 73 instead", "Leave at $new, not at $old", "73")
        val arrival = "Planned arrival ${clock(tube.arrivesAt + 1.minutes)}, still in time for ${clock(tube.arrivesAt + 6.minutes)}"
        assertShows(texts, arrival, "Alarm at ${clock(tube.leaveAt - 23.minutes)}")
        assertButtons(texts, gotIt, app.getString(R.string.journey_other_ways))

        texts.getValue(gotIt).press()
        val countdown = show(current)
        assertShows(countdown, "Leave in 32 min", "73")
        assertButtons(countdown, app.getString(R.string.alarm_stop_following))
    }

    private fun picture(journey: FollowedJourney): Bitmap {
        show(journey)
        val view = shown.opened.window.decorView
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    /** Of a sample of the pixels. */
    private fun shareThatDiffers(one: Bitmap, other: Bitmap): Double {
        val differs = (0 until one.width step 4).flatMap { x ->
            (0 until one.height step 4).map { y -> one.getPixel(x, y) != other.getPixel(x, y) }
        }
        return differs.count { it }.toDouble() / differs.size
    }

    private fun assertLooksDifferent() {
        val changed = picture(movedToBus)
        val unchanged = movedToBus.copy(change = null)
        val leaveNow = unchanged.copy(leaveAt = now - 1.minutes)
        for (other in listOf(unchanged, leaveNow)) {
            val share = shareThatDiffers(changed, picture(other))
            assertTrue("$share", share >= 0.3)
        }
    }

    @Test
    fun `it looks clearly different from the countdown and from the time to leave`() = assertLooksDifferent()

    @Test
    @Config(qualifiers = "w360dp-h800dp-night-xhdpi")
    fun `it looks clearly different in the dark theme too`() = assertLooksDifferent()

    @Test
    fun `an earlier time or a late arrival by the same lines says what to take too`() {
        val known = movedToBus.copy(change = null)
        val earlier = show(known.leavingEarlier())
        assertShows(earlier, "73: you need to leave earlier", "Take the 73")
        assertShows(earlier, "Leave at ${clock(known.leaveAt - 5.minutes)}, not at ${clock(known.leaveAt)}")

        val lateArrival = tube.arrivesAt + 14.minutes
        val late = show(known.found(byBus(arrivesAt = lateArrival), Cause(Cause.Kind.Late, "73")))
        assertShows(late, "Take the 73", "Leave at ${clock(known.leaveAt)}", "Planned arrival ${clock(lateArrival)}, 8 min late")
    }

    private fun FollowedJourney.leavingEarlier() = found(byBus(leaveAt = leaveAt - 5.minutes), Cause(Cause.Kind.Moved, "73"))

    @Test
    fun `other lines that the user has not confirmed stay through later changes and once those are undone`() {
        val alerted = movedToBus.copy(change = movedToBus.change!!.copy(isTold = true))
        val late = byBus(arrivesAt = tube.arrivesAt + 14.minutes)
        val both = byBus(leaveAt = movedToBus.leaveAt - 5.minutes, arrivesAt = tube.arrivesAt + 14.minutes)
        val changes = listOf(
            alerted.leavingEarlier(), alerted.found(late), alerted.leavingEarlier().found(late), alerted.found(both),
        )
        for (changed in changes) {
            follow(changed)
            val texts = show(current)
            assertShows(texts, "Victoria: Suspended", "Take the 73 instead")
            assertShows(texts, "Leave at ${clock(changed.leaveAt)}, not at ${clock(tube.leaveAt)}")

            assertEquals("${changed.change?.kind}", alerted.change, changed.found(byBus()).change)

            texts.getValue(gotIt).press()
            assertNull(current.found(byBus()).change)
        }
    }

    @Test
    fun `confirming that there is no way left does not confirm other lines, which show once there is a way`() {
        val alerted = movedToBus.copy(change = movedToBus.change!!.copy(isTold = true))
        for (changed in listOf(alerted.found(null), alerted.leavingEarlier().found(null))) {
            assertEquals(alerted.change, changed.found(byBus()).change)

            follow(changed)
            show(current).getValue(gotIt).press()
            for (checked in listOf(current, current.found(null))) {
                assertButtons(show(checked), app.getString(R.string.alarm_stop_following))
            }

            val found = current.found(byBus())
            assertEquals(alerted.change, found.change)
            assertShows(show(found), "Victoria: Suspended", "Take the 73 instead")
        }
    }

    @Test
    fun `the old time is the latest that the user knew, unless that is the new one`() {
        val later = tube.leaveAt + 16.minutes
        val moved = tube.found(byBus(leaveAt = later))
        val lateArrival = tube.arrivesAt + 14.minutes
        for ((changed, old) in listOf(
            moved to tube.leaveAt,
            moved.found(byBus(leaveAt = later - 10.minutes)) to later,
            moved.found(byBus(leaveAt = tube.leaveAt)) to later,
            moved.found(byBus(leaveAt = later, arrivesAt = lateArrival)) to tube.leaveAt,
        )) {
            assertShows(show(changed), "Leave at ${clock(changed.leaveAt)}, not at ${clock(old)}")
        }
    }

    @Test
    fun `after another move the old time is still the latest that the user knew, without the causes of earlier lines`() {
        val lateArrival = tube.arrivesAt + 14.minutes
        val by14 = byBus(leaveAt = tube.leaveAt - 14.minutes).copy(rides = listOf(Ride("14", TransportMode.BUS, "14")))
        val by14Late = by14.copy(planned = by14.planned.copy(arrivesAt = lateArrival))
        val late = Cause(Cause.Kind.Late, "73")
        val closed = Cause(Cause.Kind.Stopped, "73", "Closed")
        for (moved in listOf(
            movedToBus.found(by14, closed),
            movedToBus.leavingEarlier().found(by14, closed),
            movedToBus.found(null).found(by14, closed),
            movedToBus.found(byBus(arrivesAt = lateArrival), late).found(by14Late, closed),
            movedToBus.found(by14, closed).found(by14Late, Cause(Cause.Kind.Late, "14")),
        )) {
            val texts = show(moved)
            assertShows(texts, "73: Closed", "Take the 14 instead")
            assertShows(texts, "Leave at ${clock(by14.leaveAt)}, not at ${clock(tube.leaveAt)}")
            for (gone in listOf(suspended, late, Cause(Cause.Kind.Moved, "73"))) {
                assertNull(texts[gone.text(app.resources)])
            }
        }
    }

    @Test
    fun `a late arrival that is undone is gone, also from under an earlier time that still holds`() {
        val known = movedToBus.copy(change = null)
        val (leaveAt, lateArrival) = known.leaveAt - 5.minutes to tube.arrivesAt + 14.minutes
        val late = Cause(Cause.Kind.Late, "73")
        val both = known.found(byBus(arrivesAt = lateArrival), late)
            .found(byBus(leaveAt, lateArrival), Cause(Cause.Kind.Moved, "73"))
        assertShows(show(both), late.text(app.resources), "73: you need to leave earlier")

        val texts = show(both.found(byBus(leaveAt)))
        assertShows(texts, "73: you need to leave earlier")
        assertNull(texts[late.text(app.resources)])
    }

    @Test
    fun `an earlier time or a late arrival that the user has not confirmed is back once a later change is undone`() {
        val known = movedToBus.copy(change = null)
        val at = known.leaveAt
        val lateArrival = tube.arrivesAt + 14.minutes
        val (early, late) = byBus(leaveAt = at - 5.minutes) to byBus(arrivesAt = lateArrival)
        val both = byBus(leaveAt = at - 5.minutes, arrivesAt = lateArrival)
        val earliest = byBus(leaveAt = at - 9.minutes)
        // The way that was not confirmed, what came after it, and how it is again.
        for ((first, next, again) in listOf(
            Triple(early, null, early),
            Triple(late, null, late),
            Triple(early, both, early),
            Triple(late, both, late),
            Triple(early, earliest, early),
        )) {
            val unconfirmed = known.found(first).let { it.copy(change = it.change!!.copy(isTold = true)) }
            val later = unconfirmed.found(next)
            assertTrue(later.change!!.kind != unconfirmed.change!!.kind || next == earliest)
            assertEquals(unconfirmed.change, later.found(again).change)

            follow(later)
            show(current).getValue(gotIt).press()
            assertButtons(show(current), app.getString(R.string.alarm_stop_following))
            assertEquals(unconfirmed.change.takeIf { next == null }, current.found(again).change)
        }
        assertNull("undone too", known.found(early).found(null).found(byBus()).change)
    }

    @Test
    fun `an earlier time found with a late arrival stays, without another alert, once the arrival is in time`() {
        val known = movedToBus.copy(change = null)
        val leaveAt = known.leaveAt - 5.minutes
        val both = known.found(byBus(leaveAt, tube.arrivesAt + 14.minutes), Cause(Cause.Kind.Late, "73"))
        assertEquals(Change.Kind.ArriveLate, both.change?.kind)

        val inTime = both.found(byBus(leaveAt))
        assertEquals(true, inTime.change?.isTold)
        assertShows(show(inTime), "73: you need to leave earlier", "Leave at ${clock(leaveAt)}, not at ${clock(known.leaveAt)}")
    }

    @Test
    fun `it says how old the plan is, and that the alarm may be late`() {
        val stale = movedToBus.copy(checkedAt = now - 12.minutes, triedAt = now)
        val texts = shown { ChangedPlanScreen(stale, stale.change!!, now, mayBeLate = true, {}, {}, {}, {}) }

        assertShows(texts, "Last checked 12 min ago", app.getString(R.string.alarm_not_allowed))
    }

    @Test
    fun `no way left says so, without a time to leave`() {
        val texts = show(tube.found(null))

        assertShows(texts, "Victoria: Suspended", "No way left to get to Work", app.getString(R.string.journey_still_checking))
        assertTrue("${texts.keys}", texts.keys.none { it.startsWith("Leave ") })
    }

    @Test
    fun `a walk all the way says so`() {
        val walk = byBus().copy(rides = emptyList(), steps = listOf(Step(null, tube.leaveAt, tube.arrivesAt, null, null)))

        assertShows(show(tube.found(walk)), "Walk instead")
    }

    @Test
    fun `while the alarm sounds its only button stops that, and the change stays`() {
        follow(movedToBus.copy(sound = Sound.Sounding))

        val texts = show(current)
        assertShows(texts, "Take the 73 instead")
        assertButtons(texts, stop)

        texts.getValue(stop).press()
        assertEquals(Sound.Stopped, current.sound)
        val silent = show(current)
        assertShows(silent, "Take the 73 instead")
        assertButtons(silent, gotIt, app.getString(R.string.journey_other_ways))
    }

    @Test
    fun `from the time to leave it says to leave now and what to take, with the button that stops the alarm`() {
        for (journey in listOf(movedToBus, movedToBus.leavingEarlier())) {
            val texts = show(journey.copy(leaveAt = now - 1.minutes, sound = Sound.Sounding))

            assertShows(texts, app.getString(R.string.alarm_leave_now), "Take the 73 instead")
            assertButtons(texts, stop)
        }
    }
}
