package app.maxus9.dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/** Android retains display lists on hardware. On a software canvas, flatten only
 * the fixed Drive controls. The original buttons still handle input and accessibility. */
internal class DriveStrip(context: Context) : LinearLayout(context) {
    private var image: Bitmap? = null
    private var valid = false
    private var touching = false
    private var interactiveUntil = 0L

    init { setWillNotDraw(false) }

    fun discardImage() {
        valid = false
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) image = null
        valid = false
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // Leave the native pressed/ripple animation entirely to the original views.
        val handled = super.dispatchTouchEvent(event)
        touching = handled && event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        interactiveUntil = SystemClock.uptimeMillis() + 1000
        return handled
    }

    override fun draw(c: Canvas) {
        if (c.isHardwareAccelerated || touching || hasFocus() || isHovered || width <= 0 || height <= 0 ||
            SystemClock.uptimeMillis() < interactiveUntil) {
            super.draw(c)
            return
        }
        for (i in 0 until childCount) {
            val tab = getChildAt(i)
            if (tab.isPressed || tab.isHovered) {
                super.draw(c)
                return
            }
        }
        val bitmap = image ?: dashboardBitmap(resources, width, height).also { image = it }
        if (!valid) {
            bitmap.eraseColor(Palette.NIGHT)
            super.draw(Canvas(bitmap))
            valid = true
        }
        c.drawBitmap(bitmap, 0f, 0f, null)
    }
}

/** One outstanding callback per Gauges panel. Each moving element keeps its own
 * deadline, so starting a needle cannot postpone a pulse or restart the other dial. */
internal class DriveMotion(private val host: View) : Runnable {
    private val needles = arrayOfNulls<View>(2)
    private val due = LongArray(2) { Long.MAX_VALUE }
    private var strip: Runnable? = null
    private var stripDue = Long.MAX_VALUE
    private var pending = Long.MAX_VALUE

    fun needle(index: Int, view: View, now: Long) {
        if (needles[index] != null) return
        needles[index] = view
        due[index] = now + 32
        schedule()
    }

    fun wire(task: Runnable?) {
        strip = task
        stripDue = if (task == null) Long.MAX_VALUE else SystemClock.uptimeMillis() + 64
        schedule()
    }

    private fun schedule() {
        val next = minOf(stripDue, due[0], due[1])
        if (next == pending) return
        if (pending != Long.MAX_VALUE) host.removeCallbacks(this)
        pending = next
        if (next != Long.MAX_VALUE) host.postDelayed(this, maxOf(0L, next - SystemClock.uptimeMillis()))
    }

    override fun run() {
        val now = SystemClock.uptimeMillis()
        pending = Long.MAX_VALUE
        for (i in needles.indices) {
            if (due[i] > now) continue
            due[i] = Long.MAX_VALUE
            needles[i]?.invalidate()
            needles[i] = null
        }
        if (stripDue <= now) {
            stripDue = Long.MAX_VALUE
            strip?.run()
        }
        schedule()
    }

    fun stop() {
        host.removeCallbacks(this)
        pending = Long.MAX_VALUE
        strip = null
        stripDue = Long.MAX_VALUE
        needles.fill(null)
        due.fill(Long.MAX_VALUE)
    }
}
