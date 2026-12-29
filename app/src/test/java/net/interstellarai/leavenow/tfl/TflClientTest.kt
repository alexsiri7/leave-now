package net.interstellarai.leavenow.tfl

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.location.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource

class TflClientTest {
    private val requests = mutableListOf<Url>()

    private fun respondingWith(fixture: String) = MockEngine {
        requests += it.url
        respondJson(fixture(fixture))
    }

    private fun failureOf(engine: MockEngine, appKey: String? = null): TflException =
        assertThrows(TflException::class.java) {
            runBlocking { TflClient(engine) { appKey }.searchStops("Bank") }
        }

    private fun failureFor(
        status: HttpStatusCode,
        body: String = "",
        retryAfter: String? = null,
        appKey: String? = null,
    ) = failureOf(
        MockEngine {
            respond(body, status, retryAfter?.let { headersOf(HttpHeaders.RetryAfter, it) } ?: headersOf())
        },
        appKey,
    ).failure

    @Test
    fun `searches TfL over HTTPS for the five modes, without a key when none is set`() = runBlocking {
        val results = TflClient(respondingWith("search-kings-cross")).searchStops("King's Cross & St/Pancras")

        assertEquals(
            listOf("HUBKGX", "490000129D", "490000129E", "490000129R", "490G00019931", "490G000700"),
            results.map { it.id },
        )
        assertEquals("Farringdon Or Holborn Circus", results[1].towards)
        val url = requests.single()
        assertEquals("https://api.tfl.gov.uk/StopPoint/Search", url.toString().substringBefore('?'))
        assertEquals("King's Cross & St/Pancras", url.parameters["query"])
        assertEquals("bus,tube,overground,elizabeth-line,dlr", url.parameters["modes"])
        assertFalse("app_key" in url.parameters)
    }

    @Test
    fun `counts the requests of the last 60 seconds, failed ones too`() = runBlocking {
        val time = TestTimeSource()
        val tfl = TflClient(MockEngine { respond("", HttpStatusCode.InternalServerError) }, time)
        suspend fun request() = try {
            tfl.departures("490013766E", TransportMode.BUS)
        } catch (_: TflException) {
            emptyList()
        }

        request()
        time += 30.seconds
        request()
        assertEquals(2, tfl.requestsInLastMinute())
        time += 30.seconds
        assertEquals(1, tfl.requestsInLastMinute())
        time += 30.seconds
        assertEquals(0, tfl.requestsInLastMinute())
    }

    @Test
    fun `search results carry only covered modes, in the app's order`() {
        fun modesOf(match: String) = tflJson.decodeFromString<MatchedStop>(match).toSearchResult().service.modes

        assertEquals(
            listOf(TransportMode.BUS, TransportMode.TUBE, TransportMode.DLR),
            modesOf("""{"id":"A","name":"A","modes":["dlr","national-rail","tube","bus"]}"""),
        )
        assertEquals(emptyList<TransportMode>(), modesOf("""{"id":"A","name":"A"}"""))
    }

    @Test
    fun `a blank key is not sent`() = runBlocking {
        TflClient(respondingWith("search-kings-cross")) { " " }.searchStops("Bank")

        assertFalse("app_key" in requests.single().parameters)
    }

    @Test
    fun `resolves a stop, sending the key when one is set`() = runBlocking {
        val options = TflClient(respondingWith("stop-point-bus-stop")) { "SECRET" }.stopOptions("490000038F")

        assertEquals("Stop F, towards Isle Of Dogs Or Leamouth", options.single().direction)
        assertEquals("https://api.tfl.gov.uk/StopPoint/490000038F?app_key=SECRET", requests.single().toString())
    }

    @Test
    fun `an ID that could reach another endpoint fails without a request`() {
        val calls = TransportMode.entries.map<_, suspend TflClient.(String) -> Unit> { mode -> { departures(it, mode) } } +
            { stopOptions(it) } + { vehicleCalls(it) }
        for (id in listOf("../Line/victoria/Arrivals", "a/b")) {
            for (call in calls) {
                val error = assertThrows(id, TflException::class.java) {
                    runBlocking { TflClient(respondingWith("stop-point-bus-stop")) { "SECRET" }.call(id) }
                }
                assertEquals(id, TflFailure.Unexpected, error.failure)
            }
        }
        assertEquals(emptyList<Url>(), requests)
    }

