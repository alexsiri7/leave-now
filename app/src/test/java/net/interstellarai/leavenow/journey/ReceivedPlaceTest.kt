package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.journey.ReceivedPlace.Position
import net.interstellarai.leavenow.journey.ReceivedPlace.Text
import net.interstellarai.leavenow.location.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceivedPlaceTest {
    private val pin = Coordinates(51.5, -0.1)

    private fun assertReceived(vararg expected: Pair<String, ReceivedPlace?>) {
        for ((uri, place) in expected) assertEquals(uri, place, receivedLocation(uri))
    }

    @Test
    fun `a position is used, under its label or else its coordinates`() = assertReceived(
        "geo:51.5,-0.1" to Position("51.500000, -0.100000", pin),
        "GEO:51.5,-0.1,20;u=35?z=11" to Position("51.500000, -0.100000", pin),
        "geo:0,0?q=51.5,-0.1" to Position("51.500000, -0.100000", pin),
        "geo:0,0?z=3&q=51.5,-0.1(The+Gym)" to Position("The Gym", pin),
        "geo:0,0?q=51.5%2C-0.1%20(The%20Gym%20(new))" to Position("The Gym (new)", pin),
        "geo:51.5,-0.1?q=The%20Gym" to Position("The Gym", pin),
    )

    @Test
    fun `the pin counts, not the centre of the map around it`() =
        assertReceived("geo:51.6,-0.2?q=51.5,-0.1(The Gym)" to Position("The Gym", pin))

    @Test
    fun `an address is searched for, encoded or not`() = assertReceived(
        "geo:0,0?q=10+Downing+St%2C%20London%0ASW1A%202AA" to Text("10 Downing St, London, SW1A 2AA"),
        "geo:0,0?q=Flat #3, 50% House" to Text("Flat #3, 50% House"),
        "geo:0.0,-0.0?q=Caf%C3%A9" to Text("Café"),
    )

    @Test
    fun `what is no position on Earth is not used as one`() = assertReceived(
        "geo:0,0?q=0,0(10 High St)" to Text("10 High St"),
        "geo:91,0?q=High St" to Text("High St"),
        "geo:NaN,1?q=High St" to Text("High St"),
        "geo:0,0?q=51.5,-181(High St)" to Text("High St"),
        "geo:51.5?q=High St" to Text("High St"),
        "geo:0,0" to null,
        "geo:0,0?q=" to null,
        "geo:0,0?q=%0A%20" to null,
        "geo:" to null,
        "https://example.com/?q=High St" to null,
    )

    @Test
    fun `text is put on one line, without what cannot be typed`() {
        assertEquals(Text("The Gym, 12 High St, NW5 9ZZ"), receivedText(" The Gym\r\n12  High\tSt,\n\n NW5\u00a09ZZ\u0000\n"))
        assertEquals(Text("Gym"), receivedText("Gym\ud83d"))
        assertNull(receivedText(" \n\u0007,"))
    }

    @Test
    fun `text and labels have a limit, which leaves no half of a character`() {
        val name = "x".repeat(199)
        assertEquals(Text(name, isCut = true), receivedText("$name\ud83d\ude00" + "y".repeat(5000)))
        assertEquals(Text(name + "x"), receivedText("${name}x\n"))
        assertReceived("geo:0,0?q=${name}xy" to Text(name + "x", isCut = true))
        assertReceived("geo:0,0?q=51.5,-0.1($name${"x".repeat(5000)})" to Position(name + "x", pin))
    }
}
