package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatus
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** What the user allows the alarm and the alerts to do. The iPhone tells only later, so this keeps its last answer. */
class IphonePermissions(private val kit: AlarmKeeper) {
    data class Answers(val missing: Set<AlarmPermission>, val canAsk: Set<AlarmPermission>)

    private var notifications: UNAuthorizationStatus = UNAuthorizationStatusNotDetermined
    private val mutableAnswers = MutableStateFlow(answers())
    val answers: StateFlow<Answers> = mutableAnswers.asStateFlow()

    /** Call it as the app opens, because the user can have changed them in the iPhone's settings. */
    fun read() = UNUserNotificationCenter.currentNotificationCenter().getNotificationSettingsWithCompletionHandler {
        val status = it?.authorizationStatus ?: return@getNotificationSettingsWithCompletionHandler
        dispatch_async(dispatch_get_main_queue()) {
            notifications = status
            mutableAnswers.value = answers()
        }
    }

    fun ask(permission: AlarmPermission) = when (permission) {
        AlarmPermission.Notifications -> UNUserNotificationCenter.currentNotificationCenter()
            .requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ -> read() }
        AlarmPermission.ExactAlarms -> kit.ask(::read)
    }

    private fun answers() = Answers(
        missing = buildSet {
            if (notifications != UNAuthorizationStatusAuthorized) add(AlarmPermission.Notifications)
            if (!kit.isAllowed) add(AlarmPermission.ExactAlarms)
        },
        canAsk = buildSet {
            if (notifications == UNAuthorizationStatusNotDetermined) add(AlarmPermission.Notifications)
            if (kit.canAsk) add(AlarmPermission.ExactAlarms)
        },
    )
}