    @Test
    fun `departures come soonest first from the endpoint for the mode`() = runBlocking {
        val expected = mapOf(
            TransportMode.BUS to ("arrivals-bus" to "Arrivals"),
            TransportMode.TUBE to ("arrivals-tube" to "Arrivals"),
            TransportMode.DLR to ("arrivals-dlr" to "Arrivals"),
            TransportMode.ELIZABETH_LINE to ("departures-elizabeth" to "ArrivalDepartures?lineIds=elizabeth"),
        )
        for ((mode, answer) in expected) {
            requests.clear()
            val departures = TflClient(respondingWith(answer.first)).departures("ID1", mode)

            assertEquals(listOf("https://api.tfl.gov.uk/StopPoint/ID1/${answer.second}"), requests.map { it.toString() })
            assertTrue(departures.size > 1)
            assertEquals(departures.map { it.time }.sorted(), departures.map { it.time })
        }
    }

    @Test
    fun `Overground departures are asked for line by line, and the lines are looked up once`() = runBlocking {
        val station = """{"id":"910GHGHI","commonName":"Highbury & Islington","lat":51.5,"lon":-0.1,
            "lineModeGroups":[{"modeName":"tube","lineIdentifier":["victoria"]},
            {"modeName":"overground","lineIdentifier":["mildmay","windrush"]}]}"""
        val tfl = TflClient(
            MockEngine {
                requests += it.url
                respondJson(if ("lineIds" in it.url.parameters) fixture("departures-overground") else station)
            },
        )

        val departures = tfl.departures("910GHGHI", TransportMode.OVERGROUND)
        tfl.departures("910GHGHI", TransportMode.OVERGROUND)

        val lines = listOf("mildmay", "windrush")
            .map { "https://api.tfl.gov.uk/StopPoint/910GHGHI/ArrivalDepartures?lineIds=$it" }
        assertEquals(
            listOf("https://api.tfl.gov.uk/StopPoint/910GHGHI") + lines + lines,
            requests.map { it.toString() },
        )
        assertEquals(
            setOf(listOf("Mildmay") to listOf("mildmay"), listOf("Windrush") to listOf("windrush")),
            departures.map { it.lines to it.lineIds }.toSet(),
        )
        assertEquals(departures.map { it.time }.sorted(), departures.map { it.time })
    }

    @Test
    fun `the lines that serve a stop are those of its mode, by TfL's names, and are looked up once`() = runBlocking {
        val tfl = TflClient(respondingWith("stop-point-liverpool-street-tube-lines"))

        val lines = List(2) { tfl.lines("940GZZLULVT", TransportMode.TUBE) }.distinct().single()

        assertEquals(
            mapOf(
                "central" to "Central",
                "circle" to "Circle",
                "hammersmith-city" to "Hammersmith & City",
                "metropolitan" to "Metropolitan",
            ),
            lines.associate { it.id to it.name },
        )
        assertEquals(1, requests.size)
    }

    @Test
    fun `the DLR is the line that its departures name, without a request`() = runBlocking {
        val tfl = TflClient(respondingWith("arrivals-dlr"))
        val departures = tfl.departures("940GZZDLCAN", TransportMode.DLR)
        requests.clear()

        assertEquals(
            departures.flatMap { it.linesOf(TransportMode.DLR) }.distinct(),
            tfl.lines("940GZZDLCAN", TransportMode.DLR),
        )
        assertEquals(emptyList<Any>(), requests)
    }

    @Test
    fun `an Overground station without lines is a failure, not an empty board, and is looked up again`() {
        val tfl = TflClient(respondingWith("stop-point-bus-stop"))
        repeat(2) {
            val error = assertThrows(TflException::class.java) {
                runBlocking { tfl.departures("490000038F", TransportMode.OVERGROUND) }
            }
            assertEquals(TflFailure.Unexpected, error.failure)
        }
        assertEquals(2, requests.size)
    }

    @Test
    fun `no predictions is an empty list, not a failure`() = runBlocking {
        val tfl = TflClient(respondingWith("arrivals-hub-empty"))

        assertEquals(emptyList<Departure>(), tfl.departures("490013766E", TransportMode.BUS))
    }

