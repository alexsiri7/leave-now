package net.interstellarai.leavenow

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * The global settings that tell `FakeTfl` what to answer, and how their values are written. The fake reads them, and the
 * unit tests and `:device-tests` write them, so all three compile this.
 */
internal object FakeTflSettings {
    const val OFFLINE = "offline"
    const val POSITION = "position"
    const val BUSES = "buses"
    const val WAY = "way"
    const val NO_PATH = "no_path"
    const val ARRIVAL_BEFORE_BUFFER = "arrival_before_buffer"

    fun answer(stopId: String) = "answer_$stopId"

    /** The name under which Android keeps the setting. */
    fun key(setting: String) = "leave_now_test_$setting"

    fun position(latitude: Double, longitude: Double) = "$latitude,$longitude"

    /** As a line and how many seconds away it is. */
    fun buses(vararg buses: Pair<String, Int>): String {
        val now = System.currentTimeMillis()
        return buses.joinToString(",") { (line, seconds) -> "$line@${now + seconds * 1000L}" }
    }

    /** Times are London's. */
    fun way(bus: String, walkSeconds: Long, departsAt: LocalDateTime, arriveAt: LocalDateTime): String {
        val times = listOf(departsAt, arriveAt).joinToString("/") { "${it.truncatedTo(ChronoUnit.SECONDS)}" }
        return "$bus/$walkSeconds/$times"
    }
}
