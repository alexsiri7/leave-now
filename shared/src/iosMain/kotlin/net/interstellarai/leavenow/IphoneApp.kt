package net.interstellarai.leavenow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.delay
import net.interstellarai.leavenow.location.TRAFALGAR_SQUARE
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.toLondonTime
import platform.Foundation.NSProcessInfo
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * A first page to prove the shared code on an iPhone. The app's own pages take its place once they are shared too.
 * Until the location is, every way starts at Trafalgar Square.
 */
@Suppress("unused", "FunctionName") // Called from Swift.
fun MainViewController() = ComposeUIViewController {
    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface(Modifier.fillMaxSize()) { GetTo(remember { TflClient(Darwin.create()) }) }
    }
}

/** What to search for and go to at once, for a try without anyone to type. */
private val wanted = NSProcessInfo.processInfo.environment["LEAVE_NOW_GO_TO"] as? String

@Composable
private fun GetTo(tfl: TflClient) = Column(
    Modifier.safeDrawingPadding().padding(16.dp),
    Arrangement.spacedBy(12.dp),
) {
    var query by remember { mutableStateOf(wanted.orEmpty()) }
    var stops by remember { mutableStateOf(emptyList<StopSearchResult>()) }
    var destination by remember { mutableStateOf<StopSearchResult?>(null) }
    var ways by remember { mutableStateOf(emptyList<Journey>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query) {
        destination = null
        ways = emptyList()
        stops = emptyList()
        problem = null
        if (query.trim().length < 3) return@LaunchedEffect
        delay(600.milliseconds)
        problem = problemIn { stops = tfl.searchStops(query).filter { it.coordinates != null } }
        if (query == wanted) destination = stops.firstOrNull()
    }
    LaunchedEffect(destination) {
        val end = destination?.coordinates ?: return@LaunchedEffect
        problem = problemIn { ways = tfl.journeys(TRAFALGAR_SQUARE, end) }
    }
    Text("Get to", style = MaterialTheme.typography.headlineLarge)
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Stop or station") }, singleLine = true)
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val end = destination
        if (end == null) {
            items(stops) { stop ->
                Text(
                    stop.name,
                    Modifier.fillMaxWidth().clickable { destination = stop }.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        } else {
            item { Text("From Trafalgar Square to ${end.name}", style = MaterialTheme.typography.titleMedium) }
            items(ways) { Way(it) }
        }
    }
}

@Composable
private fun Way(way: Journey) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
        Text("${clock(way.startsAt)} – ${clock(way.arrivesAt)}", style = MaterialTheme.typography.titleLarge)
        val rides = way.legs.filterIsInstance<JourneyLeg.Ride>().map { it.name }
        Text(rides.ifEmpty { listOf("Walk") }.joinToString(", "))
    }
}

private fun clock(time: Instant) = time.toLondonTime().time.toString().take(5)

/** Null when [ask] succeeds. */
private suspend fun problemIn(ask: suspend () -> Unit): String? = try {
    ask()
    null
} catch (e: TflException) {
    "TfL could not be asked: ${e.failure}"
}
