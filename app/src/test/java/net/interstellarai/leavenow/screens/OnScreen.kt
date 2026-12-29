package net.interstellarai.leavenow.screens

import android.Manifest
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.NumberPicker
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import net.interstellarai.leavenow.FakeTfl
import net.interstellarai.leavenow.FakeTflSettings
import net.interstellarai.leavenow.FakeTown
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.MainActivity
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.location.hasPreciseLocation
import net.interstellarai.leavenow.map.RecordedMap
import net.interstellarai.leavenow.map.WithRecordedMap
import net.interstellarai.leavenow.map.recorded
import net.interstellarai.leavenow.stops.CopyWithoutEncrypting
import net.interstellarai.leavenow.stops.DatabaseEncryption
import net.interstellarai.leavenow.stops.LeaveNowDatabase
import net.interstellarai.leavenow.stops.StopsViewModel
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.ui.ShownTexts
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapView
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/** The app with [FakeTfl] in place of TfL and of the phone's position, and without what only Android has. */
class ScreenApplication : LeaveNowApplication() {
    private val cipher = testCipher()
    private val fakeTfl by lazy { FakeTfl(contentResolver) }
    private val asked = CopyOnWriteArrayList<Url>()

    /** What the app has asked of any server, oldest first. */
    val requests: List<Url> get() = asked.toList()

    /** To set before the app first opens. */
    var encryption: DatabaseEncryption = CopyWithoutEncrypting

    override fun alarmCipher() = cipher
    override fun walkCipher() = cipher
    override fun openDatabase() = LeaveNowDatabase.open(this, cipher) { encryption }

    override fun httpEngine() = MockEngine { request ->
        asked += request.url
        val (status, body) = fakeTfl.answer(request.url)
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    override suspend fun readLocation(): LocationResult = when {
        !hasPreciseLocation() -> LocationResult.Refused
        else -> fakeTfl.position?.let(LocationResult::Found) ?: LocationResult.Unavailable
    }
}

/** An address that [FakeTfl] knows by [typed], and calls [shown]. */
enum class Address(private val known: FakeTown.Address) {
    EXAMPLE_ROAD(FakeTown.exampleRoad),
    SAMPLE_STREET(FakeTown.sampleStreet),
    MOCK_LANE(FakeTown.mockLane),
    ;

    val typed get() = known.text
    val shown get() = known.name.substringAfter(", ")
    val at get() = known.at

    /** However the kind of street is written. */
    fun isNamedIn(url: Url) = url.decoded.contains(typed.substringBeforeLast(' '), ignoreCase = true)
}

/** One for the ways between two places. */
class JourneyRequest(val from: Coordinates, val to: Coordinates, private val time: List<String?>) {
    /** [timeIs] is `Arriving` or `Departing`. */
    fun isFor(timeIs: String, at: LocalDateTime) = time == listOf(timeIs) + at.format("yyyyMMdd") + at.format("HHmm")
}

/** Null for any other, also one that looks up an address, which has a text for its start. */
private fun journeyRequest(url: Url): JourneyRequest? {
    val ends = Regex("/Journey/JourneyResults/(.+),(.+)/to/(.+),(.+)").matchEntire(url.encodedPath) ?: return null
    val (fromLatitude, fromLongitude, toLatitude, toLongitude) = ends.groupValues.drop(1).map { it.toDoubleOrNull() ?: return null }
    return JourneyRequest(
        Coordinates(fromLatitude, fromLongitude),
        Coordinates(toLatitude, toLongitude),
        listOf("timeIs", "date", "time").map { url.parameters[it] },
    )
}

fun LocalDateTime.format(pattern: String): String = format(DateTimeFormatter.ofPattern(pattern))

/** What a screen reader reads out. */
val SemanticsNode.words: List<String>
    get() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

val hasAnyWords = SemanticsMatcher("has any words") { it.words.isNotEmpty() }

/**
 * Opens the app itself, and types and taps as the user does. The screen is so tall that no list on it has to scroll.
 * The app goes by the real clock, so give times from now on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ScreenApplication::class, qualifiers = "w360dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class OnScreen : WithRecordedMap() {
    /** Once [ui] has ended too. Compose shares a frame dispatcher between tests, as [ShownTexts] says. */
    @get:Rule(order = 0)
    val lastFrame = object : ExternalResource() {
        override fun after() = passes(seconds = 1)
    }

