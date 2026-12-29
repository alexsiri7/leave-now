package net.interstellarai.leavenow.stops

import android.database.sqlite.SQLiteDatabase

/** Spelled out, not built from today's code: phones already hold databases in exactly this form. */
fun SQLiteDatabase.createVersion1() {
    execSQL(
        "CREATE TABLE `saved_stop` (`naptanId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `mode` TEXT NOT NULL, " +
            "`exactWalkSeconds` INTEGER, `entryOverheadSeconds` INTEGER NOT NULL, PRIMARY KEY(`naptanId`))",
    )
    version = 1
}
