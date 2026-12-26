package net.interstellarai.leavenow.ui

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import org.junit.rules.ExternalResource
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/** Shows content in an activity of its own, which it closes after the test. */
class ShownTexts : ExternalResource() {
    private var activity: ActivityController<ComponentActivity>? = null

    override fun after() {
        activity?.close()
    }

    /** The texts on the screen, by what they say. */
    operator fun invoke(fontScale: Float = 1f, content: @Composable () -> Unit): Map<String, SemanticsNode> {
        activity?.close()
        RuntimeEnvironment.setFontScale(fontScale)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).also { activity = it }
        controller.get().setTheme(android.R.style.Theme_Material_NoActionBar)
        controller.setup()
        controller.get().setContent { LeaveNowTheme(content) }
        shadowOf(Looper.getMainLooper()).idle()
        val composeView = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        return (composeView.getChildAt(0) as RootForTest).semanticsOwner
            .getAllSemanticsNodes(mergingEnabled = false)
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.let { it.single().text to node } }
            .toMap()
    }
}
