package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.tfl.Departure.Status
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Instant

class DeparturesTest {
    private fun predictions(json: String, mode: TransportMode) =
        tflJson.decodeFromString<List<Prediction>>(json).toDepartures(mode)

    private fun departures(fixture: String, lineName: String) =
        tflJson.decodeFromString<List<ArrivalDeparture>>(fixture(fixture)).toDepartures(lineName)

    private fun at(time: String) = Instant.parse("2026-12-22T${time}Z")

    @Test
    fun `buses have a line and destination, and no platform`() {
        val buses = predictions(fixture("arrivals-bus"), TransportMode.BUS)

        assertEquals(9, buses.size)
        assertEquals(Departure(listOf("87"), "Aldwych", emptyList(), at("07:23:47")), buses.first())
    }

    @Test
    fun `a DLR train listed for two platforms is one departure`() {
        val trains = predictions(fixture("arrivals-dlr"), TransportMode.DLR)

        assertEquals(8, trains.size)
        assertEquals(
            Departure(listOf("DLR"), "Bank", listOf("Platform 5", "Platform 6"), at("07:26:19")),
            trains.filter { it.destination == "Bank" }[1],
        )
    }

    @Test
    fun `trains that share the vehicle ID 000 are merged only across platforms`() {
        val trains = predictions(fixture("arrivals-tube-vehicle-000"), TransportMode.TUBE)

        assertEquals(listOf("07:21:03", "07:23:51", "07:35:21", "07:38:21").map(::at), trains.map { it.time })
        assertEquals(listOf(1, 2, 2, 2), trains.map { it.platforms.size })
    }

    @Test
    fun `two trains due at once on one platform stay two`() {
        val trains = predictions(fixture("arrivals-tube"), TransportMode.TUBE)

        assertEquals(2, trains.count { it.destination == "Morden via Bank" && it.time == at("07:22:26") })
    }

    @Test
    fun `one train listed under two lines is one departure`() {
        fun row(line: String, vehicle: String, time: String) =
            """{"lineName":"$line","vehicleId":"$vehicle","platformName":"Platform 2","expectedArrival":"2026-12-22T${time}Z"}"""

        val trains = predictions(
            "[${row("Metropolitan", "205", "07:30:00")},${row("Hammersmith & City", "205", "07:30:02")}," +
                "${row("Circle", "206", "07:30:02")}]",
            TransportMode.TUBE,
        )

        assertEquals(listOf(listOf("Metropolitan", "Hammersmith & City"), listOf("Circle")), trains.map { it.lines })
        assertEquals(null, trains.first().destination)
    }

    @Test
    fun `trains that end here are left out and a cancelled one is marked`() {
        val trains = departures("departures-overground", "Windrush")

        assertEquals(16, trains.size)
        assertEquals(
            listOf(
                Departure(listOf("Windrush"), "Crystal Palace", listOf("Platform 1"), at("07:36:00"), Status.Cancelled),
            ),
            trains.filter { it.status != Status.Expected },
        )
    }

    @Test
    fun `a delayed train without an estimate keeps its scheduled time and says so`() {
        val trains = departures("departures-elizabeth-terminus", "Elizabeth line")

        assertEquals(
            listOf(
                Departure(listOf("Elizabeth line"), "Reading", listOf("Platform 4"), at("07:18:00"), Status.NoEstimate),
            ),
            trains.filter { it.status != Status.Expected },
        )
        assertEquals(5, trains.size)
    }

    @Test
    fun `an unknown platform is left out`() {
        val row = """[{"platformName":"Platform Unknown","scheduledTimeOfDeparture":"2026-12-22T08:00:00Z"}]"""

        val train = tflJson.decodeFromString<List<ArrivalDeparture>>(row).toDepartures("Weaver").single()

        assertEquals(emptyList<String>(), train.platforms)
    }
}