    @Test
    fun `a failure never carries the key`() {
        val error = failureOf(MockEngine { throw HttpRequestTimeoutException(it.url.toString(), 30_000) }, "SECRET")

        assertEquals(TflFailure.Unreachable, error.failure)
        assertFalse(error.stackTraceToString().contains("SECRET"))
    }

    @Test
    fun `an exception nothing foresaw is an unexpected failure without the key`() {
        val error = failureOf(MockEngine { throw IllegalStateException(it.url.toString()) }, "SECRET")

        assertEquals(TflFailure.Unexpected, error.failure)
        assertFalse(error.stackTraceToString().contains("SECRET"))
    }

    @Test
    fun `cancellation is not turned into a failure`() {
        assertThrows(CancellationException::class.java) {
            runBlocking { TflClient(MockEngine { throw CancellationException() }).searchStops("Bank") }
        }
    }

    @Test
    fun `an answer that is too deep, has too many stops or is too long is an unexpected failure`() {
        fun stop(children: String = "") =
            """{"id":"490000000A","commonName":"A","lat":51.5,"lon":-0.1,"children":[$children]}"""
        val (start, end) = stop("|").split("|")
        val answers = mapOf(
            "deep" to start.repeat(20_000) + end.repeat(20_000),
            "many stops" to stop(List(500) { stop() }.joinToString()),
            "long" to stop() + " ".repeat(2 * 1024 * 1024),
        )
        for ((name, answer) in answers) {
            val error = assertThrows(name, TflException::class.java) {
                runBlocking { TflClient(MockEngine { respondJson(answer) }).stopOptions("490000000A") }
            }
            assertEquals(name, TflFailure.Unexpected, error.failure)
        }
    }

    private fun answering(status: HttpStatusCode, fixture: String) = TflClient(
        MockEngine {
            requests += it.url
            respond(fixture(fixture), status)
        },
    ) { "SECRET" }

    @Test
    fun `plans a journey by the five modes and on foot`() = runBlocking {
        val answer = TflClient(respondingWith("journey-bus")).journeys(Coordinates(51.5078, -0.1272), Coordinates(51.5034, -0.1276))

        val url = requests.single()
        assertEquals("/Journey/JourneyResults/51.507800,-0.127200/to/51.503400,-0.127600", url.encodedPath)
        assertEquals("bus,tube,overground,elizabeth-line,dlr,walking", url.parameters["mode"])
        // TfL then plans for now.
        assertEquals(emptyList<String>(), listOf("date", "time", "timeIs").filter(url.parameters::contains))
        val ride = answer.first().legs[1] as JourneyLeg.Ride
        assertEquals(Line(TransportMode.BUS, "29", "29"), ride.line)
        assertEquals(JourneyLeg.Service(TransportMode.BUS, "29", "Inbound"), ride.service)
        // Not the group that naptanId names, which has no departures.
        assertEquals(listOf("490013767C"), ride.from.ids)
    }

    @Test
    fun `plans a journey by bus alone and by rail alone, on foot in between`() = runBlocking {
        val tfl = TflClient(respondingWith("journey-bus"))
        tfl.journeys(here, stop, by = listOf(TransportMode.BUS))
        tfl.journeys(here, stop, by = TransportMode.entries - TransportMode.BUS)

        assertEquals(
            listOf("bus,walking", "tube,overground,elizabeth-line,dlr,walking"),
            requests.map { it.parameters["mode"] },
        )
    }

    @Test
    fun `plans a journey for a chosen time, which can start the day before it arrives`() = runBlocking {
        val tfl = TflClient(respondingWith("journey-arriving-after-midnight"))
        val at = LocalDateTime.parse("2026-12-29T00:10")
        val answer = tfl.journeys(here, stop, ChosenTime(ChosenTime.Kind.ArriveBy, at))
        tfl.journeys(here, stop, ChosenTime(ChosenTime.Kind.LeaveAt, at))

        assertEquals(
            listOf(listOf("20261229", "0010", "Arriving"), listOf("20261229", "0010", "Departing")),
            requests.map { url -> listOf("date", "time", "timeIs").map { url.parameters[it] } },
        )
        assertEquals(Instant.parse("2026-12-28T23:40:00Z"), answer[1].startsAt)
        assertEquals(Instant.parse("2026-12-29T00:03:00Z"), answer[1].arrivesAt)
    }

