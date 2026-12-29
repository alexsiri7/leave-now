package net.interstellarai.leavenow.ui

import android.app.Application
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.allPluralStringResources
import net.interstellarai.leavenow.allStringResources
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** There is one copy of the texts, which Compose and Android read by different rules. */
@OptIn(ExperimentalResourceApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TextsTest {
    private val app = RuntimeEnvironment.getApplication()

    /** Both readings of each text, by its name. In English, the quantities 1 and 2 have all the forms of a plural. */
    private val texts: Map<String, Pair<String, String>> = runBlocking {
        Res.allStringResources.mapValues { (name, text) -> app.getString(id("string", name)) to getString(text) } +
            Res.allPluralStringResources.flatMap { (name, text) ->
                listOf(1, 2).map { quantity ->
                    val androids = app.resources.getQuantityText(id("plurals", name), quantity).toString()
                    "$name for $quantity" to (androids to getPluralString(text, quantity))
                }
            }
    }

    @Suppress("DiscouragedApi")
    private fun id(type: String, name: String) = app.resources.getIdentifier(name, type, app.packageName)

    @Test
    fun `Android and Compose read each text the same`() {
        assertTrue(texts.size > 100)
        for ((name, readings) in texts) assertEquals(name, readings.first, readings.second)
    }

    @Test
    fun `each text only has values that Compose fills in`() {
        for ((name, readings) in texts) {
            val text = readings.second
            assertTrue("$name: $text", "%" !in text.replace(Regex("""%\d+\$[sd]"""), ""))
        }
    }
}
