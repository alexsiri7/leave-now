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

    private val composes: Map<String, String> = runBlocking {
        Res.allStringResources.mapValues { getString(it.value) } +
            Res.allPluralStringResources.mapValues { getPluralString(it.value, 2) }
    }

    @Suppress("DiscouragedApi")
    private fun androids(name: String): String {
        fun id(type: String) = app.resources.getIdentifier(name, type, app.packageName)
        return if (name in Res.allStringResources) app.getString(id("string")) else app.resources.getQuantityString(id("plurals"), 2)
    }

    @Test
    fun `Android and Compose read each text the same`() {
        assertTrue(composes.size > 100)
        for ((name, text) in composes) assertEquals(name, androids(name), text)
    }

    @Test
    fun `each text only has values that Compose fills in`() {
        for ((name, text) in composes) {
            assertTrue("$name: $text", "%" !in text.replace(Regex("""%\d+\$[sd]"""), ""))
        }
    }
}
