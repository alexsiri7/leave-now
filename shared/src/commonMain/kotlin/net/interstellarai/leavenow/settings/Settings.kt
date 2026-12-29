package net.interstellarai.leavenow.settings

import kotlin.jvm.JvmInline

const val DEFAULT_BUFFER_SECONDS = 60

/** [storedId] names the profile in saved settings, so changing one loses what the user chose. */
enum class PaceProfile(val storedId: String, val defaultMetresPerSecond: Double) {
    Normal("normal", 1.45),
    Brisk("brisk", 1.75),
    Leisurely("leisurely", 1.15),
}

/** Prints as hidden so that logging [Settings] cannot reveal it. */
@JvmInline
value class TflKey(val value: String) {
    override fun toString() = "TflKey(hidden)"
}

data class Settings(
    val metresPerSecond: Map<PaceProfile, Double>,
    val activeProfile: PaceProfile,
    val bufferSeconds: Int,
    val tflKey: TflKey?,
) {
    val activeMetresPerSecond get() = metresPerSecond.getValue(activeProfile)
}

/** From what is stored. The default stands in for what is missing, or what this version does not accept. */
fun settingsOf(
    metresPerSecond: (PaceProfile) -> Double?,
    activePace: String?,
    bufferSeconds: Int?,
    tflKey: TflKey?,
) = Settings(
    metresPerSecond = PaceProfile.entries.associateWith { profile ->
        metresPerSecond(profile)?.takeIf { it in ACCEPTED_METRES_PER_SECOND } ?: profile.defaultMetresPerSecond
    },
    activeProfile = PaceProfile.entries.find { it.storedId == activePace } ?: PaceProfile.Normal,
    bufferSeconds = bufferSeconds?.takeIf { it in ACCEPTED_BUFFER_SECONDS } ?: DEFAULT_BUFFER_SECONDS,
    tflKey = tflKey,
)
