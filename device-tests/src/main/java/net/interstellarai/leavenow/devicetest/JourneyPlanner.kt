package net.interstellarai.leavenow.devicetest

import android.net.Uri
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.regex.Pattern
import kotlin.math.abs

val LONDON: ZoneId = ZoneId.of("Europe/London")

/**
 * What the app is taken to call what choosing a place or a time needs. An issue that builds one may choose another
 * name here, and change how [JourneyPlanner] operates it, but not change what a test asserts.
 */
object PlannerWords {
    const val LEAVE_AT = "Leave at"
    const val ARRIVE_BY = "Arrive by"
    const val ADD_PLACE = "Add a place"
    const val CHANGE_ADDRESS = "Change address"

    val plannedFor: Pattern = Pattern.compile("(Leaving|Arriving) .*")

    /** The description of a button. */
    const val CHANGE_ENDS = "Change start or destination"
    const val CHANGE_START = "Change start"
    const val CHANGE_DESTINATION = "Change destination"

    fun editPlace(name: String) = "Edit $name"

    /** About addresses too, so not only that there are no stops. */
    val nothingFound: Pattern =
        Pattern.compile("(?is).*\\b(nothing|no (results?|match(es)?|places?|stops?(,| or) .*address\\w*))\\b.*")
    val addressesNotLookedUp: Pattern =
        Pattern.compile("(?is)(?=.*\\baddress(es)?\\b)(?=.*(could not|couldn.t|cannot|can.t|unavailable)).*")
    val placesNotRead: Pattern =
        Pattern.compile("(?is)(?=.*\\bsaved\\b.*\\bplaces\\b)(?=.*(could not|couldn.t|cannot|can.t)).*")
    val nameIsTaken: Pattern =
        Pattern.compile("(?is)(?=.*\\b(name|called|place)\\b)(?=.*\\b(taken|already|in use)\\b).*")
    val notStoredSafely: Pattern = Pattern.compile(
        "(?is)(?=.*(could not|couldn.t|cannot|can.t))(?=.*\\b(safely|securely|encrypt(ed)?)\\b).*",
    )
    val timeHasPassed: Pattern = Pattern.compile("(?is).*\\btime\\b.*\\b(passed|past)\\b.*")
    val cannotCatch: Pattern = Pattern.compile("(?is).*\\b(cannot|can.t|can no longer)\\b.*\\bcatch\\b.*")
    val cannotMake: Pattern = Pattern.compile("(?is).*\\b(cannot|can.t|can no longer)\\b.*\\b(make|catch)\\b.*")
    val earlier: Pattern = Pattern.compile("(?is).*\\bearlier\\b.*")
}

/** An address that the test's TfL knows by [typed], and calls [shown] with its borough. */
class Address(val typed: String, shown: String, val position: Position) {
    /** Unlike [typed], so that what the user typed does not pass for a result. */
    val shown: Pattern = containing(shown)

    companion object {
        val EXAMPLE_ROAD = Address("12 Example Rd", "12 Example Road", Position(51.5402, -0.1431))
        val SAMPLE_STREET = Address("34 Sample St", "34 Sample Street", Position(51.5457, -0.0553))
        val MOCK_LANE = Address("56 Mock Ln", "56 Mock Lane", Position(51.4613, -0.1157))

        /** TfL knows one in Camden by this name too. */
        val MOCK_HILL_IN_CROYDON = Address("Mock Hill", "Croydon", Position(51.3801, -0.0912))
    }
}

/** Matches a text with all of [words] in it, in any order. */
fun containing(vararg words: String): Pattern =
    Pattern.compile("(?is)" + words.joinToString("") { "(?=.*\\b${Pattern.quote(it)}\\b)" } + ".*")

/** What TfL was asked for. [timeIs] is `Departing`, also when it was left out, or `Arriving`. */
data class JourneyRequest(
    val from: Position,
    val to: Position,
    val timeIs: String,
    val date: String?,
    val time: String?,
) {
    /** Also when the app says what time it is now. */
    val leavesNow: Boolean
        get() {
            if (timeIs != "Departing") return false
            val asked = LocalDateTime.parse(
                (date ?: return time == null) + (time ?: return false),
                DateTimeFormatter.ofPattern("yyyyMMddHHmm"),
            )
            return abs(ChronoUnit.MINUTES.between(LocalDateTime.now(LONDON), asked)) <= 5
        }

    fun arrivesBy(time: LocalDateTime) = timeIs == "Arriving" &&
        date == time.format(DateTimeFormatter.BASIC_ISO_DATE) &&
        this.time == time.format(DateTimeFormatter.ofPattern("HHmm"))
}

/** Null for any other request, such as one with a text to look up or one for a walk alone. */
fun Uri.toJourneyRequest(): JourneyRequest? {
    if (!isForJourneys || getQueryParameter("mode") == "walking") return null
    val (_, _, from, _, to) = pathSegments
    return JourneyRequest(
        from.toPosition() ?: return null,
        to.toPosition() ?: return null,
        getQueryParameter("timeIs")?.lowercase()?.replaceFirstChar(Char::uppercase) ?: "Departing",
        getQueryParameter("date"),
        getQueryParameter("time"),
    )
}

/** For stops, or for the places that a text can mean. */
val Uri.isSearch: Boolean
    get() = path.orEmpty().endsWith("/Search") ||
        isForJourneys && listOf(pathSegments[2], pathSegments[4]).any { it.toPosition() == null }

private val Uri.isForJourneys get() = pathSegments.firstOrNull() == "Journey"

private fun String.toPosition(): Position? {
    val numbers = split(",").map { it.toDoubleOrNull() ?: return null }
    return if (numbers.size == 2) Position(numbers[0], numbers[1]) else null
}

