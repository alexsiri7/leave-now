package net.interstellarai.leavenow.settings

/** Wide enough for very slow walking and for a run, but not for a slip such as 145 for 1.45. */
val ACCEPTED_METRES_PER_SECOND = 0.5..3.0
val ACCEPTED_BUFFER_SECONDS = 0..600

/** Settings as typed. The TfL key is left out: it stays in the secure field's own state. */
data class SettingsForm(
    val metresPerSecond: Map<PaceProfile, String>,
    val activeProfile: PaceProfile,
    val bufferSeconds: String,
    val showErrors: Boolean = false,
    val keyNotStored: Boolean = false,
    /** The last try to save them failed, for a reason other than the key. */
    val notStored: Boolean = false,
) {
    constructor(settings: Settings) : this(
        metresPerSecond = settings.metresPerSecond.mapValues { (_, speed) -> speed.toString() },
        activeProfile = settings.activeProfile,
        bufferSeconds = settings.bufferSeconds.toString(),
    )

    val bufferIsValid get() = parsedBuffer() != null

    fun speedIsValid(profile: PaceProfile) = parsedSpeed(profile) != null

    /** The settings as edited, or null while a field is invalid. */
    fun toSettings(key: String): Settings? = Settings(
        metresPerSecond = PaceProfile.entries.associateWith { parsedSpeed(it) ?: return null },
        activeProfile = activeProfile,
        bufferSeconds = parsedBuffer() ?: return null,
        tflKey = key.trim().takeIf(String::isNotEmpty)?.let(::TflKey),
    )

    private fun parsedSpeed(profile: PaceProfile): Double? =
        metresPerSecond.getValue(profile).trim().replace(',', '.').toDoubleOrNull()
            ?.takeIf { it in ACCEPTED_METRES_PER_SECOND }

    private fun parsedBuffer(): Int? = bufferSeconds.trim().toIntOrNull()?.takeIf { it in ACCEPTED_BUFFER_SECONDS }
}
