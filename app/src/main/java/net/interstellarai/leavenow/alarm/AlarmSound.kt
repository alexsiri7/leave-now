package net.interstellarai.leavenow.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import java.io.IOException

private val ALARM = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ALARM)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .build()

/** Sounds and vibrates as an alarm, which a silenced ringer does not mute. For the main thread only. */
class AlarmSound(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(ALARM)
        .build()

    private var on = false
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null

    /** Goes on until [stop]. */
    fun start() {
        if (on) return
        on = true
        audio.requestAudioFocus(focus)
        vibrate()
        playAlarmSound()
    }

    fun stop() {
        if (!on) return
        on = false
        releasePlayer()
        tone?.release()
        tone = null
        vibrator.cancel()
        audio.abandonAudioFocusRequest(focus)
    }

    @Suppress("DEPRECATION") // The overload that replaces it needs Android 13.
    private fun vibrate() =
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 500), 0), ALARM)

    private fun playAlarmSound() {
        val player = MediaPlayer().also { this.player = it }
        player.setAudioAttributes(ALARM)
        player.isLooping = true
        player.setOnPreparedListener { it.start() }
        player.setOnErrorListener { _, what, extra ->
            playTone("error $what, $extra")
            true
        }
        try {
            player.setDataSource(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
            player.prepareAsync()
        } catch (e: IOException) { // Also when the user has chosen no alarm sound.
            playTone(e)
        } catch (e: SecurityException) {
            playTone(e)
        }
    }

    private fun playTone(insteadBecause: Any) {
        Log.w("AlarmSound", "Playing a tone, because the alarm sound failed: $insteadBecause")
        releasePlayer()
        tone = try {
            ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME)
                .apply { startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK) }
        } catch (e: RuntimeException) { // How it reports that it got no audio track.
            Log.e("AlarmSound", "Only vibrating", e)
            null
        }
    }

    private fun releasePlayer() {
        player?.release()
        player = null
    }
}