    @Test
    fun `a ride from a stop without a usable ID still names its line`() = runBlocking {
        val withoutStop = fixture("journey-bus").replace(Regex(""""individualStopId": *"490013767C","""), "")
        val answer = TflClient(MockEngine { respondJson(withoutStop) }).journeys(here, stop)

        val ride = answer.first().legs[1] as JourneyLeg.Ride
        assertEquals(Line(TransportMode.BUS, "29", "29"), ride.line)
        assertNull(ride.service)
    }

    @Test
    fun `no journey is an answer, not a failure, also when TfL cannot place an end`() = runBlocking {
        for ((status, fixture) in listOf(
            HttpStatusCode.NotFound to "journey-none",
            HttpStatusCode.MultipleChoices to "address-unknown",
        )) {
            assertEquals(emptyList<Journey>(), answering(status, fixture).journeys(here, stop))
        }
    }

    @Test
    fun `a typed place cannot reach another endpoint, nor hold what TfL refuses in a path`() = runBlocking {
        answering(HttpStatusCode.NotFound, "journey-none").searchAddresses("../../Line/victoria?a#b: 50% <Bank>*\\+2")

        assertEquals(
            setOf(listOf("Journey", "JourneyResults", "to", "51.508000,-0.128100")),
            requests.map { it.segments.filterIndexed { index, _ -> index != 2 } }.toSet(),
        )
        assertEquals(".. .. Line victoria a b  50   Bank    2", requests.first().segments[2])
    }

    /** Answers each start of a journey with its fixture, and fails on any other. */
    private fun lookingUp(vararg answers: Pair<String, String>) = TflClient(
        MockEngine {
            requests += it.url
            val fixture = answers.toMap().getValue(it.url.segments[2])
            val body = fixture(fixture)
            val status = when {
                fixture == "journey-none" -> HttpStatusCode.NotFound
                "DisambiguationResult" in body -> HttpStatusCode.MultipleChoices
                else -> HttpStatusCode.OK
            }
            respond(body, status)
        },
    )

    private val dockside = AddressResult(
        "E16 2QU", null, AddressResult.Kind.Postcode, Coordinates(51.507702214761, 0.047260053679),
    )
    private val whitehall = AddressResult(
        "70 WHITEHALL", "Westminster (London)", AddressResult.Kind.Address, Coordinates(51.503648705683, -0.126638916691),
    )

    @Test
    fun `a postcode is looked up as the start of a journey to a fixed place`() = runBlocking {
        val results = lookingUp("E16 2QU" to "address-elsewhere-postcode").searchAddresses(" E16 2QU ")

        assertEquals(listOf(dockside.copy(isAtPostcode = true)), results)
        val url = requests.single()
        assertEquals("/Journey/JourneyResults/E16%202QU/to/51.508000,-0.128100", url.encodedPath)
        assertEquals("bus,tube,overground,elizabeth-line,dlr,walking", url.parameters["mode"])
    }

    @Test
    fun `a postcode that TfL takes for another one counts as unknown`() = runBlocking {
        val postcode = "NW1 9ZZ" to "address-other-postcode"
        assertEquals(emptyList<AddressResult>(), lookingUp(postcode).searchAddresses("NW1 9ZZ"))

        val address = "70 Whitehall, London NW1 9ZZ"
        assertEquals(listOf(whitehall), lookingUp(postcode, address to "address-house").searchAddresses(address))
    }

    @Test
    fun `a full address is the house when that is near its postcode, and otherwise the postcode`() = runBlocking {
        val house = "70 Whitehall, London SW1A 2AS"
        assertEquals(
            listOf(whitehall.copy(isAtPostcode = true)),
            lookingUp("SW1A 2AS" to "address-postcode", house to "address-house").searchAddresses(house),
        )

        // TfL takes this one for Dorking Railway Station.
        for (postcode in listOf("E16 2QU", "e162qu")) {
            val road = "1000 Dockside Road, London $postcode"
            val tfl = lookingUp(postcode to "address-elsewhere-postcode", road to "address-elsewhere")
            assertEquals(road, listOf(dockside.copy(isAtPostcode = true)), tfl.searchAddresses(road))
        }
    }

