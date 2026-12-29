package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.location.Coordinates

/** A place from another app, which can hold anything. Do not log it. */
sealed interface ReceivedPlace {
    /** To search for. When it [isCut], what is missing could name another place. */
    data class Text(val text: String, val isCut: Boolean = false) : ReceivedPlace

    data class Position(val name: String, val coordinates: Coordinates) : ReceivedPlace
}
