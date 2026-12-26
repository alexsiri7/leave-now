package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.tfl.Departure.Status
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Instant

class DeparturesTest {
    private fun predictions(json: String, mode: TransportMode) =
        tflJson.decodeFromString<List<Prediction>>(json).toDepartures(mode)

    private fun departures(fixture: String, lineId: String, lineName: String) =
        tflJson.decodeFromString<List<ArrivalDeparture>>(fixture(fixture)).toDepartures(lineId, lineName)

    private fun at(time: String) = Instant.parse("2026-12-22T${time}Z")

    @Test
    fun `buses have a line and destination, and no platform`() {
        val buses = predictions(fixture("arrivals-bus"), TransportMode.BUS)

        assertEquals(9, buses.size)
        assertEquals(
            Departure(
                listOf("87"), "Aldwych", emptyList(), at("07:23:47"), vehicleId = "LTZ1482", direction = "outbound",
                lineIds = listOf("87"),
            ),
            buses.first(),
        )
    }

    /** Values seen live on 2026-12-23. */
    @Test
    fun `a bus goes to its own destination, not where its stop leads`() {
        fun row(towards: String) =
            """{"lineName":"25","expectedArrival":"2026-12-22T07:30:00Z","towards":"$towards","destinationName":"Holborn Circus"}"""

        val buses = predictions("[${row("Bow Church Or Stratford")},${row("null")}]", TransportMode.BUS)

        assertEquals(listOf("Holborn Circus", "Holborn Circus"), buses.map { it.destination })
    }

    @Test
    fun `a Tube train that is towards no place goes to its named destination`() {
        fun row(towards: String) =
            """{"lineName":"Metropolitan","expectedArrival":"2026-12-22T07:30:00Z","towards":"$towards","destinationName":"Uxbridge Underground Station"}"""

        for (towards in listOf("Check Front of Train", "Out Of Service", "Circle Line")) {
            assertEquals("Uxbridge", predictions("[${row(towards)}]", TransportMode.TUBE).single().destination)
        }
    }

    @Test
    fun `Tube and DLR trains that end here are left out`() {
        fun row(destination: String) =
            """{"lineName":"L","expectedArrival":"2026-12-22T07:30:00Z","naptanId":"940GZZLUMDN","destinationNaptanId":"$destination","destinationName":"$destination"}"""

        for (mode in listOf(TransportMode.TUBE, TransportMode.DLR)) {
            val trains = predictions("[${row("940GZZLUMDN")},${row("940GZZLUEGW")}]", mode)

            assertEquals(listOf("940GZZLUEGW"), trains.map { it.destination })
        }
    }

    private fun rowAtItsDestination(station: String, name: String, towards: String, platform: String) =
        """{"lineName":"L","expectedArrival":"2026-12-22T07:30:00Z","platformName":"$platform","naptanId":"$station","destinationNaptanId":"$station","destinationName":"$name Underground Station","towards":"$towards"}"""

    /** Seen live on 2026-12-23, and later seen leaving. */
    @Test
    fun `a train about to leave its terminus is listed with where it goes next`() {
        fun destinations(station: String, name: String, towards: String) =
            predictions("[${rowAtItsDestination(station, name, towards, "Platform 1")}]", TransportMode.TUBE)
                .map { it.destination }

        assertEquals(listOf("Barking"), destinations("940GZZLUHSC", "Hammersmith (H&C Line)", "Barking"))
        assertEquals(listOf("Queen's Park"), destinations("940GZZLUEAC", "Elephant & Castle", "Queen's Park"))
        assertEquals(listOf("Edgware Road"), destinations("940GZZLUWIM", "Wimbledon", "Edgware Road"))
        assertEquals(listOf(null), destinations("940GZZLUHSC", "Hammersmith (H&C Line)", "Circle Line"))
    }

    /** TfL's names, seen live on 2026-12-23. */
    @Test
    fun `a train that ends here is left out however TfL spells the station, on an eastbound platform too`() {
        val rows = listOf(
            rowAtItsDestination("940GZZLUBKG", "Barking", "Barking", "Eastbound - Platform 2"),
            rowAtItsDestination("940GZZLUHSC", "Hammersmith (H&C Line)", "Hammersmith", "Eastbound - Platform 1"),
            rowAtItsDestination("940GZZLUWIM", "Wimbledon", "Check Front of Train", "Eastbound - Platform 1"),
            rowAtItsDestination("940GZZLUEAC", "Elephant & Castle", "Elephant and Castle", "Northbound - Platform 3"),
            rowAtItsDestination("940GZZLUHR4", "Heathrow Terminal 4", "Heathrow T4", "Westbound - Platform 1"),
            rowAtItsDestination("940GZZBPSUST", "Battersea Power Station", "Battersea via CX", "Northbound - Platform 1"),
            rowAtItsDestination("940GZZLUKOY", "Kensington (Olympia)", "Olympia", "Platform 1"),
            rowAtItsDestination("940GZZLUERC", "Edgware Road (Circle Line)", "Edgware Road (Circle)", "Platform 3"),
            rowAtItsDestination("940GZZLUERC", "Edgware Road (Circle Line)", "Circle Line", "Platform 3"),
        )

        assertEquals(emptyList<Departure>(), predictions("$rows", TransportMode.TUBE))
    }