    @Test
    fun `a text with two postcodes does not say at which of them the place is`() = runBlocking {
        val moved = "70 Whitehall, London SW1A 2AS, was at E16 2QU"
        val tfl = lookingUp("SW1A 2AS" to "address-postcode", moved to "address-house")
        assertEquals(listOf(whitehall), tfl.searchAddresses(moved))

        val twice = "70 Whitehall SW1A 2AS, London sw1a2as"
        val same = lookingUp("SW1A 2AS" to "address-postcode", twice to "address-house")
        assertEquals(listOf(whitehall.copy(isAtPostcode = true)), same.searchAddresses(twice))
    }

    @Test
    fun `each place says what it is and where, however TfL words it`() = runBlocking {
        fun stop(icsCode: String, vararg modes: TransportMode) =
            AddressResult.Kind.Stop(icsCode, StopService(modes.toList()))
        val answers = mapOf(
            "address-streets" to listOf(
                Triple("WELLINGTON STREET", "Greenwich (London)", AddressResult.Kind.Street),
                Triple("WELLINGTON STREET", "Westminster (London)", AddressResult.Kind.Street),
            ),
            "address-named-place" to listOf(
                Triple("British Museum", "Holborn", stop("1003794", TransportMode.BUS)),
                Triple("British Museum", "London Borough of Camden", AddressResult.Kind.Place),
                Triple("British Museum Cafe", "London Borough of Camden", AddressResult.Kind.Place),
            ),
            "address-flat-number" to listOf(
                Triple("Wellington House (Greenberry Street 1)", "Westminster (London)", AddressResult.Kind.Place),
            ),
            // TfL does not say its modes.
            "address-stop" to listOf(Triple("Canary Wharf Station", null, stop("1000038"))),
        )
        for ((fixture, expected) in answers) {
            val results = lookingUp("somewhere" to fixture).searchAddresses("somewhere")
            assertEquals(fixture, expected, results.map { Triple(it.name, it.locality, it.kind) })
        }
    }

    @Test
    fun `a house that TfL finds without a postcode is kept, whatever other numbers are typed`() = runBlocking {
        val texts = listOf(
            "70 Whitehall",
            "70-72 Whitehall",
            "70/72 Whitehall",
            "70 & 72 Whitehall",
            "70 Whitehall, Flat 2, London",
            "Flat 2 70 Whitehall",
            "Top Flat 70 Whitehall",
        )
        for (text in texts) {
            val sent = text.replace('/', ' ')
            assertEquals(text, listOf(whitehall), lookingUp(sent to "address-house").searchAddresses(text))
        }
    }

    @Test
    fun `a place that has only the flat's number is not taken for the house`() = runBlocking {
        // TfL takes it for Wellington House, Greenberry Street 1.
        val texts = listOf(
            "Flat 1, 35 Wellington Street",
            "Flat 1, 35, Wellington Street",
            "Flat 1 Trinity House, 35 Wellington Street",
            "Units 1-3, 35 Wellington Street",
            "Flat 1, Wellington Street",
        )
        for (text in texts) {
            val tfl = lookingUp(text to "address-flat-number", "Wellington Street" to "address-streets")

            assertEquals(text, "WELLINGTON STREET", tfl.searchAddresses(text).first().name)
        }
    }

    @Test
    fun `a house that TfL does not find gives its street`() = runBlocking {
        val street = "Mare Street" to "address-street-only"
        val house = "197 Mare Street" to "address-no-options"
        val withPostcode = "Flat 2, 197 Mare Street, E8 3QE" to "address-no-options"
        val flatAfter = "197 Mare Street, Flat 2, London"
        val flatAfterWithoutComma = "197 Mare Street Flat 2 London"
        val searches = mapOf(
            "197 Mare Street" to lookingUp(house, street),
            "197, Mare Street" to lookingUp("197, Mare Street" to "address-no-options", street),
            flatAfter to lookingUp(
                flatAfter to "address-no-options",
                "Mare Street, London" to "address-street-only",
            ),
            flatAfterWithoutComma to lookingUp(
                flatAfterWithoutComma to "address-no-options",
                "Mare Street London" to "address-street-only",
            ),
            "Flat 2, 197 Mare Street, E8 3QE" to lookingUp("E8 3QE" to "address-blank-name", withPostcode, street),
        )

        for ((text, tfl) in searches) {
            assertEquals(text, "MARE STREET", tfl.searchAddresses(text).first().name)
        }
    }