fun Position.isNear(other: Position) =
    abs(latitude - other.latitude) < 0.001 && abs(longitude - other.longitude) < 0.001

/** Plans journeys on the app's screens. What is not built yet fails its assertion, as [Phone.expect] does. */
class JourneyPlanner(private val phone: Phone) {
    private val field = By.clazz("android.widget.EditText")

    /** Only where the ways are shown. */
    private val planAgain = By.text("Plan again")

    /** Expects the app to have just been opened. */
    fun open() = phone.find(By.text(TripWords.GET_TO))

    /** From the page with the ways, to the screen that chooses an end: [PlannerWords.CHANGE_START] or the other. */
    fun pick(end: String): UiObject2 {
        phone.tapUntil(By.text(end), By.desc(PlannerWords.CHANGE_ENDS))
        return phone.tapUntil(field, By.text(end))
    }

    /** From the screen that opens the app or one that chooses an end, to the ways. */
    fun goToStop(name: String) {
        // Not the whole name, which would then be in the field as well as in the result.
        phone.find(field).text = name.substringBefore(' ')
        phone.tapUntil(By.text(name), By.text("Search"))
        phone.tapUntil(planAgain, By.text(name))
    }

    /** From any screen with a search. */
    fun search(text: String) {
        phone.find(field).text = text
        phone.tap("Search")
    }

    private fun expectAddressSearch() = phone.expect(By.text(TripWords.addressOf))

    /** From the search for an address. */
    fun chooseAddress(address: Address) {
        search(address.typed)
        phone.expect(By.pkg(APP).text(address.shown)).click()
    }

    /** As [goToStop]. */
    fun goToAddress(address: Address) {
        chooseAddress(address)
        phone.expect(planAgain)
    }

    /** As [goToStop]. */
    fun goToSavedPlace(name: String) {
        phone.expectInList(By.text(name)).click()
        phone.expect(planAgain)
    }

    /** As [goToStop], by choosing a place that is not set yet. */
    fun setPlaceAndGo(name: String, address: Address) {
        phone.expectInList(By.text(name)).click()
        expectAddressSearch()
        goToAddress(address)
    }

    /** From the ways, back to the screen that opens the app. */
    fun startAgain() {
        phone.goBack()
        open()
    }

    /** From the screen that opens the app, and back to it. */
    fun addPlace(name: String, address: Address) {
        tryToAddPlace(name, address)
        phone.expectInList(By.desc(PlannerWords.editPlace(name)))
    }

    /** From the screen that opens the app. The app may refuse. */
    fun tryToAddPlace(name: String, address: Address) {
        phone.expectInList(By.text(PlannerWords.ADD_PLACE)).click()
        expectAddressSearch()
        chooseAddress(address)
        phone.expect(By.text("Save"))
        phone.find(field).text = name
        phone.tap("Save")
    }

    /** From the screen that opens the app, and back to it. */
    fun changeAddress(name: String, address: Address) {
        phone.expectInList(By.desc(PlannerWords.editPlace(name))).click()
        phone.expect(By.text(PlannerWords.CHANGE_ADDRESS)).click()
        expectAddressSearch()
        chooseAddress(address)
        phone.expect(By.text("Save")).click()
        phone.expectInList(By.desc(PlannerWords.editPlace(name)))
    }

    /** From the screen that opens the app, and back to it. */
    fun removePlace(name: String) {
        phone.expectInList(By.desc(PlannerWords.editPlace(name))).click()
        phone.expect(By.text("Remove")).click()
        val question = By.hasDescendant(By.text("Remove this place?"))
        phone.expect(By.text("Remove").hasAncestor(question)).click()
        phone.expect("the places without $name") {
            val words = phone.wordsInList()
            Unit.takeIf { TripWords.GET_TO in words && name !in words }
        }
    }

    /** [choice] is [PlannerWords.LEAVE_AT] or [PlannerWords.ARRIVE_BY]. [time] is what the user enters. */
    fun chooseTime(choice: String, time: LocalDateTime) {
        // Results only say what they were planned for until that is tapped.
        if (!phone.shows(choice)) phone.expect(By.text(PlannerWords.plannedFor)).click()
        enterTime(choice, time)
    }

    /** Where [choice] is offered. */
    fun enterTime(choice: String, time: LocalDateTime) {
        phone.expect(By.text(choice)).click()
        val (dateField, timeField) = phone.expect("a field for the date and one for the time") {
            // A field to search in can be above them.
            phone.findAll(field).takeIf { it.size >= 2 }?.takeLast(2)
        }
        dateField.text = time.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        timeField.text = time.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    /** From the ways, to those for another time. Expects TfL to be asked for the time, as London time. */
    fun planFor(choice: String, time: LocalDateTime) {
        chooseTime(choice, time)
        phone.find(planAgain).click()
        val timeIs = if (choice == PlannerWords.ARRIVE_BY) "Arriving" else "Departing"
        val date = time.format(DateTimeFormatter.BASIC_ISO_DATE)
        val clockTime = time.format(DateTimeFormatter.ofPattern("HHmm"))
        // The old ones stay until TfL answers.
        val plannedFor = containing(if (choice == PlannerWords.ARRIVE_BY) "Arriving" else "Leaving", at = time)
        phone.expect("results from asking TfL for journeys $timeIs $date $clockTime") {
            requests().lastOrNull()?.takeIf {
                phone.nodes().any { node -> node.says(plannedFor) } &&
                    it.timeIs == timeIs && it.date == date && it.time == clockTime
            }
        }
    }

    /** Those for journeys, oldest first. */
    fun requests(): List<JourneyRequest> = phone.requests().mapNotNull { it.toJourneyRequest() }
}
