package net.interstellarai.leavenow.ui

import android.content.Intent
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

/** Shows content in an activity of its own, or an activity of the app, which it closes after the test. */
class ShownTexts : ExternalResource() {
    private var activity: ActivityController<out ComponentActivity>? = null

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
        nodes(fontScale, content).byText()

    /** Everything on the screen. */
    fun nodes(fontScale: Float = 1f, content: @Composable () -> Unit): List<SemanticsNode> {
        activity?.close()
        RuntimeEnvironment.setFontScale(fontScale)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).also { activity = it }
        controller.get().setTheme(android.R.style.Theme_Material_NoActionBar)
        controller.setup()
        controller.get().setContent { LeaveNowTheme(content) }
        settle()
        return controller.get().shownNodes()
    }

    /** Everything on the screen that is open already, once [time] has passed. */
    fun nodesAfter(time: Duration): List<SemanticsNode> {
        shadowOf(Looper.getMainLooper()).idleFor(time)
        settle()
        return activity!!.get().shownNodes()
    }

    /** The texts that [opened] shows, as [invoke] gives them. */
    fun textsOf(opened: Class<out ComponentActivity>, intent: Intent? = null): Map<String, SemanticsNode> {
        activity?.close()
        val controller = Robolectric.buildActivity(opened, intent).also { activity = it }
        controller.setup()
        settle()
        return controller.get().shownNodes().byText()
    }

    /** The texts of the activity that is open already, once it has [intent] too. */
    fun textsAfter(intent: Intent): Map<String, SemanticsNode> {
        activity!!.newIntent(intent)
        return nodesAfter(Duration.ZERO).byText()
    }
}

private fun ComponentActivity.shownNodes(): List<SemanticsNode> {
    val composeView = findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
    return (composeView.getChildAt(0) as RootForTest).semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
}

private fun List<SemanticsNode>.byText(): Map<String, SemanticsNode> =
    mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.let { it.single().text to node } }.toMap()

internal val SemanticsNode.text get() = config.getOrNull(SemanticsProperties.Text)?.single()?.text

/** Its own and those of all in it. */
internal fun SemanticsNode.texts(): List<String> = listOfNotNull(text) + children.flatMap { it.texts() }

/** As a tap does, on whatever around this text takes one. */
internal fun SemanticsNode.press() {
    generateSequence(this) { it.parent }.firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }.action!!()
    shadowOf(Looper.getMainLooper()).idle()
}

internal fun SemanticsNode.linesOfText(): List<String> {
    val results = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action!!(results)
    val layout = results.single()
    return (0 until layout.lineCount).map {
        layout.layoutInput.text.text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim()
    }
}
