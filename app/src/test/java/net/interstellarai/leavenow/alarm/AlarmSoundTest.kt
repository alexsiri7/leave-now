package net.interstellarai.leavenow.alarm

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Looper
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowToneGenerator
import org.robolectric.shadows.util.DataSource
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmSoundTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val audio = shadowOf(app.getSystemService(AudioManager::class.java))
    private val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)
    private val source = DataSource.toDataSource(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
    private var player: MediaPlayer? = null

    private val tones get() = ShadowToneGenerator.getPlayedTones().map { it.type() }
    private val isReleased get() = shadowOf(player!!).state == ShadowMediaPlayer.State.END

    @Before
    fun capturePlayer() = ShadowMediaPlayer.setCreateListener { created, _ -> player = created }

    private fun playingAlarm(): AlarmSound {
        ShadowMediaPlayer.addMediaInfo(source, ShadowMediaPlayer.MediaInfo(1_000, 0))
        return AlarmSound(app).also {
            it.start()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `the alarm sound loops as an alarm until stopped`() {
        val sound = playingAlarm()

        assertTrue(player!!.isPlaying)
        assertTrue(player!!.isLooping)
        assertEquals(AudioAttributes.USAGE_ALARM, audio.lastAudioFocusRequest.audioFocusRequest.audioAttributes.usage)
        assertTrue(vibrator.isVibrating)
        assertEquals(emptyList<Int>(), tones)

        sound.stop()
        assertTrue(isReleased)
        assertFalse(vibrator.isVibrating)
    }

    @Test
    fun `a tone plays when the alarm sound cannot be loaded`() {
        // Each replaces the one before it.
        val failures = listOf(
            { ShadowMediaPlayer.addException(source, IOException()) },
            { ShadowMediaPlayer.addException(source, SecurityException()) },
        )
        for ((index, fail) in failures.withIndex()) {
            fail()
            val played = tones.size
            val sound = AlarmSound(app)

            sound.start()

            assertEquals("failure $index", listOf(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK), tones.drop(played))
            assertTrue("failure $index", vibrator.isVibrating)
            sound.stop()
        }
    }

    @Test
    fun `a tone takes over when the player fails later`() {
        val sound = playingAlarm()

        shadowOf(player!!).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK), tones)
        assertTrue(isReleased)
        assertTrue(vibrator.isVibrating)

        sound.stop()
        assertFalse(vibrator.isVibrating)
    }
}
