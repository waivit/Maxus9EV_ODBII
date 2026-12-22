package app.maxus9.dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The arc shows magnitude on a display scale, not a redline. The number retains its sign. */
internal class MotorDial(context: Context, private val motor: Drawable, private val none: String = "--") : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bounds = RectF()
    private var face: Bitmap? = null
    private var radius = 0f
    private var last: Double? = null
    private var text = none
    private var fraction = 0f
    private val formatter = java.text.DecimalFormat("#,##0", java.text.DecimalFormatSymbols(java.util.Locale.US)).apply {
        roundingMode = java.math.RoundingMode.HALF_UP
    }

    fun show(rpm: Double?) {
        if (last == rpm) return
        last = rpm
        text = rpm?.let { formatter.format(it).replace('-', '−') } ?: none
        fraction = (abs(rpm ?: 0.0) / 10_000).coerceAtMost(1.0).toFloat()
        contentDescription = "Motor $text rpm"
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0 || h == 0) return
        val x = w / 2f
        val r = minOf(w * .47f, h * .49f)
        radius = r
        val y = h / 2f + r * .06f
        bounds.set(x-r, y-r, x+r, y+r)
        motor.setBounds((x-.11f*r).toInt(), (y-.49f*r).toInt(), (x+.11f*r).toInt(), (y-.27f*r).toInt())
        val ticks = FloatArray(41 * 4)
        for (i in 0..40) {
            val angle = Math.toRadians(135.0 + 6.75 * i)
            val dx = cos(angle).toFloat() * r
            val dy = sin(angle).toFloat() * r
            val inner = if (i % 4 == 0) .81f else .87f
            ticks[4*i] = x + dx * inner
            ticks[4*i+1] = y + dy * inner
            ticks[4*i+2] = x + dx * .9f
            ticks[4*i+3] = y + dy * .9f
        }
        // Keep the static dial only as wide as the actual arc, including its stroke.
        val width = minOf(w, kotlin.math.ceil(r * 2.1f).toInt())
        val bitmap = dashboardBitmap(resources, width, h)
        val c = Canvas(bitmap)
        c.translate(-((w-width)/2).toFloat(), 0f)
        pen.style = Paint.Style.STROKE
        pen.strokeCap = Paint.Cap.ROUND
        pen.strokeWidth = r * .075f
        pen.color = Palette.LINE
        c.drawArc(bounds, 135f, 270f, false, pen)
        pen.strokeWidth = r * .013f
        pen.color = 0xff496b87.toInt()
        c.drawLines(ticks, pen)
        motor.draw(c)
        pen.style = Paint.Style.FILL
        pen.textSize = r*.16f
        pen.color = Palette.MUTED
        c.drawText("rpm", x, y + r*.48f, pen)
        pen.color = Palette.BLUE
        c.drawText("Motor", x, y + r*.81f, pen)
        face = bitmap
    }

    override fun onDraw(c: Canvas) {
        face?.let { c.drawBitmap(it, ((width-it.width)/2).toFloat(), 0f, null) }
        if (fraction > 0) {
            pen.style = Paint.Style.STROKE
            pen.color = Palette.BLUE
            pen.strokeWidth = radius * .075f
            c.drawArc(bounds, 135f, 270f * fraction, false, pen)
        }
        pen.style = Paint.Style.FILL
        pen.color = if (last == null) Palette.MUTED else android.graphics.Color.WHITE
        pen.textSize = radius * (if (last == null && none.length > 2) .3f else if (text.length >= 7) .39f else .49f)
        c.drawText(text, bounds.centerX(), bounds.centerY() + radius*.21f, pen)
    }
}
