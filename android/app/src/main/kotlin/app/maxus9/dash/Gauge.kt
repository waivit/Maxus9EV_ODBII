package app.maxus9.dash

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.TypedValue
import android.view.View

/**
 * A bar that grows from zero, to the right for positive values and to the left
 * for negative ones. [marks] are the numbers below it; the first and last are the
 * ends of the scale. A value beyond an end fills the bar up to that end.
 */
@SuppressLint("ViewConstructor")               // only ever created in code
class Gauge(context: Context, private val marks: List<Int>, private val up: Int, private val down: Int) : View(context) {
    private val dp = resources.displayMetrics.density
    private val labels = marks.map { it.toString().replace('-', '−') }
    private var scale: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)

    /** Null = unknown: the bar stays empty. */
    var value: Double? = null
        set(v) { if (v != field) { field = v; invalidate() } }

    private fun x(v: Double): Float {
        val lo = marks.first().toDouble()
        val hi = marks.last().toDouble()
        return ((v.coerceIn(lo, hi) - lo) / (hi - lo) * width).toFloat()
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), resolveSize((BAR * dp + small * 1.4f).toInt(), h))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0 || marks.first() == 0) return
        val bitmap = dashboardBitmap(resources, w, h)
        val canvas = Canvas(bitmap)
        val bottom = BAR * dp
        paint.color = TRACK
        canvas.drawRoundRect(0f, 0f, w.toFloat(), bottom, 5 * dp, 5 * dp, paint)
        paint.color = TEXT
        paint.textSize = small
        for (i in marks.indices) {
            val m = marks[i]
            paint.textAlign = when (m) {
                marks.first() -> Paint.Align.LEFT
                marks.last() -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(labels[i], x(m.toDouble()), bottom + small * 1.15f, paint)
        }
        scale = bitmap
    }

    override fun onDraw(c: Canvas) {
        val bottom = BAR * dp
        if (marks.first() == 0) {
            val h = height.toFloat()
            val body = width - h * .32f
            val inset = h * .16f
            val radius = h * .26f
            val edge = h * .045f
            paint.color = TEXT
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * edge
            c.drawRoundRect(edge, edge, body-edge, h-edge, radius, radius, paint)
            paint.style = Paint.Style.FILL
            c.drawRoundRect(width-h*.21f, h*.27f, width.toFloat(), h*.73f, edge, edge, paint)
            val part = (value ?: return).coerceIn(0.0, 100.0).toFloat() / 100f
            paint.color = up
            if (part > 0) c.drawRoundRect(inset, inset, inset+(body-2*inset)*part, h-inset, radius/2, radius/2, paint)
            return
        }
        scale?.let { c.drawBitmap(it, 0f, 0f, null) }
        val zero = x(0.0)
        value?.let {
            paint.color = if (it < 0) down else up
            c.drawRect(minOf(zero, x(it)), 0f, maxOf(zero, x(it)), bottom, paint)
        }
        if (marks.first() < 0) {
            paint.color = Color.WHITE
            c.drawRect(zero - dp, 0f, zero + dp, bottom, paint)
        }
    }

    private companion object {
        const val BAR = 14f
        val TRACK = Palette.LINE
        val TEXT = Palette.MUTED
    }
}