    @Test
    fun `text that names no place finds nothing, which is not a failure`() = runBlocking {
        for (fixture in listOf("address-unknown", "address-weak", "address-blank-name", "journey-none")) {
            assertEquals(fixture, emptyList<AddressResult>(), lookingUp("xj9kq" to fixture).searchAddresses("xj9kq"))
        }

        requests.clear()
        assertEquals(emptyList<AddressResult>(), lookingUp().searchAddresses(" ./.. "))
        assertEquals(emptyList<Url>(), requests)
    }

    @Test
    fun `an address that could not be looked up is a failure`() {
        val tfl = TflClient(MockEngine { respond("", HttpStatusCode.InternalServerError) })

        val error = assertThrows(TflException::class.java) { runBlocking { tfl.searchAddresses("Mare Street") } }
        assertEquals(TflFailure.ServerError, error.failure)
    }

    @Test
    fun `a rail leg without a station ID gets it from its platform`() = runBlocking {
        val answer = TflClient(respondingWith("journey-no-naptan-id")).journeys(here, stop)

        assertEquals(listOf("910GLIVSTLL"), (answer.single().legs.single() as JourneyLeg.Ride).from.ids)
    }

    @Test
    fun `a rail leg has the time it is timetabled to leave, which can differ from the planned one`() = runBlocking {
        val answer = TflClient(respondingWith("journey-coordinates")).journeys(here, stop)

        val ride = answer.last().legs[1] as JourneyLeg.Ride
        assertEquals(Instant.parse("2026-12-22T07:51:00Z"), ride.departsAt)
        assertEquals(Instant.parse("2026-12-22T07:49:00Z"), ride.scheduledDeparture)
    }

    @Test
    fun `journey times are London time, also in summer`() = runBlocking {
        val summer = fixture("journey-no-naptan-id").replace("2026-12-24T", "2026-07-24T")
        val answer = TflClient(MockEngine { respondJson(summer) }).journeys(here, stop)

        assertEquals(Instant.parse("2026-07-24T07:36:00Z"), answer.single().arrivesAt)
    }

    @Test
    fun `a line's routes are asked for once, and never outside their endpoint`() = runBlocking {
        val tfl = TflClient(respondingWith("route-sequence-mildmay-outbound"))
        repeat(2) { tfl.routes("mildmay") }

        assertEquals(
            listOf("https://api.tfl.gov.uk/Line/mildmay/Route/Sequence/all?serviceTypes=Regular"),
            requests.map { it.toString() },
        )
        assertThrows(TflException::class.java) { runBlocking { tfl.routes("../StopPoint") } }
        assertEquals(1, requests.size)
    }

    @Test
    fun `the stops of a route have their positions`() = runBlocking {
        val first = TflClient(respondingWith("route-sequence-73")).routes("73").first().stops.first()

        assertEquals(Coordinates(51.51567, -0.13905), first.coordinates)
    }

    @Test
    fun `a bus is asked for by its vehicle, and its calls have the stop, the line and the time`() = runBlocking {
        val calls = TflClient(respondingWith("vehicle-arrivals-73")).vehicleCalls("LTZ1536")

        assertEquals("https://api.tfl.gov.uk/Vehicle/LTZ1536/Arrivals", requests.single().toString())
        assertEquals(18, calls.size)
        assertTrue(VehicleCall("490000007X", "73", Instant.parse("2026-12-28T19:57:01Z")) in calls)
    }

