package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.suspendCancellableCoroutine
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_missed
import net.interstellarai.leavenow.alarm_not_allowed
import net.interstellarai.leavenow.journey_other_ways
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.ui.Words
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionForeground
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionNone
import platform.UserNotifications.UNNotificationInterruptionLevel.UNNotificationInterruptionLevelPassive
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import kotlin.coroutines.resume

private const val CHANGED = "changed"
private const val MISSED = "missed"
private const val OTHER_WAYS = "other_ways"

/** What the ids of a trip's alerts start with. */
private const val TRIP = "trip:"

/** Make it before the app has finished launching, or a tap that launches the app gets lost. */
class IphoneNotifications(private val words: Words, private val onOtherWays: () -> Unit) :
    ChangeNotification, TripAlertNotifications {
    private val center = UNUserNotificationCenter.currentNotificationCenter()

    /** Kept here, because the center does not keep it. */
    private val taps = object : NSObject(), UNUserNotificationCenterDelegateProtocol {
        /** Also while the app is open, as Android does. */
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) = withCompletionHandler(
            if (willPresentNotification.request.content.interruptionLevel == UNNotificationInterruptionLevelPassive) {
                UNNotificationPresentationOptionList
            } else {
                UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or
                    UNNotificationPresentationOptionSound
            },
        )

        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            didReceiveNotificationResponse: UNNotificationResponse,
            withCompletionHandler: () -> Unit,
        ) {
            if (didReceiveNotificationResponse.actionIdentifier == OTHER_WAYS) onOtherWays()
            withCompletionHandler()
        }
    }

    init {
        center.delegate = taps
    }

    /** The last one that this process has shown. */
    private var changed: ChangeAlert? = null

    override suspend fun showsChanged() = CHANGED in shownIds()

    /** Sounds, if it [isNew], as the phone's settings allow. */
    override fun showChanged(alert: ChangeAlert, isNew: Boolean) {
        // It would take the place of the one that may be sounding right now.
        if (!isNew && alert == changed) return
        changed = alert
        val otherWays = UNNotificationAction.actionWithIdentifier(
            OTHER_WAYS,
            words.text(Res.string.journey_other_ways),
            UNNotificationActionOptionForeground,
        )
        center.setNotificationCategories(
            setOf(
                UNNotificationCategory.categoryWithIdentifier(
                    CHANGED,
                    listOf(otherWays),
                    emptyList<String>(),
                    UNNotificationCategoryOptionNone,
                ),
            ),
        )
        val content = UNMutableNotificationContent().apply {
            setTitle(alert.title)
            setBody(alert.text)
            if (isNew) setSound(UNNotificationSound.defaultSound) else setInterruptionLevel(UNNotificationInterruptionLevelPassive)
            setCategoryIdentifier(CHANGED)
        }
        show(CHANGED, content)
    }

    override fun hideChanged() = center.removeDeliveredNotificationsWithIdentifiers(listOf(CHANGED))

    /** Of a journey whose alarm the user has not stopped, and why if alarms are not allowed. */
    fun showMissed(journey: FollowedJourney, isAllowed: Boolean) {
        val content = UNMutableNotificationContent().apply {
            setTitle(words.text(Res.string.alarm_missed))
            setBody(listOfNotNull(journey.destination, if (isAllowed) null else words.text(Res.string.alarm_not_allowed)).joinToString("\n"))
            setSound(UNNotificationSound.defaultSound)
        }
        show(MISSED, content)
    }

    /** Vibrates or sounds as the phone's settings say: an app cannot ask for the one without the other. */
    override fun showAlert(trip: ActiveTrip, alert: ActiveTrip.Alert) {
        val says = trip.tripAlert(alert, words) ?: return
        val content = UNMutableNotificationContent().apply {
            setTitle(says.title)
            says.text?.let(::setBody)
            setSound(UNNotificationSound.defaultSound)
        }
        show(idOf(trip, alert), content)
    }

    override suspend fun shownAlerts(trip: ActiveTrip): Set<ActiveTrip.Alert> {
        val shown = shownIds()
        return trip.possibleAlerts().filter { idOf(trip, it) in shown }.toSet()
    }

    override suspend fun hideAlertsExcept(trip: ActiveTrip?) {
        val keep = trip?.let { t -> t.possibleAlerts().filter(t::isCurrent).map { idOf(t, it) } }.orEmpty().toSet()
        val old = shownIds().filter { it.startsWith(TRIP) && it !in keep }
        if (old.isNotEmpty()) center.removeDeliveredNotificationsWithIdentifiers(old)
    }

    private suspend fun shownIds(): Set<String> = suspendCancellableCoroutine { answer ->
        center.getDeliveredNotificationsWithCompletionHandler { shown ->
            answer.resume(shown.orEmpty().mapNotNull { (it as? UNNotification)?.request?.identifier }.toSet())
        }
    }

    private fun idOf(trip: ActiveTrip, alert: ActiveTrip.Alert) =
        "$TRIP${trip.startedAt.toEpochMilliseconds()}:${alert.step}:${alert.moment}"

    private fun show(id: String, content: UNMutableNotificationContent) =
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(id, content, trigger = null)) {
            if (it != null) logWarning("IphoneNotifications", "Not shown: ${it.domain} ${it.code}")
        }
}
