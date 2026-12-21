package app.maxus9.dash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import app.maxus9.dash.core.Flow
import app.maxus9.dash.core.Flow.Kind
import java.util.Locale

/**
 * The energy flow on the overview: what drives or charges the car on the left, the pack with
 * its power in the middle, the 12 V side on the right. Arrows only show the direction and do
 * not move, so the screen is drawn again only when a number changes. Drive has [DrivePanel].
 */
internal class EnergyFlow(
    context: Context, private val star: String, private val hasPower: Boolean, private val hasAux: Boolean,
) : View(context) {
    private val dp = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; textAlign = Paint.Align.CENTER
    }
    private val icons = HashMap<Int, Path>()
    private val chevron = Path()
    private var kind = Kind.UNKNOWN
    private var left = ""                        // the number on the left arrow
    private var middle = ""
    private var right = ""
    private var caption = ""
    private var auxOn = false                    // the 12 V side gets something
    private var auxFlows = false                 // and it comes from the pack

    init { show(null) }

    private fun kw(v: Double?) = if (v == null) "--" else String.format(Locale.US, "%.1f kW", v)

    fun show(f: Flow?) {
        val k = f?.kind ?: Kind.UNKNOWN
        val incoming = k == Kind.REGEN || k == Kind.CHARGING || k == Kind.INCOMING
        // Without the 12 V value the left side is everything that leaves the pack.
        val side = if (!hasPower) NO_DATA else if (incoming || !hasAux) kw(f?.battery) else if (k == Kind.IDLE) kw(0.0) else kw(f?.rest)
        val aux = if (!hasAux) NO_DATA else kw(f?.aux)
        val all = if (!hasPower) NO_DATA else kw(f?.battery)
        val name = when (k) {
            Kind.STANDING -> "HVAC + other"
            Kind.REGEN -> "Regen"
            Kind.CHARGING -> "Charging"
            Kind.INCOMING -> "Power in"
            else -> "Drive + HVAC"
        } + if (!hasAux && !incoming && hasPower) " + 12 V" else ""
        val on = (f?.aux ?: 0.0) >= Flow.NOTHING
        if (k == kind && side == left && aux == right && all == middle && name == caption && on == auxOn && contentDescription != null) return
        kind = k; left = side; right = aux; middle = all; caption = name; auxOn = on
        // While power comes in, the 12 V side may be fed by that source and not by the pack.
        auxFlows = on && !incoming
        contentDescription = "Energy flow: battery $all, $name $side, 12 V$star $aux"
        invalidate()
    }

    private fun node(c: Canvas, icon: Int, x: Float, y: Float, r: Float, tint: Int) {
        pen.style = Paint.Style.FILL; pen.color = Palette.PANEL
        c.drawCircle(x, y, r, pen)
        pen.style = Paint.Style.STROKE; pen.color = tint; pen.strokeWidth = 1.5f * dp
        c.drawCircle(x, y, r, pen)
        val scale = r * 1.15f / 24
        pen.strokeWidth = 1.9f
        c.save()
        c.translate(x, y); c.scale(scale, scale)
        c.drawPath(icons.getOrPut(icon) { DashIcons.icon(icon) }, pen)
        c.restore()
    }

    /** A line with arrow heads from [from] to [to]. Without [on] nothing flows. */
    private fun link(c: Canvas, from: Float, to: Float, y: Float, tint: Int, on: Boolean) {
        pen.style = Paint.Style.STROKE
        pen.color = if (on) tint else Palette.LINE
        pen.strokeWidth = 2 * dp
        if (!on) { c.drawLine(from, y, to, y, pen); return }
        val way = if (to > from) 1 else -1
        val size = 5 * dp
        val count = (kotlin.math.abs(to - from) / (13 * dp)).toInt().coerceIn(2, 14)
        chevron.rewind()
        for (i in 0 until count) {
            val x = from + (to - from) * (i + .5f) / count
            chevron.moveTo(x - way * size / 2, y - size); chevron.lineTo(x + way * size / 2, y); chevron.lineTo(x - way * size / 2, y + size)
        }
        c.drawPath(chevron, pen)
    }

    private fun text(c: Canvas, t: String, x: Float, y: Float, size: Float, tint: Int, most: Float, bold: Boolean = false) {
        pen.style = Paint.Style.FILL; pen.color = tint; pen.textSize = size; pen.isFakeBoldText = bold
        val w = pen.measureText(t)
        if (w > most) pen.textSize = size * most / w
        c.drawText(t, x, y, pen)
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val w = minOf(width.toFloat(), 620 * dp)
        val x0 = (width - w) / 2
        val small = minOf(13 * dp, h * .2f)
        val area = h - small * 1.35f
        val r = minOf(area * .46f, w * .06f, 30 * dp)
        // Picture and name stay together, in the middle of a tall view.
        val y = (h - small * 1.45f) / 2
        val big = minOf(19 * dp, area * .36f, w * .045f)

        val incoming = kind == Kind.REGEN || kind == Kind.CHARGING || kind == Kind.INCOMING
        val moving = kind == Kind.DRIVING || kind == Kind.REGEN
        val tint = if (incoming) Palette.GREEN else Palette.BLUE
        val pack = x0 + w * .56f
        val aux = x0 + w - r - 2 * dp - w * .03f
        val first = x0 + r + 2 * dp
        val second = first + r * 2.25f

        // Left: what takes the energy, or what gives it.
        val lit = kind != Kind.UNKNOWN && kind != Kind.IDLE
        if (kind == Kind.CHARGING || kind == Kind.INCOMING) node(c, DashIcons.PLUG, second, y, r, tint)
        else {
            node(c, DashIcons.WHEEL, first, y, r, if (moving) tint else Palette.LINE)
            node(c, DashIcons.FAN, second, y, r, if (kind == Kind.DRIVING || kind == Kind.STANDING) tint else Palette.LINE)
        }
        node(c, 1, pack, y, r, if (incoming) Palette.GREEN else if (hasPower) Palette.BLUE else Palette.LINE)
        node(c, DashIcons.AUX, aux, y, r, if (auxOn) Palette.BLUE else Palette.LINE)

        val gap = r + 5 * dp
        val under = y + minOf(big * .85f, area * .3f)
        val a = second + gap; val b = pack - gap
        if (incoming) link(c, a, b, under, tint, lit) else link(c, b, a, under, tint, lit)
        link(c, pack + gap, aux - gap, under, Palette.BLUE, auxFlows)
        fun shade(t: String) = if (t == "--" || t == NO_DATA) Palette.MUTED else Color.WHITE
        val over = y - big * .05f
        text(c, left, (a + b) / 2, over, big, if (incoming) Palette.GREEN else shade(left), b - a, true)
        text(c, right, (pack + aux) / 2, over, big, shade(right), aux - pack - 2 * gap, true)
        val base = minOf(y + r + small * 1.15f, h - small * .3f)
        val centre = if (kind == Kind.CHARGING || kind == Kind.INCOMING) second else (first + second) / 2
        pen.textSize = small; pen.isFakeBoldText = false
        val half = minOf(pen.measureText(caption), w * .3f) / 2
        text(c, caption, maxOf(centre, x0 + half), base, small, Palette.MUTED, w * .3f)
        text(c, if (hasPower) "Battery $middle" else "Battery", pack, base, small, Palette.MUTED, w * .3f)
        text(c, "12 V$star", aux, base, small, Palette.MUTED, 2 * (x0 + w - aux))
    }
}
