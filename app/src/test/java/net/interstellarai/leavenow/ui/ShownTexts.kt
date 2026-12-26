package net.interstellarai.leavenow.ui

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import org.junit.rules.ExternalResource
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.time.Duration

/** Shows content in an activity of its own, which it closes after the test. */
class ShownTexts : ExternalResource() {
    private var activity: ActivityController<ComponentActivity>? = null

    override fun after() {
        activity?.close()
        // Compose keeps one frame dispatcher for all tests. A frame still due would be dropped with this test, and the
        // dispatcher would wait for it in the next one.
        settle()
    }

    /** Long enough for what changed after the first frame to be drawn too. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))

    /** The texts on the screen, by what they say. */
    operator fun invoke(fontScale: Float = 1f, content: @Composable () -> Unit): Map<String, SemanticsNode> =
        nodes(fontScale, content)
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.let { it.single().text to node } }
            .toMap()

    /** Everything on the screen. */
    fun nodes(fontScale: Float = 1f, content: @Composable () -> Unit): List<SemanticsNode> {
        activity?.close()
        RuntimeEnvironment.setFontScale(fontScale)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).also { activity = it }
        controller.get().setTheme(android.R.style.Theme_Material_NoActionBar)
        controller.setup()
        controller.get().setContent { LeaveNowTheme(content) }
        settle()
        val composeView = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        return (composeView.getChildAt(0) as RootForTest).semanticsOwner
            .getAllSemanticsNodes(mergingEnabled = false)
    }
}

internal fun SemanticsNode.linesOfText(): List<String> {
    val results = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action!!(results)
    val layout = results.single()
    return (0 until layout.lineCount).map {
        layout.layoutInput.text.text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim()
    }
}