    @Test
    fun `a timetable is asked for once, and never outside its endpoint`() = runBlocking {
        val tfl = TflClient(respondingWith("timetable-piccadilly-hammersmith"))
        repeat(2) { tfl.timetable("piccadilly", "940GZZLUHSD", "940GZZLUTNG") }

        assertEquals(
            listOf("https://api.tfl.gov.uk/Line/piccadilly/Timetable/940GZZLUHSD/to/940GZZLUTNG"),
            requests.map { it.toString() },
        )
        assertThrows(TflException::class.java) { runBlocking { tfl.timetable("piccadilly", "../A", "B") } }
        assertEquals(1, requests.size)
    }

    @Test
    fun `a line that TfL has no routes for has none, and is not asked for again`() = runBlocking {
        val tfl = answering(HttpStatusCode.NotFound, "error-unknown-stop")

        repeat(2) { assertEquals(emptyList<LineRoute>(), tfl.routes("ul1")) }
        assertEquals(1, requests.size)
    }

    @Test
    fun `asks for all lines at once, and tells good service from a line that TfL leaves out`() = runBlocking {
        val disruptions = TflClient(respondingWith("line-status")).disruptions(setOf("northern", "bakerloo", "ul1"))

        assertEquals(listOf("/Line/bakerloo,northern,ul1/Status"), requests.map { it.encodedPath })
        assertEquals("Severe Delays", disruptions.getValue("northern").single().status)
        assertTrue(disruptions.getValue("northern").single().reason!!.startsWith("Northern Line: Severe delays between"))
        assertEquals(emptyList<Disruption>(), disruptions["bakerloo"])
        assertFalse("ul1" in disruptions)
    }

    @Test
    fun `a line keeps two closures that differ only in the reason`() = runBlocking {
        val disruptions = TflClient(respondingWith("line-status-closures")).disruptions(setOf("district", "victoria"))

        assertEquals(listOf("Part Closure", "Part Closure"), disruptions.getValue("district").map { it.status })
        assertEquals(emptyList<Disruption>(), disruptions["victoria"])
    }

    @Test
    fun `only a line that is closed, suspended or not running at all is stopped`() = runBlocking {
        val statuses = mapOf(
            1 to "Closed", 2 to "Suspended", 3 to "Part Suspended", 4 to "Planned Closure", 5 to "Part Closure",
            6 to "Severe Delays", 10 to "Good Service", 11 to "Part Closed", 16 to "Not Running", 20 to "Service Closed",
        ).map { (severity, status) ->
            """{"id":"l$severity","lineStatuses":[{"statusSeverity":$severity,"statusSeverityDescription":"$status"}]}"""
        }
        val disruptions = TflClient(MockEngine { respondJson("$statuses") }).disruptions(setOf("l1"))

        assertEquals(setOf("l1", "l2", "l16"), disruptions.filterValues { all -> all.any { it.stopsLine } }.keys)
    }

    @Test
    fun `lines that TfL does not know have no status, nor does a line without one`() = runBlocking {
        val unknown = answering(HttpStatusCode.NotFound, "error-unknown-stop")
        val withoutStatus = TflClient(MockEngine { respondJson("""[{"id":"ul1","lineStatuses":[]}]""") })

        for (tfl in listOf(unknown, withoutStatus)) {
            assertEquals(emptyMap<String, List<Disruption>>(), tfl.disruptions(setOf("ul1")))
        }
    }

    @Test
    fun `a line ID that could reach another endpoint is not sent, and does not spoil the others`() = runBlocking {
        val tfl = TflClient(respondingWith("line-status"))

        assertEquals(emptyMap<String, List<Disruption>>(), tfl.disruptions(setOf("../StopPoint")))
        assertTrue(requests.isEmpty())
        tfl.disruptions(setOf("../StopPoint", "northern"))
        assertEquals("/Line/northern/Status", requests.single().encodedPath)
    }

