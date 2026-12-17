package app.maxus9.dash

import android.annotation.SuppressLint
import android.content.Context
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
        setMeasuredDimension(MeasureSpec.getSize(w), (BAR * dp + small * 1.4f).toInt())

    override fun onDraw(c: Canvas) {
        val bottom = BAR * dp
        if (marks.first() == 0) {
            val step = width / 50f
            val charge = (value ?: 0.0).coerceIn(0.0, 100.0) / 2
            for (i in 0 until 50) {
                val x = i * step
                val size = step * 0.8f
                paint.color = TRACK
                c.drawRoundRect(x, 0f, x + size, bottom, dp, dp, paint)
                paint.color = up
                if (charge > i) c.drawRoundRect(x, 0f, x + size * (charge-i).coerceAtMost(1.0).toFloat(),
                    bottom, dp, dp, paint)
            }
            return
        }
        paint.color = TRACK
        c.drawRoundRect(0f, 0f, width.toFloat(), bottom, 5 * dp, 5 * dp, paint)
        val zero = x(0.0)
        value?.let {
            paint.color = if (it < 0) down else up
            c.drawRect(minOf(zero, x(it)), 0f, maxOf(zero, x(it)), bottom, paint)
        }
        if (marks.first() < 0) {
            paint.color = Color.WHITE
            c.drawRect(zero - dp, 0f, zero + dp, bottom, paint)
        }
        paint.color = TEXT
        paint.textSize = small
        for (m in marks) {
            paint.textAlign = when (m) {
                marks.first() -> Paint.Align.LEFT
                marks.last() -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            c.drawText(m.toString().replace('-', '−'), x(m.toDouble()), bottom + small * 1.15f, paint)
        }
    }

    private companion object {
        const val BAR = 14f
        val TRACK = Palette.LINE
        val TEXT = Palette.MUTED
    }
}
