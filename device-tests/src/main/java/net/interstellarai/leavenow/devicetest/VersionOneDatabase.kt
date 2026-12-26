package net.interstellarai.leavenow.devicetest

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A stop as the app stored it before it had saved places. */
class VersionOneStop(
    val id: String,
    val name: String,
    val position: Position,
    val exactWalkSeconds: Int?,
    val overheadSeconds: Int,
) {
    /** As in [Phone.savedFields]. */
    val fields get() = listOf(name, exactWalkSeconds?.toString().orEmpty(), "$overheadSeconds")
}

/** Made from the schema of version 1 in `app/schemas`, which this module has among its assets. */
fun versionOneDatabase(stops: List<VersionOneStop>): File {
    val context = InstrumentationRegistry.getInstrumentation().context
    val schema = context.assets.open("net.interstellarai.leavenow.stops.LeaveNowDatabase/1.json").use {
        JSONObject(it.reader().readText()).getJSONObject("database")
    }
    val file = File(context.cacheDir, "version-1.db").apply { SQLiteDatabase.deleteDatabase(this) }
    SQLiteDatabase.openOrCreateDatabase(file, null).use { database ->
        val table = schema.getJSONArray("entities").getJSONObject(0)
        database.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
        schema.getJSONArray("setupQueries").strings().forEach(database::execSQL)
        for (stop in stops) {
            database.execSQL(
                """
                    INSERT INTO saved_stop
                    (naptanId, name, latitude, longitude, mode, exactWalkSeconds, entryOverheadSeconds)
                    VALUES (?, ?, ?, ?, 'BUS', ?, ?)
                """,
                arrayOf<Any?>(
                    stop.id, stop.name, stop.position.latitude, stop.position.longitude, stop.exactWalkSeconds,
                    stop.overheadSeconds,
                ),
            )
        }
        database.version = 1
    }
    return file
}

private fun JSONArray.strings() = List(length(), ::getString)
