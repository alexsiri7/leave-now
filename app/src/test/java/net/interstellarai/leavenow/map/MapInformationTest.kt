package net.interstellarai.leavenow.map

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.press
import net.interstellarai.leavenow.ui.text
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Without Compose's test rule, which waits forever for a dialog with a link in its text. */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class,
    qualifiers = "w360dp-h800dp-xhdpi",
    instrumentedPackages = [MAPLIBRE],
    shadows = [
        RecordedMapView::class, RecordedMap::class, RecordedProjection::class, RecordedStyle::class,
        RecordedSource::class,
    ],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapInformationTest {
    @get:Rule
    val shown = ShownTexts()

    @Test
    fun `finding the credit - a map's information credits OpenStreetMap contributors`() {
        val london = MapCamera(Coordinates(51.4, -0.2), Coordinates(51.6, 0.0))
        val map = shown.nodes { LondonMap(london, emptyList(), emptyList(), null, "Map", 0.dp, 0.dp, {}) }

        map.single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Map information") }.press()
        val texts = shown.nodesOfAllWindows().mapNotNull { it.text }
        assertTrue("$texts", texts.any { "OpenStreetMap contributors" in it })
    }
}