    @get:Rule(order = 1)
    val ui = createEmptyComposeRule()

    protected val app: ScreenApplication = ApplicationProvider.getApplicationContext()
    private var opened: ActivityScenario<MainActivity>? = null
    protected val activity get() = opened!!

    /** The two stops that [FakeTfl] knows, by the bus. */
    protected val testStop = FakeTown.testStop.at
    protected val otherStop = FakeTown.otherStop.at

    /** A walk from the test stop. */
    protected val nearTestStop = Coordinates(51.4975, -0.1040)

    @Before
    fun use24HourClock() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    /** What still runs would disturb the next test. */
    @After
    fun close() {
        opened?.close()
        app.database.close()
    }

    /** As [FakeTfl] reads it. */
    protected fun tell(setting: String, value: String) =
        Settings.Global.putString(app.contentResolver, FakeTflSettings.key(setting), value)

    /** At every stop, as a line and how many seconds away it is. */
    protected fun letBusesArrive(vararg buses: Pair<String, Int>) {
        tell(FakeTflSettings.BUSES, FakeTflSettings.buses(*buses))
    }

    protected fun allowLocation(position: Coordinates) {
        tell(FakeTflSettings.POSITION, FakeTflSettings.position(position.latitude, position.longitude))
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
        )
    }

    /** As if for the first time that day, with nothing loaded. */
    protected fun open() {
        opened?.close()
        opened = ActivityScenario.launch(MainActivity::class.java)
        find("Get to")
    }

    protected fun goBack() {
        ui.waitForIdle()
        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    /** What waits for that long then goes on. The clock that the app reads stays as it is. */
    protected fun passes(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    /** The database and the made-up TfL answer on threads of their own. */
    protected fun waitFor(what: String, condition: () -> Boolean) = try {
        ui.waitUntil(what, timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("Waited in vain for $what. The screen shows ${words()}", e)
    }

    protected fun nodes(matcher: SemanticsMatcher): List<SemanticsNode> =
        ui.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false)

    /** All that the screen says, from its top down. */
    protected fun words(): List<String> = nodes(hasAnyWords).sortedBy { it.boundsInWindow.top }.flatMap { it.words }

    /** With exactly these words, but not what was typed. */
    protected fun saying(words: String) = hasText(words) and !hasSetTextAction() or hasContentDescription(words)

    protected fun find(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        waitFor(matcher.description) { nodes(matcher).isNotEmpty() }
        return ui.onAllNodes(matcher).onFirst()
    }

    protected fun find(words: String) = find(saying(words))

    protected fun findPart(ofWords: String) = find(hasText(ofWords, substring = true) and !hasSetTextAction())

    /** Not by its place on the screen, which can change under the tap while the page still loads. */
    protected fun tap(words: String) {
        val button = find(words)
        if (SemanticsActions.OnClick in button.fetchSemanticsNode().config) {
            button.performSemanticsAction(SemanticsActions.OnClick)
        } else {
            button.performClick()
        }
    }

    /** Into the field with this [label], or the first without one. */
    protected fun type(text: String, label: String? = null) =
        find(if (label == null) hasSetTextAction() else hasSetTextAction() and hasText(label)).performTextReplacement(text)

    protected fun search(text: String) {
        type(text)
        tap("Search")
    }

    /** Nothing in the app opens them any more, so this asks as its button did. */
    protected fun openSavedStops() {
        ui.waitForIdle()
        activity.onActivity { ViewModelProvider(it)[StopsViewModel::class.java].open() }
        find("Add stop")
    }

    /** From the saved stops, and back to them. Without [walkSeconds] the walk time depends on the position. */
    protected fun saveStop(name: String, walkSeconds: Int? = 240) {
        tap("Add stop")
        search(name.substringBefore(' '))
        tap(name)
        find("Save stop")
        type(name)
        type(walkSeconds?.toString().orEmpty(), label = "Exact walk time in seconds (optional)")
        tap("Save")
        find("Add stop")
        find(name)
    }

    /** From the screen that opens the app. */
    protected fun openStop(name: String) {
        openSavedStops()
        tap(name)
        find("Edit stop")
    }

    /** From the search for the address of a place. */
    protected fun chooseAddress(address: Address) {
        findPart("Address of ")
        search(address.typed)
        findPart(address.shown).performClick()
    }

    /** From the screen that opens the app, to the ways to get to the place. */
    protected fun setPlaceAndGo(name: String, address: Address) {
        tap(name)
        chooseAddress(address)
        find("Plan again")
    }

    /** From the screen that opens the app. The app may refuse. */
    protected fun tryToAddPlace(name: String, address: Address) {
        tap("Add a place")
        chooseAddress(address)
        find("Change address")
        type(name)
        tap("Save")
    }

    /** As [tryToAddPlace], and back to the screen that opens the app. */
    protected fun addPlace(name: String, address: Address) {
        tryToAddPlace(name, address)
        find("Edit $name")
    }

    /** From the screen that opens the app or one that chooses an end, to the ways. */
    protected fun goToStop(name: String) {
        search(name.substringBefore(' '))
        tap(name)
        find("Plan again")
    }

    /** From the ways. */
    protected fun change(what: String) {
        tap("Change start, destination or time")
        tap("Change $what")
    }

    /** Where [kind] is offered. */
    protected fun enterTime(kind: String, time: LocalDateTime) {
        tap(kind)
        type(time.format("dd/MM/yyyy"), label = "Date")
        spin(time.hour, time.minute)
    }

    /** Stops the wheels of the time there. Robolectric cannot spin them by touch. */
    private fun spin(hour: Int, minute: Int) {
        var wheels = emptyList<NumberPicker>()
        waitFor("the wheels of the time") {
            activity.onActivity { wheels = it.window.decorView.wheels() }
            wheels.size == 2
        }
        for ((wheel, value) in wheels.zip(listOf(hour, minute))) {
            activity.onActivity {
                val old = wheel.value
                wheel.value = value
                if (old != value) shadowOf(wheel).onValueChangeListener.onValueChange(wheel, old, value)
            }
            ui.waitForIdle()
        }
    }

    private fun View.wheels(): List<NumberPicker> = when (this) {
        is NumberPicker -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).wheels() }
        else -> emptyList()
    }

    /** Oldest first. Not those for a walk alone. */
    protected fun journeyRequests(): List<JourneyRequest> =
        app.requests.filter { it.parameters["mode"] != "walking" }.mapNotNull(::journeyRequest)

    /** The one with this description, once the app has moved it to what it is to show. */
    protected fun map(description: String): RecordedMap {
        find(description)
        waitFor("a map to show") { recordedMap()?.onScreen(testStop) != null }
        return recordedMap()!!
    }

    private fun recordedMap(): RecordedMap? {
        var map: RecordedMap? = null
        activity.onActivity { map = it.window.decorView.descendants().firstNotNullOfOrNull { view -> view as? MapView }?.recorded }
        return map
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
    }

    protected fun bounds(words: String): Rect = find(words).fetchSemanticsNode().boundsInWindow
}

/** However many decimals the request gives it. */
fun Url.has(place: Coordinates): Boolean {
    val numbers = Regex("""-?\d+\.\d+""").findAll(decoded).map { it.value.toDouble() }.toList()
    return listOf(place.latitude, place.longitude).all { part -> numbers.any { abs(it - part) < 0.001 } }
}

val Url.decoded: String get() = Uri.decode(toString()).replace('+', ' ')
