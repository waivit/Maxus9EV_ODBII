package app.maxus9.dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import java.util.Locale

/** Fixed split readouts share one layout and use the same snapshot as the power bar. */
internal class PowerSplit(
    context: Context, icons: DashIcons, private val stacked: Boolean, star: String
) : View(context) {
    private val labels = arrayOf("12 V$star", "Drive + HVAC")
    private val symbols = arrayOf(icons.get(DashIcons.AUX, Palette.BLUE), icons.get(DashIcons.FAN, Palette.BLUE))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = resources.displayMetrics.density
    private val values = arrayOf("--", "--")
    private val previous = arrayOfNulls<Double>(2)
    private var captions: Bitmap? = null
    private val y = FloatArray(2)
    private val right = FloatArray(2)

    private fun update(index: Int, kw: Double?): Boolean {
        if (kw == previous[index]) return false
        previous[index] = kw
        values[index] = if (kw == null) "--" else String.format(Locale.US, "%.1f kW", kw)
        return true
    }

    fun show(aux: Double?, rest: Double?) {
        val changed = update(0, aux)
        if (update(1, rest) || changed) {
            contentDescription = "${labels[0]} ${values[0]}, ${labels[1]} ${values[1]}"
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0 || h == 0) return
        val row = if (stacked) h/2f else h.toFloat()
        val size = minOf(18f*dp, row, w / (if (stacked) 11f else 19f))
        val span = minOf(w.toFloat(), (if (stacked) 250 else 490)*dp)
        paint.textSize = minOf(16f*dp, size*.85f)
        val reserve = paint.measureText("  999.9 kW")
        val lengths = labels.map { paint.measureText(it) + reserve }
        val total = if (stacked) lengths.max() else lengths.sum()
        paint.textSize *= minOf(1f, (span - (if (stacked) 1.3f else 3.3f)*size) / total)
        val bitmap = dashboardBitmap(resources, span.toInt(), h)
        val canvas = Canvas(bitmap)
        paint.color = Palette.MUTED
        paint.textAlign = Paint.Align.LEFT
        for (i in 0..1) {
            val left = if (stacked || i == 0) 0f else span*.425f
            val cy = row * (if (stacked) i+.5f else .5f)
            symbols[i].setBounds(left.toInt(), (cy-size/2).toInt(), (left+size).toInt(), (cy+size/2).toInt())
            y[i] = cy - (paint.ascent()+paint.descent())/2
            right[i] = if (stacked || i == 1) span else span*.39f
            symbols[i].draw(canvas)
            canvas.drawText(labels[i], left + size*1.25f, y[i], paint)
        }
        captions = bitmap
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.RIGHT
    }

    override fun onDraw(canvas: Canvas) {
        captions?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        for (i in 0..1) {
            canvas.drawText(values[i], right[i], y[i], paint)
        }
    }
}
