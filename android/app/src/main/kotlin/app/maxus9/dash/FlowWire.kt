@file:Suppress("ViewConstructor") // The dashboard creates these views in Kotlin with a car profile.

package app.maxus9.dash

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.SystemClock
import android.view.View
import app.maxus9.dash.core.Flow
import app.maxus9.dash.core.Flow.Kind

/** Only this strip animates. It never calls back into the reader or the rest of the dashboard. */
internal class FlowWire(context: Context, private val motion: DriveMotion? = null) : View(context), Runnable {
    private val dp = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    // Keep the two most recent geometries (normally traction and split regen).
    // Timing and phase are live state, never stored with the pixels.
    private class Track {
        val measure = PathMeasure()
        var length = 0f
            private set

        fun setPath(path: Path) {
            measure.setPath(path, false)
            length = measure.length
        }
    }

    private class Route(val bitmap: Bitmap) {
        var key = -1
        val main = Track()
        val branch = Track()
        val inlet = Track()
    }
    private var track: Route? = null
    private var previous: Route? = null
    private val dashed = DashPathEffect(floatArrayOf(6*dp, 7*dp), 0f)
    private val transform = Matrix()
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val outgoingDot = Pulse(4f*dp, Palette.BLUE)
    private val incomingDot = Pulse(4f*dp, Palette.GREEN, backwards = true)
    private val auxDot = Pulse(2.7f*dp, Palette.BLUE)
    private var reverse = false
    private var top = false
    private var bottom = false
    private var period = 2000L
    private var visible = false
    private var scheduled = false
    private var started = 0L
    private val moving get() = top || bottom
    private val split get() = reverse && bottom

    fun show(flow: Flow, hasAux: Boolean) {
        val incoming = flow.kind == Kind.REGEN || flow.kind == Kind.CHARGING || flow.kind == Kind.INCOMING
        val outgoing = flow.kind == Kind.DRIVING || flow.kind == Kind.STANDING
        // DC/DC output is sampled separately. A dashed fork suggests a possible path only.
        val lower = hasAux && (outgoing || flow.kind == Kind.REGEN) && (flow.aux ?: 0.0) >= Flow.NOTHING
        val upper = incoming || (outgoing && (!hasAux || flow.rest == null || flow.rest >= Flow.NOTHING))
        val ms = when (flow.kind) {
            Kind.CHARGING -> 3200L
            Kind.REGEN -> if (lower) 1600L else 2400L
            Kind.INCOMING -> 2400L
            else -> 2000L
        }
        if (reverse != incoming || top != upper || bottom != lower || period != ms) {
            reverse = incoming
            top = upper
            bottom = lower
            period = ms
            started = SystemClock.uptimeMillis()
            selectRoute()
            invalidate()
        }
        schedule()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        schedule()
    }

    override fun onDetachedFromWindow() {
        visible = false
        schedule()
        super.onDetachedFromWindow()
    }

    private fun schedule() {
        val animate = visible && moving && ValueAnimator.areAnimatorsEnabled()
        if (scheduled == animate) return
        scheduled = animate
        if (motion != null) motion.wire(if (animate) this else null)
        else if (animate) postDelayed(this, 64L) else removeCallbacks(this)
    }

    override fun run() {
        scheduled = false
        if (visible && moving) invalidate()
        schedule()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        previous = null
        track = null
        selectRoute()
    }

    private fun selectRoute() {
        if (width <= 0 || height <= 0) return
        val key = (if (reverse) 4 else 0) or (if (top) 2 else 0) or (if (bottom) 1 else 0)
        if (track?.key == key) return
        val next = previous ?: Route(dashboardBitmap(resources, width, height))
        previous = track
        track = next
        if (next.key == key) return
        next.key = key
        drawRoute(next)
    }

