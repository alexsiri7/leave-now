package net.interstellarai.leavenow.update

import android.app.Activity
import android.util.Log
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/**
 * Offers the newer version that Google Play has, which downloads while the app stays in use. Installing it ends the
 * app, so while an alarm is set nothing is asked and nothing can be installed. When Play has no update for this copy
 * of the app, or gives no answer, nothing is offered.
 */
class AppUpdate(private val play: AppUpdateManager, private val alarmIsSet: StateFlow<Boolean>) {
    private val isDownloaded = MutableStateFlow(false)
    private var offered = false

    /** True while a newer version is downloaded and may be installed. */
    val isReady: Flow<Boolean> = combine(isDownloaded, alarmIsSet) { downloaded, alarm -> downloaded && !alarm }

    init {
        play.registerListener {
            when (it.installStatus()) {
                InstallStatus.DOWNLOADED -> isDownloaded.value = true
                // Play drops the download, so there is nothing left to install.
                InstallStatus.FAILED -> isDownloaded.value = false
            }
        }
    }

    /**
     * Call whenever the app is opened. Asks the user at most once in each process, because closing Play's question
     * opens the app again.
     */
    fun check(activity: Activity) {
        play.appUpdateInfo
            .addOnSuccessListener { info ->
                when {
                    info.installStatus() == InstallStatus.DOWNLOADED -> isDownloaded.value = true
                    // Read only now, because an alarm may have been set while Play was answering.
                    !alarmIsSet.value && !offered && info.isOnOffer -> offer(info, activity)
                }
            }
            .addOnFailureListener { Log.i(TAG, "Play has no answer about updates", it) }
    }

    /** Restarts the app on the new version. */
    fun install() {
        if (alarmIsSet.value) return
        play.completeUpdate().addOnFailureListener { Log.w(TAG, "The update was not installed", it) }
    }

    private fun offer(info: AppUpdateInfo, activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        offered = true
        play.startUpdateFlow(info, activity, AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE))
            .addOnFailureListener { Log.w(TAG, "Play did not offer the update", it) }
    }

    private val AppUpdateInfo.isOnOffer: Boolean
        get() = updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
            isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)

    private companion object {
        const val TAG = "AppUpdate"
    }
}