    /** Request URLs carry the key, and the plugin would log them. */
    @Test
    fun `Ktor's Logging plugin is not available to install`() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("io.ktor.client.plugins.logging.LoggingConfig")
        }
    }

    @Test
    fun `tells failures apart`() {
        assertEquals(
            TflFailure.RateLimited(15),
            failureFor(HttpStatusCode.TooManyRequests, "{}", retryAfter = "15"),
        )
        assertEquals(
            TflFailure.RateLimited(15),
            failureFor(HttpStatusCode.TooManyRequests, "{}", retryAfter = "15", appKey = "valid"),
        )
        assertEquals(
            TflFailure.InvalidKey,
            failureFor(HttpStatusCode.TooManyRequests, "Invalid app_key is provided.", appKey = "wrong"),
        )
        assertEquals(TflFailure.RateLimited(null), failureFor(HttpStatusCode.TooManyRequests))
        assertEquals(TflFailure.ServerError, failureFor(HttpStatusCode.BadGateway, "<html>"))
        assertEquals(TflFailure.Unexpected, failureFor(HttpStatusCode.NotFound, fixture("error-unknown-stop")))
        assertEquals(TflFailure.Unexpected, failureFor(HttpStatusCode.OK, "<html>"))
        assertEquals(TflFailure.Unexpected, failureOf(MockEngine { respondJson("""{"matches": 1}""") }).failure)
        assertEquals(TflFailure.Unreachable, failureOf(MockEngine { throw IOException("no route") }).failure)
    }

    @Test
    fun `does not follow a redirect`() {
        var calls = 0
        val error = failureOf(
            MockEngine {
                calls++
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://example.com/"))
            },
        )

        assertEquals(TflFailure.Unexpected, error.failure)
        assertEquals(1, calls)
    }

    private fun legPaths(answer: String): List<LegPath?> = runBlocking {
        val journeys = TflClient(MockEngine { respondJson(answer) }).journeys(here, stop)
        journeys.single().legs.map { it.path }
    }

    @Test
    fun `every leg of a journey has TfL's path, and one without a path has its two ends`() {
        val recorded = fixture("journey-paths")
        val paths = legPaths(recorded).map { it!! }

        assertEquals(listOf(43, 32, 154, 11), paths.map { it.points.size })
        assertTrue(paths.all { it.isTfls })
        assertEquals(Coordinates(51.5333805, -0.1099764), paths.first().points.first())

        val lineStrings = Regex(""""lineString": *"[^"]*"""").findAll(recorded).toList()
        val withoutSecond = legPaths(recorded.replaceRange(lineStrings[1].range, """"other": 1"""))
        val angel = Coordinates(51.531786282908996, -0.10591886047299999)
        assertEquals(false to angel, withoutSecond[1]!!.run { isTfls to points.first() })
        assertEquals(2, withoutSecond[1]!!.points.size)
        assertEquals(paths - paths[1], withoutSecond - withoutSecond[1])
    }

    @Test
    fun `every leg of a journey lasts as long as TfL says`() = runBlocking {
        val answer = TflClient(respondingWith("journey-paths")).journeys(here, stop)

        assertEquals(listOf(10, 6, 11, 3).map { it.minutes }, answer.single().legs.map { it.duration })
    }

    private val here = Coordinates(51.5325, -0.12)
    private val stop = Coordinates(51.53045, -0.12328)

    @Test
    fun `a walk is asked for on foot only, between coordinates, and has its street distance and path`() = runBlocking {
        val walk = TflClient(respondingWith("journey-walk")).walk(here, stop)!!

        val url = requests.single()
        assertEquals("/Journey/JourneyResults/51.532500,-0.120000/to/51.530450,-0.123280", url.encodedPath)
        assertEquals("walking", url.parameters["mode"])
        assertEquals(here, walk.from)
        assertEquals(380.0, walk.metres, 0.0)
        assertEquals(41, walk.path.size)
        assertEquals(Coordinates(51.53247035696, -0.11993375521), walk.path.first())
    }

    @Test
    fun `a walk without a path that can be read still has its distance`() = runBlocking {
        val path = Regex(""""lineString": *"[^"]*"""")
        for (broken in listOf(""""other": 1""", """"lineString": "[[51.5, -0.1], [51"""", """"lineString": "[[51.5, -0.1]]"""")) {
            val answer = fixture("journey-walk").replace(path, broken)
            val walk = TflClient(MockEngine { respondJson(answer) }).walk(here, stop)

            assertEquals(broken, StreetWalk(here, 380.0, emptyList()), walk)
        }
    }

    @Test
    fun `a walk that is too long for TfL is no walk, not a failure`() = runBlocking {
        assertNull(answering(HttpStatusCode.NotFound, "journey-none").walk(here, stop))
    }
}
