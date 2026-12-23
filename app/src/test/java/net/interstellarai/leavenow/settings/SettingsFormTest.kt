package net.interstellarai.leavenow.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFormTest {
    private val form = SettingsForm(
        mapOf(PaceProfile.Normal to "1.45", PaceProfile.Brisk to "1.75", PaceProfile.Leisurely to "1.15"),
        PaceProfile.Normal,
        bufferSeconds = "60",
    )

    private fun savedSpeed(typed: String) =
        form.copy(metresPerSecond = form.metresPerSecond + (PaceProfile.Normal to typed))
            .toSettings(key = "")?.activeMetresPerSecond

    private fun savedBuffer(typed: String) = form.copy(bufferSeconds = typed).toSettings(key = "")?.bufferSeconds

    @Test
    fun `speeds from 0,5 to 3 are accepted with a point or a comma`() {
        assertEquals(0.5, savedSpeed("0.5"))
        assertEquals(3.0, savedSpeed("3"))
        assertEquals(1.6, savedSpeed(" 1,6 "))
    }

    @Test
    fun `speeds outside the range or unreadable are refused`() {
        listOf("0.49", "3.01", "145", "-1", "", "fast", "NaN").forEach { assertNull(it, savedSpeed(it)) }
    }

    @Test
    fun `buffers from 0 to 600 whole seconds are accepted`() {
        assertEquals(0, savedBuffer("0"))
        assertEquals(600, savedBuffer("600"))
        listOf("-1", "601", "1.5", "").forEach { assertNull(it, savedBuffer(it)) }
    }

    @Test
    fun `the form is valid only while every field is`() {
        assertTrue(form.isValid)
        assertFalse(form.copy(bufferSeconds = "601").isValid)
        PaceProfile.entries.forEach {
            assertFalse(form.copy(metresPerSecond = form.metresPerSecond + (it to "145")).isValid)
        }
    }

    @Test
    fun `a blank key is no key and spaces around one are dropped`() {
        assertNull(form.toSettings(key = "  ")!!.tflKey)
        assertEquals(TflKey("example"), form.toSettings(key = " example ")!!.tflKey)
    }
}
