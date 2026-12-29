package net.interstellarai.leavenow.map

import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KeepDragsFromPageTest {
    @Test
    fun `a drag that starts on the map is kept from the page that it scrolls with, and still reaches the map`() {
        val context = RuntimeEnvironment.getApplication()
        val asked = mutableListOf<Boolean>()
        val page = object : FrameLayout(context) {
            override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                asked += disallowIntercept
            }
        }
        val touches = mutableListOf<Int>()
        val map = object : View(context) {
            override fun onTouchEvent(event: MotionEvent) = touches.add(event.actionMasked)
        }
        page.addView(map)
        map.keepDragsFromPage()

        val actions = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE)
        for (action in actions) map.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, 0f, 0f, 0))

        assertEquals(listOf(true), asked)
        assertEquals(actions, touches)
    }
}
