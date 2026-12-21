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
    private var empty = ""

    private var hi = 30.0
    private var lo = 0.0
    private val small = sp(13f)
    private var big = small
    private var axis = emptyList<Pair<String, Float>>()
    private val left = small * 2.4f
    private var top = 0f
    private var bottom = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = updateGrid()

    private fun y(v: Double) = (bottom - (v.coerceIn(lo, hi) - lo) / (hi - lo) * (bottom - top)).toFloat()

    private fun updateGrid() {
        big = sp(if (width / dp < 600) 13f else 18f)
        top = big * 1.5f
        bottom = height - small * 1.8f - if (lo < 0) big * 1.2f else 0f
        axis = (lo.toInt()..hi.toInt() step 10).map { it.toString().replace('-', '−') to y(it.toDouble()) }
    }

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    /** [empty] is written in the middle while there are no bars. */
    fun show(bars: List<Bar>, average: Double?, empty: String) {
        if (this.bars == bars && this.average == average && this.empty == empty) return
        this.empty = empty
        contentDescription = if (bars.isEmpty()) empty else bars.joinToString { "${it.label} min: ${it.text}" }
        this.bars = bars
        this.average = average
        val high = maxOf(average ?: 0.0, bars.maxOfOrNull { it.value ?: 0.0 } ?: 0.0)
        val low = minOf(average ?: 0.0, bars.minOfOrNull { it.value ?: 0.0 } ?: 0.0)
        val nextHi = (ceil(high / 10) * 10).coerceIn(30.0, 60.0)
        val nextLo = (floor(low / 10) * 10).coerceIn(-30.0, 0.0)
        if (hi != nextHi || lo != nextLo) {
            hi = nextHi
            lo = nextLo
            updateGrid()
        }
        invalidate()
    }

    private fun text(c: Canvas, t: String, x: Float, y: Float, color: Int, size: Float, align: Paint.Align, bold: Boolean = false) {
        paint.color = color; paint.textSize = size; paint.textAlign = align; paint.isFakeBoldText = bold
        c.drawText(t, x, y, paint)
    }

    private fun number(c: Canvas, t: String, x: Float, y: Float, color: Int, size: Float, bold: Boolean) {
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 5 * dp; paint.strokeJoin = Paint.Join.ROUND
        text(c, t, x, y, Palette.NIGHT, size, Paint.Align.CENTER, bold)
        paint.style = Paint.Style.FILL
        text(c, t, x, y, color, size, Paint.Align.CENTER, bold)
    }

    override fun onDraw(c: Canvas) {
        for ((label, pos) in axis) {
            paint.color = if (label == "0") AXIS else GRID
            c.drawRect(left, pos - dp / 2, width.toFloat(), pos + dp / 2, paint)
            text(c, label, left - 6 * dp, pos + small * 0.35f, TEXT, small, Paint.Align.RIGHT)
        }
        val step = (width - left) / slots
        for ((i, b) in bars.withIndex()) {
            val x = left + step * (i + 0.5f)
            val value = b.value
            if (value != null) {
                paint.color = if (value < 0) DOWN else UP
                c.drawRoundRect(x - step * 0.26f, minOf(y(0.0), y(value)), x + step * 0.26f, maxOf(y(0.0), y(value)), 4 * dp, 4 * dp, paint)
            }
        }
        if (bars.isEmpty()) {
            text(c, empty, (left + width) / 2, (top + bottom) / 2, TEXT, big, Paint.Align.CENTER)
            return
        }
        average?.let {
            paint.color = Palette.AMBER; paint.strokeWidth = 1.5f * dp; paint.pathEffect = dashes
            c.drawLine(left, y(it), width.toFloat(), y(it), paint)
            paint.pathEffect = null
        }
        // Last, with a dark edge, so the average line never runs through a number.
        for ((i, b) in bars.withIndex()) {
            val x = left + step * (i + 0.5f)
            val value = b.value
            val under = value != null && value < 0
            number(c, b.text, x, if (under) y(value!!) + big * 1.05f else y(value ?: 0.0) - 5 * dp,
                if (value == null) TEXT else Color.WHITE, if (value == null) small else big, value != null)
            // After 100 minutes the labels get longer than their place.
            paint.textSize = small; paint.isFakeBoldText = false
            val size = small * minOf(1f, step * .92f / paint.measureText(b.label))
            text(c, b.label, x, height - small * 0.4f, TEXT, size, Paint.Align.CENTER)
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
