package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.journey_other_ways
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.ui.Words
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionForeground
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionNone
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
import kotlin.coroutines.suspendCoroutine

private const val CHANGED = "changed"
private const val OTHER_WAYS = "other_ways"

/** What the ids of a trip's alerts start with. */
private const val TRIP = "trip:"

/** Make it before the app has finished launching, or a tap that launches the app gets lost. */
class IphoneNotifications(private val words: Words, private val onOtherWays: () -> Unit) {
    private val center = UNUserNotificationCenter.currentNotificationCenter()

    /** Kept here, because the center does not keep it. */
    private val taps = object : NSObject(), UNUserNotificationCenterDelegateProtocol {
        /** Also while the app is open, as Android does. */
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) = withCompletionHandler(
            UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or
                UNNotificationPresentationOptionSound,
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

    /** In place of an earlier one. Sounds as the phone's settings allow. */
    fun showChanged(alert: ChangeAlert) {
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
            setSound(UNNotificationSound.defaultSound)
            setCategoryIdentifier(CHANGED)
        }
        show(CHANGED, content)
    }

    fun hideChanged() = center.removeDeliveredNotificationsWithIdentifiers(listOf(CHANGED))

    /** Vibrates or sounds as the phone's settings say: an app cannot ask for the one without the other. */
    fun showAlert(trip: ActiveTrip, alert: ActiveTrip.Alert) {
        val says = trip.tripAlert(alert, words) ?: return
        val content = UNMutableNotificationContent().apply {
            setTitle(says.title)
            says.text?.let(::setBody)
            setSound(UNNotificationSound.defaultSound)
        }
        show(idOf(trip, alert), content)
    }

    suspend fun shownAlerts(trip: ActiveTrip): Set<ActiveTrip.Alert> {
        val shown = shownIds()
        return trip.possibleAlerts().filter { idOf(trip, it) in shown }.toSet()
    }

    suspend fun hideAlertsExcept(trip: ActiveTrip?) {
        val keep = trip?.let { t -> t.possibleAlerts().filter(t::isCurrent).map { idOf(t, it) } }.orEmpty().toSet()
        val old = shownIds().filter { it.startsWith(TRIP) && it !in keep }
        if (old.isNotEmpty()) center.removeDeliveredNotificationsWithIdentifiers(old)
    }

    private suspend fun shownIds(): Set<String> = suspendCoroutine { answer ->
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
