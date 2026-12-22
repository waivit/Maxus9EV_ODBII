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

/** The profile of the car does not say where to read the value. "--" = no answer right now. */
internal const val NO_DATA = "No data"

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

/** Cache small static glyphs for this Activity and display density. */
internal class DashIcons(private val context: Context) {
    private val glyphs = mutableMapOf<Pair<Int, Int>, Bitmap>()
    private var density = 0f
    private var brand: Bitmap? = null

    /** Draw the launcher vector once at the exact size of the header slot. */
    fun brand(): Drawable {
        val metrics = context.resources.displayMetrics
        val size = (28 * metrics.density).toInt()
        val bitmap = brand?.takeIf { it.width == size && it.density == metrics.densityDpi }
            ?: Bitmap.createBitmap(metrics, size, size, Bitmap.Config.ARGB_8888).also {
                val mark = checkNotNull(context.getDrawable(R.drawable.ic_ev_live_check))
                mark.setBounds(0, 0, size, size)
                mark.draw(Canvas(it))
                brand = it
            }
        return BitmapDrawable(context.resources, bitmap).apply { setBounds(0, 0, size, size) }
    }

    fun get(index: Int, tint: Int): Drawable {
        val metrics = context.resources.displayMetrics
        if (density != metrics.density) {
            glyphs.clear()
            density = metrics.density
        }
        val size = (when (index) { HEART -> 40; in 8..20 -> 19; else -> 22 } * density).toInt()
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
                if (index == GEAR_NEWS) {
                    pen.style = Paint.Style.FILL
                    pen.color = Palette.NIGHT; drawCircle(8f, -8f, 5.5f, pen)
                    pen.color = Palette.AMBER; drawCircle(8f, -8f, 4f, pen)
                }
            }
            bitmap
        }
        return BitmapDrawable(context.resources, glyph).apply { setBounds(0, 0, size, size) }
    }

    companion object {
        const val HEART = 8
        const val ROAD = 9
        const val SHIELD = 10
        const val BAT_TEMP = 11
        const val MOTOR_TEMP = 12
        const val CELLS = 13
        const val BOLT = 14
        const val AUX = 15
        const val MOTOR = 16
        const val REGEN = 17
        const val FAN = 18
        const val WHEEL = 19
        const val PLUG = 20
        /** The gear with a dot: there is an update. */
        const val GEAR_NEWS = 21
        const val DC = 22
        const val FLOW = 23
        const val CURRENT = 24

        /** On a field of 24 x 24 around 0, to be drawn as a line. */
        fun icon(index: Int) = Path().apply {
            fun stroke(vararg xy: Int) {
                moveTo(xy[0].toFloat(), xy[1].toFloat())
                for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i+1].toFloat())
            }
            when (index) {
                FLOW -> {
                    stroke(-10,-6,0,-6,-3,-9)
                    stroke(0,-6,-3,-3)
                    stroke(10,6,0,6,3,9)
                    stroke(0,6,3,3)
                    addRect(5f,-9f,10f,-4f, Path.Direction.CW)
                    addRect(-10f,4f,-5f,9f, Path.Direction.CW)
                }
                CURRENT -> stroke(-11,0,-6,0,-3,-8,2,8,5,0,11,0)
                0 -> { addArc(-10f, -10f, 10f, 10f, 145f, 250f); stroke(0, 2, 5, -4) }
                1 -> { addRect(-10f, -6f, 7f, 6f, Path.Direction.CW); stroke(10,-2,10,2); stroke(-6,0,3,0) }
                2 -> { addCircle(0f,0f,10f,Path.Direction.CW); stroke(-9,-2,0,2,9,-2); stroke(0,2,0,9) }
                3 -> { stroke(-8,8,-8,-2); stroke(0,8,0,-9); stroke(8,8,8,-5) }
                4 -> stroke(-11,0,-6,0,-2,-8,2,8,6,0,11,0)
                5 -> {
                    stroke(-9,-3,-9,-9,-3,-9); stroke(3,-9,9,-9,9,-3)
                    stroke(9,3,9,9,3,9); stroke(-3,9,-9,9,-9,3); stroke(-6,0,6,0)
                }
                6, GEAR_NEWS -> {
                    addCircle(0f,0f,3.2f,Path.Direction.CW)
                    for (i in 0..31) {                  // eight teeth
                        val r = if (i % 4 < 2) 10f else 7.4f
                        val angle = Math.toRadians(i * 11.25 - 5.6)
                        val x = r * kotlin.math.cos(angle).toFloat(); val y = r * kotlin.math.sin(angle).toFloat()
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                WHEEL -> {
                    addCircle(0f,0f,10f,Path.Direction.CW); addCircle(0f,0f,6.5f,Path.Direction.CW)
                    for (i in 0..4) {
                        val angle = Math.toRadians(i * 72.0 - 90)
                        moveTo(0f, 0f); lineTo(6.5f * kotlin.math.cos(angle).toFloat(), 6.5f * kotlin.math.sin(angle).toFloat())
                    }
                }
                PLUG -> {
                    stroke(-4,-10,-4,-4); stroke(4,-10,4,-4); stroke(-7,-4,7,-4)
                    moveTo(-6f,-4f); lineTo(-6f,0f); cubicTo(-6f,8f,6f,8f,6f,0f); lineTo(6f,-4f); stroke(0,6,0,11)
                }
                DC -> {
                    addRect(-10f, -7f, 10f, 7f, Path.Direction.CW)
                    stroke(-10,7,10,-7); stroke(-7,-3,-3,-3); stroke(-5,-5,-5,-1); stroke(3,3,7,3)
                }
                HEART -> {
                    stroke(0,9,-8,1)
                    cubicTo(-14f,-6f,-5f,-12f,0f,-6f)
                    cubicTo(5f,-12f,14f,-6f,8f,1f)
                    lineTo(0f,9f)
                    stroke(-6,0,-3,0,-1,-3,1,3,3,0,6,0)
                }
                ROAD -> { stroke(-5,-9,-10,9); stroke(5,-9,10,9); for (y in -9..5 step 7) stroke(0,y,0,y+4) }
                SHIELD -> {
                    stroke(0,-10,9,-6,9,0)
                    quadTo(8f,7f,0f,11f); quadTo(-8f,7f,-9f,0f)
                    stroke(-9,0,-9,-6,0,-10); stroke(1,-5,-3,1,2,1,-1,6)
                }
                BAT_TEMP, MOTOR_TEMP -> {
                    if (index == BAT_TEMP) { stroke(1,-8,-10,-8,-10,6,1,6); stroke(-7,-3,-7,1) }
                    else { stroke(1,-6,-7,-6,-7,6,1,6); stroke(-10,-3,-10,3); stroke(-7,0,-10,0) }
                    stroke(-3,-3,-3,1); stroke(4,3,4,-8)
                    arcTo(4f,-10f,8f,-6f,180f,180f,false)
                    lineTo(8f,3f); arcTo(2f,2f,10f,10f,-60f,300f,false); stroke(6,-1,6,6)
                }
                CELLS -> {
                    addRect(-10f,-8f,-5f,8f,Path.Direction.CW); addRect(-1f,-4f,4f,8f,Path.Direction.CW)
                    stroke(8,-8,8,-4); stroke(6,-6,8,-8,10,-6); stroke(6,3,8,5,10,3); stroke(8,1,8,5)
                }
                BOLT -> stroke(2,-11,-8,2,-1,2,-3,11,8,-3,1,-3,2,-11)
                AUX -> {
                    addRect(-10f,-5f,10f,8f,Path.Direction.CW)
                    stroke(-7,-5,-7,-8,-4,-8,-4,-5); stroke(4,-5,4,-8,7,-8,7,-5)
                    stroke(-7,1,-3,1); stroke(3,1,7,1); stroke(5,-1,5,3)
                }
                MOTOR -> {
                    addRect(-8f,-7f,7f,7f,Path.Direction.CW); stroke(-11,-4,-11,4); stroke(7,-2,11,-2,11,2,7,2)
                    stroke(-4,3,-4,-3,-1,1,3,-3,3,3); stroke(-5,10,4,10)
                }
                REGEN -> { addArc(-9f,-9f,9f,9f,170f,315f); stroke(-10,-5,-10,2,-3,2); stroke(2,-5,-2,0,2,0,0,5) }
                FAN -> {
                    moveTo(0f,-2f); cubicTo(-4f,-15f,10f,-11f,5f,-4f); lineTo(2f,-1f)
                    cubicTo(15f,-5f,11f,9f,4f,5f); lineTo(1f,2f)
                    cubicTo(5f,15f,-10f,11f,-5f,4f); lineTo(-2f,1f)
                    cubicTo(-15f,5f,-11f,-10f,-4f,-5f); close()
                }
            }
        }
    }
}

