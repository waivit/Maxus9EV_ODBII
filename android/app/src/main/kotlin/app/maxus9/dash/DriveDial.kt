package app.maxus9.dash

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import app.maxus9.dash.core.Flow
import app.maxus9.dash.core.Flow.Kind
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/** The marked range is a display scale. Never clip the digital readout to that range. */
@SuppressLint("ViewConstructor")
internal class DriveDial(context: Context, val scale: Scale, private val supported: Boolean,
                         private val motion: DriveMotion) : FrameLayout(context) {
    enum class Scale(val low: Int, val high: Int, val ticks: Int, val major: Int, val unit: String, val symbol: Int) {
        POWER(-60, 180, 60, 5, "kW", DashIcons.BOLT),
        SPEED(0, 240, 60, 5, "km/h", 0),
        MOTOR(0, 10000, 100, 10, "rpm", DashIcons.MOTOR)
    }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val number = DecimalFormat(if (scale == Scale.MOTOR) "#,##0" else "0",
        DecimalFormatSymbols(Locale.US)).apply { roundingMode = RoundingMode.HALF_UP }
    private val mark = DashIcons.icon(scale.symbol)
    private val regen = if (scale == Scale.POWER) DashIcons.icon(DashIcons.REGEN) else null
    private val plug = if (scale == Scale.POWER) DashIcons.icon(DashIcons.PLUG) else null
    private val pointer = Path().apply {
        moveTo(-31f, -4f); lineTo(21f, -3.7f); lineTo(157f, -1.15f)
        lineTo(157f, 1.15f); lineTo(21f, 3.7f); lineTo(-31f, 4f); close()
    }
    private val orange = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -4f, 0f, 4f,
            intArrayOf(0xffffedc0.toInt(), 0xffff784d.toInt(), 0xffcf3729.toInt()), null, Shader.TileMode.CLAMP)
    }
    private var face: Bitmap? = null
    private var factor = 1f
    private var small = false
    private var last: Double? = null
    private var title = ""
    private var text = absent(supported)
    private var symbol = mark
    private var tint = Palette.MUTED
    private var from = 0f
    private var target = 0f
    private var start = 0L
    private val zero = angle(0.0)
    // Only this child invalidates during the 128 ms transition. The parent keeps
    // the face, label and current digital value in its retained drawing commands.
    private val needle = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawNeedle(canvas)
    }

    init {
        addView(needle, LayoutParams(-1, -1))
    }

    private fun angle(value: Double): Float {
        val magnitude = if (scale == Scale.MOTOR) abs(value) else value
        return START + SWEEP * ((magnitude - scale.low) / (scale.high - scale.low)).toFloat().coerceIn(0f, 1f)
    }

    fun show(raw: Double?, kind: Kind = Kind.UNKNOWN) {
        val v = if (supported) raw else null
        val name = when (scale) {
            Scale.MOTOR -> "MOTOR"
            Scale.SPEED -> "SPEED"
            Scale.POWER -> when (kind) {
                Kind.DRIVING, Kind.STANDING -> "POWER OUT"
                Kind.REGEN -> "NET REGEN"
                Kind.CHARGING -> "CHARGING"
                Kind.INCOMING -> "POWER IN"
                else -> "POWER"
            }
        }
        if (v == last && title == name) return
        title = name
        text = when {
            v == null -> absent(supported)
            scale == Scale.POWER -> signedDriveValue(v)
            else -> number.format(v).replace('-', '−')
        }
        tint = when {
            v == null -> Palette.MUTED
            scale == Scale.POWER && v <= -Flow.NOTHING -> Palette.GREEN
            else -> Palette.BLUE
        }
        symbol = when (kind) {
            Kind.REGEN -> regen ?: mark
            Kind.CHARGING -> plug ?: mark
            else -> mark
        }
        val next = if (v == null) zero else angle(v)
        // Smooth large steps only. The number always shows the current sample immediately.
        val now = SystemClock.uptimeMillis()
        from = position(now)
        start = if (last != null && v != null && abs(next-from) > 2f && isShown &&
            ValueAnimator.areAnimatorsEnabled()) now else 0L
        target = next
        last = v
        contentDescription = if (v == null) "$title $text" else "$title $text ${scale.unit}"
        needle.invalidate()
        invalidate()
    }

    private fun position(now: Long): Float {
        if (start == 0L || now-start >= TRANSITION) {
            start = 0L
            return target
        }
        val left = 1f - (now-start).toFloat()/TRANSITION
        return target + (from-target)*left*left
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val side = minOf(w,h)
        if (side <= 0) { face = null; return }
        factor = side/368f
        small = side < 244*resources.displayMetrics.density
        face = dashboardBitmap(resources, side, side).also { drawFace(Canvas(it)) }
    }

    // Local dial coordinates run from -184 to +184. All gradients and tick labels are cached.
    private fun drawFace(c: Canvas) {
        c.translate(c.width/2f, c.height/2f)
        c.scale(factor, factor)
        pen.style = Paint.Style.FILL
        pen.color = 0xff030911.toInt()
        c.drawCircle(0f, 0f, 183f, pen)
        pen.shader = LinearGradient(-125f, -175f, 110f, 175f, intArrayOf(
            0xff354557.toInt(), 0xffccdce7.toInt(), 0xff5e738a.toInt(), 0xff203345.toInt(),
            0xffaebdcd.toInt(), 0xff344457.toInt(), 0xff121f2d.toInt(), 0xff697f93.toInt(),
            0xff112135.toInt()), null, Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, 181f, pen)
        pen.shader = LinearGradient(0f, -178f, 0f, 178f, intArrayOf(
            0xff92a8bc.toInt(), 0xff172838.toInt(), 0xff101c29.toInt(), 0xff142336.toInt(),
            0xff6b8399.toInt()), null, Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, 177f, pen)
        pen.shader = null
        c.drawCircle(0f, 0f, 173f, pen)
        pen.shader = RadialGradient(0f, -3f, 175f, intArrayOf(
            0xff192638.toInt(), 0xff0d1622.toInt(), 0xff172537.toInt(), 0xff0a1320.toInt(),
            0xff0a131f.toInt(), 0xff172738.toInt(), 0xff050b11.toInt()),
            floatArrayOf(0f,.42f,.52f,.59f,.8f,.94f,1f), Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, 170f, pen)
        pen.shader = null
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = .85f
        pen.color = 0xff8193a8.toInt()
        c.drawCircle(0f, 0f, 170f, pen)
        pen.color = Palette.LINE
        c.drawCircle(0f, 0f, 100f, pen)
        pen.strokeWidth = 6f
        c.drawArc(-161f,-161f,161f,161f,START,SWEEP,false,pen)
        if (scale == Scale.POWER) {
            pen.color = 0xff23594e.toInt()
            c.drawArc(-161f,-161f,161f,161f,START,zero-START,false,pen)
        }
        pen.style = Paint.Style.FILL
        pen.typeface = Typeface.DEFAULT_BOLD
        for (i in 0..scale.ticks) {
            val value = scale.low + i*(scale.high-scale.low)/scale.ticks
            val degrees = START + SWEEP*i/scale.ticks
            val major = i % scale.major == 0
            val half = scale == Scale.MOTOR && i%5 == 0
            c.save()
            c.rotate(degrees)
            pen.color = when {
                !supported -> 0xff63798d.toInt()
                value < 0 -> 0xff7de1c7.toInt()
                major -> Color.WHITE
                half -> 0xffbed3e7.toInt()
                else -> 0xff8296ad.toInt()
            }
            pen.strokeWidth = if (major) 3.3f else if (half) 2.2f else 1.55f
            c.drawLine(if (major) 136f else if (half) 143f else 148f, 0f, 156f, 0f, pen)
            val interval = if (!small) scale.major else if (scale == Scale.POWER) 15 else 10
            if (i % interval == 0) {
                c.translate(if (small) 115f else 117f, 0f)
                c.rotate(-degrees)
                pen.textSize = if (small) 22f else 19f
                val tick = if (scale == Scale.MOTOR) value/1000 else value
                c.drawText(tick.toString().replace('-', '−'), 0f, pen.textSize*.34f, pen)
            }
            c.restore()
        }
        pen.color = Palette.MUTED
        pen.typeface = Typeface.DEFAULT
        pen.textSize = if (small) 21f else 18f
        c.drawText(scale.unit, 0f, 132f, pen)
        if (scale == Scale.MOTOR) {
            // Below the unit, in the gap at the bottom that the needle never sweeps.
            pen.textSize = if (small) 17f else 14f
            c.drawText("× 1000", 0f, if (small) 153f else 151f, pen)
        }
        if (scale != Scale.POWER) {
            drawLabel(c, if (supported) Palette.BLUE else Palette.MUTED, scale.name)
        }
    }

    // The icon sits left of the label, centred together under the hub, where the needle never points.
    private fun drawLabel(c: Canvas, color: Int, label: String) {
        pen.color = color
        pen.style = Paint.Style.FILL
        pen.typeface = Typeface.DEFAULT_BOLD
        pen.textSize = if (small) 17f else 15f
        val text = pen.measureText(label)
        val icon = pen.textSize * 1.25f
        val gap = pen.textSize * .35f
        val left = -(icon + gap + text) / 2
        c.drawText(label, left + icon + gap + text / 2, LABEL_Y, pen)
        val k = icon / 24f
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 2.1f / k
        c.save()
        c.translate(left + icon / 2, LABEL_Y - pen.textSize * .36f)
        c.scale(k, k)
        c.drawPath(symbol, pen)
        c.restore()
        pen.style = Paint.Style.FILL
    }

    private fun drawNeedle(c: Canvas) {
        if (last == null) return
        val now = SystemClock.uptimeMillis()
        val a = position(now)
        c.save()
        c.translate(width/2f, height/2f)
        c.scale(factor, factor)
        pen.color = tint
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 5.5f
        c.drawArc(-161f,-161f,161f,161f,minOf(a,zero),abs(a-zero),false,pen)
        c.rotate(a)
        c.drawPath(pointer, orange)
        pen.color = 0xfffff0d1.toInt()
        pen.strokeWidth = 1.35f
        c.drawLine(15f,0f,155f,0f,pen)
        c.restore()
        if (start != 0L) motion.needle(if (scale == Scale.MOTOR) 1 else 0, needle, now)
    }

    override fun dispatchDraw(c: Canvas) {
        val bitmap = face ?: return
        c.drawBitmap(bitmap, ((width-bitmap.width)/2).toFloat(), ((height-bitmap.height)/2).toFloat(), null)
        if (scale == Scale.POWER) {
            c.save()
            c.translate(width/2f, height/2f)
            c.scale(factor, factor)
            drawLabel(c, tint, title)
            c.restore()
        }
        super.dispatchDraw(c)
        c.save()
        c.translate(width/2f, height/2f)
        c.scale(factor, factor)
        pen.style = Paint.Style.FILL
        pen.color = Palette.MUTED
        c.drawCircle(0f,0f,17f,pen)
        pen.color = 0xff18283b.toInt()
        c.drawCircle(0f,0f,15.5f,pen)
        pen.color = if (tint == Palette.BLUE) Color.WHITE else tint
        pen.textSize = when {
            last == null -> 34f
            text.length >= 7 -> 36f
            scale == Scale.MOTOR -> 44f
            else -> 49f
        }
        c.drawText(text,0f,104f,pen)
        c.restore()
    }

    private companion object {
        const val START = 142f
        const val SWEEP = 256f
        const val TRANSITION = 128L
        const val LABEL_Y = 52f
    }
}
