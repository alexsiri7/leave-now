package net.interstellarai.leavenow.alarm

/** The phone's notifications of a trip's alerts. */
interface TripAlertNotifications {
    /** Those that the user has not dismissed. */
    suspend fun shownAlerts(trip: ActiveTrip): Set<ActiveTrip.Alert>

    fun showAlert(trip: ActiveTrip, alert: ActiveTrip.Alert)

    /** Hides those of any other trip too, and all for null. */
    suspend fun hideAlertsExcept(trip: ActiveTrip?)
}

/** Shows each alert of a trip once, and hides it once it no longer holds. */
class TripAlerts(private val notifications: TripAlertNotifications) {
    private var alerted: ActiveTrip? = null

    /** Call it once the trip of an earlier process has been read, or alerts that outlived that process fire again. */
    suspend fun takeUp(alarms: Alarms) {
        (alarms.current.value as? ActiveTrip)?.let { trip ->
            val shown = notifications.shownAlerts(trip)
            alarms.changeTrip(trip.startedAt) { it.copy(alerts = it.alerts + shown) }
        }
        alerted = alarms.current.value as? ActiveTrip
    }

    /** Call it with each change of the [trip], and with null once there is none. */
    suspend fun show(trip: ActiveTrip?) {
        val previous = alerted?.takeIf { it.startedAt == trip?.startedAt }?.alerts.orEmpty()
        if (trip != null) for (alert in trip.alerts - previous) notifications.showAlert(trip, alert)
        alerted = trip
        notifications.hideAlertsExcept(trip)
    }
}