/** Live panels sit on solid NIGHT. Opaque surfaces avoid blending every cached pixel. */
internal fun dashboardBitmap(resources: android.content.res.Resources, w: Int, h: Int): Bitmap =
    Bitmap.createBitmap(resources.displayMetrics, w, h, Bitmap.Config.ARGB_8888, false).apply {
        eraseColor(Palette.NIGHT)
    }

/** Rasterize a fixed caption once at its measured size, keeping the full accessible label. */
internal class MetricCaption(context: Context, private val label: String, private val symbol: Drawable,
                            limit: Int, private val centered: Boolean = false) : View(context) {
    private val maxPx = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, limit.toFloat(), resources.displayMetrics)
    private var caption: Bitmap? = null

    init { contentDescription = label }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.MUTED
            textSize = maxPx
        }
        val side = minOf(symbol.intrinsicWidth, h, if (centered) w/5 else w/3)
        val left = side * 1.28f
        paint.textSize *= minOf(1f, (w-left)/paint.measureText(label), h/(paint.descent()-paint.ascent()))
        val width = minOf(w, (left + paint.measureText(label)).toInt()+2)
        caption = dashboardBitmap(resources, width, h).also {
            val canvas = Canvas(it)
            symbol.setBounds(0, (h-side)/2, side, (h-side)/2 + side)
            symbol.draw(canvas)
            canvas.drawText(label, left, (h-paint.ascent()-paint.descent())/2, paint)
        }
    }

    override fun onDraw(canvas: Canvas) {
        caption?.let { canvas.drawBitmap(it, if (centered) ((width - it.width)/2).toFloat() else 0f, 0f, null) }
    }
}

