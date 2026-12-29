package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.tfl.TransportMode

/** Reads the `saved_stop` table directly, because the app no longer has a DAO for it. */
internal fun LeaveNowDatabase.savedStopRows(): List<SavedStop> = buildList {
    openHelper.readableDatabase.query(
        "SELECT naptanId, name, latitude, longitude, mode, exactWalkSeconds, entryOverheadSeconds " +
            "FROM saved_stop ORDER BY name COLLATE NOCASE",
    ).use { cursor ->
        while (cursor.moveToNext()) {
            add(
                SavedStop(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getDouble(2),
                    cursor.getDouble(3),
                    TransportMode.valueOf(cursor.getString(4)),
                    if (cursor.isNull(5)) null else cursor.getInt(5),
                    cursor.getInt(6),
                ),
            )
        }
    }
}

/** Inserts a row into `saved_stop` directly, as an earlier version of the app did. */
internal fun LeaveNowDatabase.insertSavedStop(stop: SavedStop) {
    openHelper.writableDatabase.execSQL(
        "INSERT OR REPLACE INTO saved_stop VALUES (?, ?, ?, ?, ?, ?, ?)",
        arrayOf<Any?>(
            stop.naptanId,
            stop.name,
            stop.latitude,
            stop.longitude,
            stop.mode.name,
            stop.exactWalkSeconds,
            stop.entryOverheadSeconds,
        ),
    )
}
