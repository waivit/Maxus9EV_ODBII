package app.maxus9.dash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.Path
import android.view.View

internal object Palette {
    val BLUE = Color.rgb(119, 203, 255)
    val GREEN = Color.rgb(93, 230, 188)
    val PANEL = Color.rgb(19, 37, 55)
    val LINE = Color.rgb(38, 57, 77)
    val PICKED = Color.rgb(32, 63, 89)
    val MUTED = Color.rgb(161, 182, 202)
    val AMBER = Color.rgb(255, 196, 118)
    val RED = Color.rgb(255, 136, 126)
    val NIGHT = Color.rgb(8, 15, 25)
}

/** Cache only the small, static tab glyphs for this Activity and display density. */
internal class DashIcons(private val context: Context) {
    private val glyphs = mutableMapOf<Pair<Int, Int>, Bitmap>()
    private var density = 0f

    fun get(index: Int, tint: Int): Drawable {
        val metrics = context.resources.displayMetrics
        if (density != metrics.density) {
            glyphs.clear()
            density = metrics.density
        }
        val size = ((if (index == 7) 28 else 22) * density).toInt()
        val glyph = glyphs.getOrPut(index to tint) {
            val bitmap = Bitmap.createBitmap(metrics, size, size, Bitmap.Config.ARGB_8888)
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tint
                style = Paint.Style.STROKE
                strokeWidth = 1.8f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            Canvas(bitmap).apply {
                translate(size / 2f, size / 2f)
                scale(size / 24f, size / 24f)
                drawPath(icon(index), pen)
            }
            bitmap
        }
        return BitmapDrawable(context.resources, glyph).apply { setBounds(0, 0, size, size) }
    }

    private fun icon(index: Int) = Path().apply {
        fun stroke(vararg xy: Int) {
            moveTo(xy[0].toFloat(), xy[1].toFloat())
            for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i+1].toFloat())
        }
        when (index) {
            0 -> { addArc(-10f, -10f, 10f, 10f, 145f, 250f); stroke(0, 2, 5, -4) }
            1 -> { addRect(-10f, -6f, 7f, 6f, Path.Direction.CW); stroke(10,-2,10,2); stroke(-6,0,3,0) }
            2 -> { addCircle(0f,0f,10f,Path.Direction.CW); stroke(-9,-2,0,2,9,-2); stroke(0,2,0,9) }
            3 -> { stroke(-8,8,-8,-2); stroke(0,8,0,-9); stroke(8,8,8,-5) }
            4 -> stroke(-11,0,-6,0,-2,-8,2,8,6,0,11,0)
            5 -> {
                stroke(-9,-3,-9,-9,-3,-9); stroke(3,-9,9,-9,9,-3)
                stroke(9,3,9,9,3,9); stroke(-3,9,-9,9,-9,3); stroke(-6,0,6,0)
            }
            6 -> stroke(-6,-6,5,5,0,10,0,-10,5,-5,-6,6)
            7 -> stroke(-11,6,-5,-6,0,6,5,-6,11,6)
        }
    }
}

/** All modules use the same visible voltage domain. A missing reading has no marker. */
internal class CellRange(context: Context) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var start = -1f
    private var end = -1f

    fun show(lo: Double?, hi: Double?, min: Double, span: Double) {
        val a = lo?.let { ((it - min) / span).toFloat() } ?: -1f
        val b = hi?.let { ((it - min) / span).toFloat() } ?: -1f
        if (a == start && b == end) return
        start = a
        end = b
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        pen.color = Palette.LINE
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h/2, h/2, pen)
        if (start < 0f) return
        pen.color = Palette.BLUE
        canvas.drawRoundRect(start * (width-h), 0f, end * (width-h) + h, h, h/2, h/2, pen)
    }
}
/**
 * Fixed layout slot. Text changes only invalidate the slot, without re-running
 * TextView autosizing or requesting layout of the dashboard at sample rate.
 */
internal class Readout(context: Context, limit: Int) : View(context) {
    private val maxPx = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, limit.toFloat(), resources.displayMetrics)
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val suffix = Paint(digits).apply { color = Palette.MUTED }
    private var number = ""
    private var unit = ""
    private var unitX = 0f
    private var baseline = 0f

    fun show(text: String, tint: Int, units: String) {
        if (number == text && unit == units && digits.color == tint) return
        number = text
        unit = units
        digits.color = tint
        contentDescription = text + units
        fit()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

    private fun fit() {
        if (width == 0 || height == 0 || number.isEmpty()) return
        digits.textSize = maxPx
        suffix.textSize = maxPx * 0.38f
        val span = digits.measureText(number) + suffix.measureText(unit)
        val scale = minOf(1f, (width - 1).coerceAtLeast(1) / span, height / (digits.descent() - digits.ascent()))
        digits.textSize = maxPx * scale
        suffix.textSize = digits.textSize * 0.38f
        baseline = (height - digits.ascent() - digits.descent()) / 2
        unitX = digits.measureText(number)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawText(number, 0f, baseline, digits)
        if (unit.isNotEmpty()) canvas.drawText(unit, unitX, baseline, suffix)
    }
}
