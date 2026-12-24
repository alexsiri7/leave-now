package net.interstellarai.leavenow.update

import android.app.Activity
import android.util.Log
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Offers the newer version that Google Play has, which downloads while the app stays in use. Only an app that Play
 * installed gets one: for any other, Play's answer is an error, and nothing is offered.
 */
class AppUpdate(private val play: AppUpdateManager) {
    private val mutableIsReady = MutableStateFlow(false)
    private var offered = false

    /** True once a newer version is downloaded, and only [install] is left to do. */
    val isReady: StateFlow<Boolean> = mutableIsReady.asStateFlow()

    init {
        play.registerListener { if (it.installStatus() == InstallStatus.DOWNLOADED) mutableIsReady.value = true }
    }

    /**
     * Call whenever the app is opened. Asks the user at most once in each process, because closing Play's question
     * opens the app again.
     */
    fun check(activity: Activity, mayAsk: Boolean) {
        play.appUpdateInfo
            .addOnSuccessListener { info ->
                when {
                    info.installStatus() == InstallStatus.DOWNLOADED -> mutableIsReady.value = true
                    mayAsk && !offered && info.isOnOffer -> offer(info, activity)
                }
            }
            .addOnFailureListener { Log.i(TAG, "Play has no answer about updates", it) }
    }

    /** Restarts the app on the new version. */
    fun install() {
        mutableIsReady.value = false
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