    /** Both seen live on 2026-12-23: the first was predicted at Baker Street next, the second came from Bayswater. */
    @Test
    fun `a Circle line train starting its circle at Edgware Road is listed, and one ending it is not`() {
        fun row(platform: String) =
            """{"lineName":"Circle","expectedArrival":"2026-12-22T07:30:00Z","platformName":"$platform","naptanId":"940GZZLUERC","destinationNaptanId":"940GZZLUERC","destinationName":"Edgware Road (Circle Line) Underground Station","towards":"Edgware Road (Circle)"}"""

        val trains = predictions("[${row("Eastbound - Platform 1")},${row("Platform 3")}]", TransportMode.TUBE)

        assertEquals(listOf(listOf("Eastbound - Platform 1")), trains.map { it.platforms })
    }

    @Test
    fun `trains with different vehicle IDs stay two, though due at once for one destination`() {
        fun row(vehicle: String, platform: Int) =
            """{"lineName":"Northern","vehicleId":"$vehicle","platformName":"Platform $platform","expectedArrival":"2026-12-22T07:30:00Z","towards":"Morden via Bank"}"""

        val trains = predictions("[${row("072", 1)},${row("164", 2)}]", TransportMode.TUBE)

        assertEquals(listOf(listOf("Platform 1"), listOf("Platform 2")), trains.map { it.platforms })
    }

    @Test
    fun `a DLR train listed for two platforms is one departure`() {
        val trains = predictions(fixture("arrivals-dlr"), TransportMode.DLR)

        assertEquals(8, trains.size)
        assertEquals(
            Departure(
                listOf("DLR"), "Bank", listOf("Platform 5", "Platform 6"), at("07:26:19"), direction = "inbound",
                destinationNaptanId = "940GZZDLBNK", lineIds = listOf("dlr"),
            ),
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
        fun row(line: String, id: String, vehicle: String, time: String) =
            """{"lineName":"$line","lineId":"$id","vehicleId":"$vehicle","platformName":"Platform 2","expectedArrival":"2026-12-22T${time}Z"}"""

        val trains = predictions(
            "[${row("Metropolitan", "metropolitan", "205", "07:30:00")},${row("Hammersmith & City", "hammersmith-city", "205", "07:30:02")}," +
                "${row("Circle", "circle", "206", "07:30:02")}]",
            TransportMode.TUBE,
        )

        assertEquals(listOf(listOf("Metropolitan", "Hammersmith & City"), listOf("Circle")), trains.map { it.lines })
        assertEquals(listOf(listOf("metropolitan", "hammersmith-city"), listOf("circle")), trains.map { it.lineIds })
        assertEquals(null, trains.first().destination)
    }

    @Test
    fun `a departure's lines have their own IDs, or none when TfL left one out`() {
        val departure = Departure(
            listOf("Metropolitan", "Hammersmith & City"),
            null,
            emptyList(),
            at("07:30:00"),
            lineIds = listOf("metropolitan", "hammersmith-city"),
        )

        assertEquals(
            listOf("Metropolitan" to "metropolitan", "Hammersmith & City" to "hammersmith-city"),
            departure.linesOf(TransportMode.TUBE).map { it.name to it.id },
        )
        assertEquals(
            listOf("Metropolitan" to null, "Hammersmith & City" to null),
            departure.copy(lineIds = listOf("hammersmith-city")).linesOf(TransportMode.TUBE).map { it.name to it.id },
        )
    }

    @Test
    fun `trains that end here are left out and a cancelled one is marked`() {
        val trains = departures("departures-overground", "windrush", "Windrush")

        assertEquals(16, trains.size)
        assertEquals(
            listOf(
                Departure(
                    listOf("Windrush"), "Crystal Palace", listOf("Platform 1"), at("07:36:00"), Status.Cancelled,
                    scheduledTime = at("07:36:00"), destinationNaptanId = "910GCRYSTLP", lineIds = listOf("windrush"),
                ),
            ),
            trains.filter { it.status != Status.Expected },
        )
    }

    @Test
    fun `a delayed train without an estimate keeps its scheduled time and says so`() {
        val trains = departures("departures-elizabeth-terminus", "elizabeth", "Elizabeth line")

        assertEquals(
            listOf(
                Departure(
                    listOf("Elizabeth line"), "Reading", listOf("Platform 4"), at("07:18:00"), Status.NoEstimate,
                    scheduledTime = at("07:18:00"), destinationNaptanId = "910GRDNGSTN", lineIds = listOf("elizabeth"),
                ),
            ),
            trains.filter { it.status != Status.Expected },
        )
        assertEquals(5, trains.size)
    }

    @Test
    fun `a delayed train with an estimate has the estimated time`() {
        val trains = departures("departures-elizabeth", "elizabeth", "Elizabeth line")

        assertEquals(
            Departure(
                listOf("Elizabeth line"), "Abbey Wood", listOf("Platform A"), at("07:24:46"), Status.Expected,
                scheduledTime = at("07:21:00"), destinationNaptanId = "910GABWDXR", lineIds = listOf("elizabeth"),
            ),
            trains[1],
        )
    }

    @Test
    fun `a train that does not stop here is left out`() {
        val row = """[{"departureStatus":"NotStoppingAtStation","scheduledTimeOfDeparture":"2026-12-22T08:00:00Z",
            "estimatedTimeOfDeparture":"2026-12-22T08:00:00Z"}]"""

        assertEquals(
            emptyList<Departure>(),
            tflJson.decodeFromString<List<ArrivalDeparture>>(row).toDepartures("weaver", "Weaver"),
        )
    }

    @Test
    fun `an unknown platform is left out`() {
        val row = """[{"platformName":"Platform Unknown","scheduledTimeOfDeparture":"2026-12-22T08:00:00Z"}]"""

        val train = tflJson.decodeFromString<List<ArrivalDeparture>>(row).toDepartures("weaver", "Weaver").single()

        assertEquals(emptyList<String>(), train.platforms)
    }
}
