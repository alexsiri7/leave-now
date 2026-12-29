package net.interstellarai.leavenow.journey

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.ChosenTime.Kind.LeaveAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeFormTest {
    private fun read(date: String, time: String) = TimeForm(LeaveAt, date, time).toChosenTime()?.at

    @Test
    fun `a date and an hour are read with and without a zero in front`() {
        val expected = LocalDateTime(2027, 1, 5, 7, 5)
        assertEquals(expected, read("5/1/2027", "7:05"))
        assertEquals(expected, read(" 05/01/2027 ", " 07:05 "))
    }

    @Test
    fun `what is no date or time is not read`() {
        for (date in listOf("", "31/2/2027", "29/2/2027", "5/13/2027", "0/1/2027", "5/1/27", "5/1", "5-1-2027")) {
            assertNull(date, read(date, "7:05"))
        }
        for (time in listOf("", "24:00", "7:60", "7:5", "7", "7:05:00", "-7:05")) assertNull(time, read("5/1/2027", time))
    }

    @Test
    fun `a chosen time is shown as it would be typed`() {
        val chosen = ChosenTime(LeaveAt, LocalDateTime(2027, 1, 5, 7, 5))
        assertEquals(TimeForm(LeaveAt, "5/1/2027", "7:05"), TimeForm(chosen))
        assertEquals("07:05", LocalTime(7, 5).toEntered())
    }
}
