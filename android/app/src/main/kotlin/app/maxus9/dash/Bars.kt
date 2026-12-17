package app.maxus9.dash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor

/** The consumption chart: always [slots] places wide, filled from the left. */
class Bars(context: Context, private val slots: Int) : View(context) {
    /** [value] null = no bar, only [text]. */
    data class Bar(val label: String, val text: String, val value: Double?)

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashes = DashPathEffect(floatArrayOf(6 * dp, 6 * dp), 0f)
    private var bars = emptyList<Bar>()
    private var average: Double? = null

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    fun show(bars: List<Bar>, average: Double?) {
        if (this.bars == bars && this.average == average) return
        this.bars = bars
        this.average = average
        invalidate()
    }

    private fun text(c: Canvas, t: String, x: Float, y: Float, color: Int, size: Float, align: Paint.Align, bold: Boolean = false) {
        paint.color = color; paint.textSize = size; paint.textAlign = align; paint.isFakeBoldText = bold
        c.drawText(t, x, y, paint)
    }

    override fun onDraw(c: Canvas) {
        // Scale in steps of 10. One extreme bar is cut off instead of flattening the rest.
        val values = bars.mapNotNull { it.value } + listOfNotNull(average)
        val hi = (ceil((values.maxOrNull() ?: 0.0) / 10) * 10).coerceIn(30.0, 60.0)
        val lo = (floor((values.minOrNull() ?: 0.0) / 10) * 10).coerceIn(-30.0, 0.0)
        val small = sp(13f)
        val big = sp(if (width / dp < 600) 13f else 18f)
        val left = small * 2.4f
        val top = big * 1.5f
        val bottom = height - small * 1.8f - if (lo < 0) big * 1.2f else 0f
        fun y(v: Double) = (bottom - (v.coerceIn(lo, hi) - lo) / (hi - lo) * (bottom - top)).toFloat()

        var v = lo
        while (v <= hi) {
            paint.color = if (v == 0.0) AXIS else GRID
            c.drawRect(left, y(v) - dp / 2, width.toFloat(), y(v) + dp / 2, paint)
            text(c, v.toInt().toString().replace('-', '−'), left - 6 * dp, y(v) + small * 0.35f, TEXT, small, Paint.Align.RIGHT)
            v += 10
        }
        val step = (width - left) / slots
        for ((i, b) in bars.withIndex()) {
            val x = left + step * (i + 0.5f)
            val value = b.value
            if (value != null) {
                paint.color = if (value < 0) DOWN else if (i == bars.lastIndex) Color.WHITE else UP
                c.drawRoundRect(x - step * 0.26f, minOf(y(0.0), y(value)), x + step * 0.26f, maxOf(y(0.0), y(value)), 4 * dp, 4 * dp, paint)
            }
            val under = value != null && value < 0
            text(c, b.text, x, if (under) y(value!!) + big * 1.05f else y(value ?: 0.0) - 5 * dp,
                if (value == null) TEXT else Color.WHITE, if (value == null) small else big, Paint.Align.CENTER, value != null)
            text(c, b.label, x, height - small * 0.4f, TEXT, small, Paint.Align.CENTER)
        }
        average?.let {
            paint.color = Palette.AMBER; paint.strokeWidth = 1.5f * dp; paint.pathEffect = dashes
            c.drawLine(left, y(it), width.toFloat(), y(it), paint)
            paint.pathEffect = null
        }
    }

    private companion object {
        val UP = Palette.BLUE
        val DOWN = Palette.GREEN
        val AXIS = Color.rgb(0x8A, 0x93, 0x9E)
        val GRID = Palette.LINE
        val TEXT = Palette.MUTED
    }
}
