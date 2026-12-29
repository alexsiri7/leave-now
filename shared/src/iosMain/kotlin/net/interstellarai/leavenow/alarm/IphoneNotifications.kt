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

private const val CHANGED = "changed"
private const val OTHER_WAYS = "other_ways"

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
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(CHANGED, content, trigger = null)) {
            if (it != null) logWarning("IphoneNotifications", "Not shown: ${it.domain} ${it.code}")
        }
    }

    fun hideChanged() = center.removeDeliveredNotificationsWithIdentifiers(listOf(CHANGED))
}
