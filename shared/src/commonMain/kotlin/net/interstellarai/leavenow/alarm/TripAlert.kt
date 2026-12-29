package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.trip_get_off
import net.interstellarai.leavenow.trip_leaves_from
import net.interstellarai.leavenow.trip_next_ride
import net.interstellarai.leavenow.ui.Words

/** What the user is told at one of the moments of a trip. */
data class TripAlert(val title: String, val text: String?)

/** Null for a next ride at a step that has none. */
fun ActiveTrip.tripAlert(alert: ActiveTrip.Alert, words: Words): TripAlert? {
    val step = stepsNow()[alert.step]
    return when (alert.moment) {
        ActiveTrip.Alert.Moment.GetOff -> TripAlert(words.text(Res.string.trip_get_off, step.to ?: destination), text = null)
        ActiveTrip.Alert.Moment.NextRide -> TripAlert(
            words.text(Res.string.trip_next_ride, step.ride?.name ?: return null),
            step.from?.let { words.text(Res.string.trip_leaves_from, it, words.clockTime(step.startsAt)) },
        )
    }
}

/** Those that it can raise, whether it has or not. */
fun ActiveTrip.possibleAlerts(): List<ActiveTrip.Alert> =
    steps.indices.flatMap { step -> ActiveTrip.Alert.Moment.entries.map { ActiveTrip.Alert(it, step) } }
