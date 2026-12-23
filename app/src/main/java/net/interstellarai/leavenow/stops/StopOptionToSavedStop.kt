package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.tfl.StopOption

/** An ID that is already saved keeps the user's name and times, since saving replaces that stop. */
internal fun StopOption.toSavedStop(existing: SavedStop?) = SavedStop(
    naptanId = naptanId,
    name = existing?.name ?: defaultName,
    latitude = latitude,
    longitude = longitude,
    mode = mode,
    exactWalkSeconds = existing?.exactWalkSeconds,
    entryOverheadSeconds = existing?.entryOverheadSeconds ?: mode.defaultEntryOverheadSeconds,
)

/** The saved list shows only name and mode, so the name has to tell the directions apart. */
private val StopOption.defaultName get() = listOfNotNull(stopName, direction).joinToString()