/** Difference between the cells of one module, on a fixed scale. No reading leaves it empty. */
internal class SpreadBar(context: Context) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var part = -1f

    fun show(mv: Double?) {
        val next = mv?.let { (it / FULL_MV).coerceIn(0.0, 1.0).toFloat() } ?: -1f
        if (next == part) return
        part = next
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        pen.color = Palette.LINE
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h/2, h/2, pen)
        if (part < 0f) return
        pen.color = Palette.BLUE
        canvas.drawRoundRect(0f, 0f, part * (width-h) + h, h, h/2, h/2, pen)
    }

    companion object { const val FULL_MV = 50 }
}

/**
 * Fixed layout slot. Text changes only invalidate the slot, without re-running
 * TextView autosizing or requesting layout of the dashboard at sample rate.
 */
internal class Readout(
    context: Context, limit: Int, private val centered: Boolean = false,
    private val unitScale: Float = .38f
) : View(context) {
    private val maxPx = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, limit.toFloat(), resources.displayMetrics)
    private val quietPx = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, 34f, resources.displayMetrics)
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val suffix = Paint(digits).apply { color = Palette.MUTED }
    private var number = ""
    private var unit = ""
    private var unitX = 0f
    private var numberX = 0f
    private var baseline = 0f

    fun show(text: String, tint: Int, units: String): Boolean {
        if (number == text && unit == units && digits.color == tint) return false
        number = text
        unit = units
        digits.color = tint
        contentDescription = text + units
        fit()
        invalidate()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

    private fun fit() {
        if (width == 0 || height == 0 || number.isEmpty()) return
        // Words must not be as loud as a number.
        val most = if (number == NO_DATA) minOf(maxPx, quietPx) else maxPx
        digits.textSize = most
        suffix.textSize = most * unitScale
        val span = digits.measureText(number) + suffix.measureText(unit)
        val scale = minOf(1f, (width - 1).coerceAtLeast(1) / span, height / (digits.descent() - digits.ascent()))
        digits.textSize = most * scale
        suffix.textSize = digits.textSize * unitScale
        baseline = (height - digits.ascent() - digits.descent()) / 2
        numberX = if (centered) (width - span * scale) / 2 else 0f
        unitX = numberX + digits.measureText(number)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawText(number, numberX, baseline, digits)
        if (unit.isNotEmpty()) canvas.drawText(unit, unitX, baseline, suffix)
    }
}