    private fun drawRoute(route: Route) {
        val bitmap = route.bitmap
        val main = route.main
        val branch = route.branch
        val inlet = route.inlet
        bitmap.eraseColor(Palette.NIGHT)
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val mid = h * .5f
        val elbow = w * .49f
        val radius = minOf(15 * dp, h * .115f, w * .18f)
        val head = minOf(7 * dp, w * .08f, h * .09f)
        val end = w-3*dp
        fun arrow(tip: Float, cy: Float, left: Boolean) {
            val tail = if (left) tip+head else tip-head
            pen.strokeWidth = dp * 2.6f
            pen.color = if (left) Palette.GREEN else Palette.BLUE
            canvas.drawLine(tip, cy, tail, cy-head, pen)
            canvas.drawLine(tip, cy, tail, cy+head, pen)
        }
        fun route(lower: Boolean, enabled: Boolean, measure: Track) {
            val y = if (lower) h * .75f else h * .25f
            val r = if (lower) radius else -radius
            val path = Path().apply {
                if (split) {
                    moveTo(elbow, mid)
                } else {
                    moveTo(if (lower && top) elbow - radius else 0f, mid)
                    lineTo(elbow - radius, mid)
                    quadTo(elbow, mid, elbow, mid+r)
                }
                lineTo(elbow, y-r)
                quadTo(elbow, y, elbow+radius, y)
                lineTo(end, y)
            }
            measure.setPath(path)
            val left = reverse && !lower
            pen.style = Paint.Style.STROKE
            pen.color = when {
                !enabled -> Palette.LINE
                left -> 0xff216a5d.toInt()
                split -> 0xff5495be.toInt()
                else -> 0xff2d6188.toInt()
            }
            pen.strokeWidth = dp * (if (lower) 3f else 5f)
            if (split && lower) pen.pathEffect = dashed
            canvas.drawPath(path, pen)
            pen.pathEffect = null
            if (!enabled) return
            when {
                !left -> arrow(end, y, false)
                split -> arrow(w*.76f, y, true)
                else -> arrow(2*dp, mid, true)
            }
        }
        if (split) {
            route(false, true, inlet)
            route(true, true, branch)
            val pack = Path().apply { moveTo(0f, mid); lineTo(elbow, mid) }
            main.setPath(pack)
            pen.color = 0xff216a5d.toInt()
            pen.strokeWidth = dp * 5f
            canvas.drawPath(pack, pen)
            arrow(2*dp, mid, true)
            pen.style = Paint.Style.FILL
            canvas.drawCircle(elbow, mid, head, pen)
            pen.color = Palette.NIGHT
            canvas.drawCircle(elbow, mid, head*.58f, pen)
            return
        }
        if (!reverse && (bottom || !moving)) route(true, bottom, branch)
        if (top || !moving) route(false, top, main)
    }

    override fun onDraw(canvas: Canvas) {
        val route = track ?: return
        canvas.drawBitmap(route.bitmap, 0f, 0f, null)
        if (!moving) return
        val main = route.main
        val branch = route.branch
        val time = SystemClock.uptimeMillis() - started
        if (top) {
            val phase = ((time % period).toFloat()/period + .18f) % 1f
            val dot = if (reverse) incomingDot else outgoingDot
            dot.draw(canvas, main, phase)
            if (split) {
                // One pulse reaches the junction as the next pair leaves it.
                incomingDot.draw(canvas, route.inlet, phase)
                auxDot.draw(canvas, branch, phase)
                return
            }
            if (width > 180 * dp) dot.draw(canvas, main, (phase + .5f) % 1f)
        }
        if (bottom) auxDot.draw(canvas, branch, ((time % 2400L)/2400f + .35f) % 1f)
    }

    /** Rasterize the tail, halo and white centre once. Each tick only positions the bitmap. */
    private inner class Pulse(radius: Float, tint: Int, val backwards: Boolean = false) {
        private val pad = radius.toInt() + 2
        private val tail = radius * 2.5f
        private val x = if (backwards) pad.toFloat() else pad + tail
        private val y = pad.toFloat()
        private val image = Bitmap.createBitmap(resources.displayMetrics, pad*2 + tail.toInt(), pad*2,
            Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            pen.color = tint
            pen.alpha = 130
            pen.strokeWidth = radius*1.4f
            c.drawLine(pad.toFloat(), y, pad+tail, y, pen)
            pen.alpha = 255
            c.drawCircle(x, y, radius, pen)
            pen.color = Color.WHITE
            c.drawCircle(x, y, radius*.53f, pen)
        }

        fun draw(canvas: Canvas, path: Track, phase: Float) {
            val distance = path.length * (if (backwards) 1f-phase else phase)
            if (!path.measure.getMatrix(distance, transform, PathMeasure.POSITION_MATRIX_FLAG or PathMeasure.TANGENT_MATRIX_FLAG)) return
            transform.preTranslate(-x, -y)
            canvas.drawBitmap(image, transform, filter)
        }
    }
}
