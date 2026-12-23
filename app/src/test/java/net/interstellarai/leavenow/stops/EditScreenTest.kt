package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditScreenTest {
    private val stop = SavedStop(
        naptanId = "940GZZLUCYF",
        name = "Work",
        latitude = 51.5035,
        longitude = -0.0187,
        mode = TransportMode.TUBE,
        exactWalkSeconds = 240,
        entryOverheadSeconds = 90,
    )
    private val edit = Screen.Edit(Screen.Saved, stop, direction = null, savedMode = stop.mode)

    @Test
    fun `edited fields are saved, with spaces around them dropped`() {
        val edited = edit.copy(name = " Office ", exactWalkSeconds = " 0 ", entryOverheadSeconds = " 3600 ")

        assertEquals(
            stop.copy(name = "Office", exactWalkSeconds = 0, entryOverheadSeconds = 3600),
            edited.toSavedStop(),
        )
    }

    @Test
    fun `a blank name is refused`() {
        listOf("", "  ").forEach {
            val edited = edit.copy(name = it)
            assertFalse("'$it'", edited.nameIsValid)
            assertNull("'$it'", edited.toSavedStop())
        }
    }

    @Test
    fun `seconds that are not whole numbers from 0 to 3600 are refused`() {
        listOf("-1", "3601", "1.5", "soon").forEach {
            val exactWalk = edit.copy(exactWalkSeconds = it)
            assertFalse(it, exactWalk.exactWalkIsValid)
            assertNull(it, exactWalk.toSavedStop())

            val entryOverhead = edit.copy(entryOverheadSeconds = it)
            assertFalse(it, entryOverhead.entryOverheadIsValid)
            assertNull(it, entryOverhead.toSavedStop())
        }
    }

    @Test
    fun `a blank exact walk time is saved as none`() {
        val edited = edit.copy(exactWalkSeconds = " ")

        assertTrue(edited.exactWalkIsValid)
        assertEquals(stop.copy(exactWalkSeconds = null), edited.toSavedStop())
    }

    @Test
    fun `a blank entry overhead is refused`() {
        val edited = edit.copy(entryOverheadSeconds = " ")

        assertFalse(edited.entryOverheadIsValid)
        assertNull(edited.toSavedStop())
    }
}
