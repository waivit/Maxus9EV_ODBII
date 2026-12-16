package app.maxus9.dash

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Reports a clear sideways swipe: +1 = next page (finger moves left), -1 = previous. */
@SuppressLint("ViewConstructor")               // only ever created in code
class SwipeFrame(context: Context, private val onSwipe: (Int) -> Unit) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val distance = 60 * resources.displayMetrics.density
    private var x0 = 0f
    private var y0 = 0f

    private fun sideways(e: MotionEvent, min: Float) =
        abs(e.x - x0) > min && abs(e.x - x0) > 1.5f * abs(e.y - y0)

    /** Takes the gesture away from a tab only once it is clearly sideways. */
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.x; y0 = e.y }
        return e.actionMasked == MotionEvent.ACTION_MOVE && sideways(e, 2f * slop)
    }

    @SuppressLint("ClickableViewAccessibility")     // the tabs do the same with a tap
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && sideways(e, distance)) onSwipe(if (e.x < x0) 1 else -1)
        return true
    }
}
