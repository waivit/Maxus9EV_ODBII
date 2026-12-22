@file:Suppress("ViewConstructor") // The dashboard creates these views in Kotlin with a car profile.

package app.maxus9.dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import app.maxus9.dash.core.CarProfile
import app.maxus9.dash.core.DashSoc
import app.maxus9.dash.core.Flow
import app.maxus9.dash.core.Flow.Kind
import app.maxus9.dash.core.Pid
import app.maxus9.dash.core.Snapshot
import java.util.Locale
import kotlin.math.abs

/** Drive only. Every value comes from the same live snapshot as the trip. */
internal class DrivePanel(context: Context, car: CarProfile, star: String, icons: DashIcons) : LinearLayout(context) {
    private val hasPower = car.has(Pid.CURRENT, Pid.PACK_V)
    private val power = PackPower(context, hasPower, car.has(Pid.CURRENT))
    private val gauge = Gauge(context, listOf(-60, 0, 60, 120, 180), Palette.BLUE, Palette.GREEN)
    private val row = DriveFlowRow(context, car, star, icons)

    init {
        orientation = VERTICAL
        val dp = resources.displayMetrics.density
        val narrow = resources.configuration.screenWidthDp < 1000
        val inset = (4 * dp).toInt()
        setPadding(inset, 0, inset, 0)
        addView(power, LayoutParams(-1, 0, if (narrow) .92f else 1.12f))
        addView(gauge, LayoutParams(-1, -2))
        addView(row, LayoutParams(-1, 0, 1f))
    }

    fun show(s: Snapshot?) {
        val f = Flow.of(s)
        val kw = f.signedKw
        power.show(f.kind, kw, s?.get(Pid.CURRENT))
        gauge.value = kw
        row.show(s, f)
    }
}

private val Flow.incoming get() = kind == Kind.REGEN || kind == Kind.CHARGING || kind == Kind.INCOMING
internal val Flow.signedKw get() = if (incoming) battery?.let { -it } else battery

/** The two layouts share SOC, DC/DC, direction, freshness and one motion strip. */
internal class DriveFlowRow(context: Context, car: CarProfile, star: String, icons: DashIcons,
                            compact: Boolean = false, motion: DriveMotion? = null) : LinearLayout(context) {
    private val hasAux = car.has(Pid.DCDC_W)
    private val pack = PackCharge(context, car.has(Pid.SOC), car.dashFit != null)
    private val wire = FlowWire(context, motion)
    private val loads = PowerLoads(context, car.has(Pid.CURRENT, Pid.PACK_V), hasAux, star, icons)
    private var lastSoc: Double? = null

    init {
        val narrow = resources.configuration.screenWidthDp < 1000
        val packWeight = if (compact) .28f else if (narrow) .32f else .25f
        val loadWeight = if (compact || narrow) .47f else .4f
        addView(pack, LayoutParams(0, -1, packWeight))
        addView(wire, LayoutParams(0, -1, 1f - packWeight - loadWeight))
        addView(loads, LayoutParams(0, -1, loadWeight))
    }

    fun show(s: Snapshot?, f: Flow) {
        val raw = s?.get(Pid.SOC)
        if (raw != lastSoc) {
            lastSoc = raw
            pack.show(s?.dashSoc)
        }
        loads.show(f, f.incoming)
        wire.show(f, hasAux)
    }
}

internal fun absent(supported: Boolean) = if (supported) "--" else NO_DATA

// Hot path for non-negative magnitudes. Keep Formatter for decimal ties (where
// binary rounding may cross a boundary), negative zero and exceptional inputs.
private fun tenths(v: Double): String {
    val scaled = v * 10
    val whole = scaled.toInt()
    if (v.toRawBits() < 0 || !v.isFinite() || scaled >= 1e8 ||
        abs(scaled - whole - .5) < 1e-7) return String.format(Locale.US, "%.1f", v)
    val n = (scaled + .5).toInt()
    return "${n / 10}.${n % 10}"
}

internal fun signedDriveValue(v: Double) = when {
    abs(v) < Flow.NOTHING -> "0.0"
    v < 0 -> "−" + tenths(-v)
    else -> tenths(v)
}

/** Keep labels and numbers in fixed slots even when the sign or the digit count changes. */
internal abstract class DriveBlock(context: Context) : View(context) {
    protected val dp = resources.displayMetrics.density
    // Measure each text slot only on a change of value or layout, never for a moving dot.
    private class Slot {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var text = ""
        var size = 0f
        var space = 0f
        var span = 0f
        var bold = false
        var align = Paint.Align.LEFT
        var color = Color.BLACK
    }
    private val slots = Array(6) { Slot() } // At most two captions, two values and two units.
    private var next = 0

    protected fun beginText() { next = 0 }

    protected fun Canvas.write(text: String, x: Float, y: Float, size: Float, space: Float,
                               color: Int, align: Paint.Align = Paint.Align.LEFT, bold: Boolean = false): Float {
        val slot = slots[next++]
        val paint = slot.paint
        if (slot.text != text || slot.size != size || slot.space != space || slot.bold != bold) {
            slot.text = text
            slot.size = size
            slot.space = space
            if (slot.bold != bold) {
                slot.bold = bold
                paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            paint.textSize = if (text == NO_DATA) minOf(size, 24*dp) else size
            val span = paint.measureText(text)
            if (span > space && space > 0) paint.textSize *= space/span
            slot.span = minOf(space, span)
        }
        if (slot.align != align) {
            slot.align = align
            paint.textAlign = align
        }
        if (slot.color != color) {
            slot.color = color
            paint.color = color
        }
        drawText(text, x, y, paint)
        return slot.span
    }
}

private class PackPower(context: Context, hasPower: Boolean, hasCurrent: Boolean) : DriveBlock(context) {
    private val noPower = absent(hasPower)
    private val noCurrent = absent(hasCurrent)
    private var caption = ""
    private var kwText = noPower
    private var ampsText = noCurrent
    private var lastKw: Double? = null
    private var lastA: Double? = null
    private var tint = Palette.BLUE

    fun show(kind: Kind, kw: Double?, amps: Double?) {
        val title = when (kind) {
            Kind.DRIVING, Kind.STANDING -> "↗  Power out"
            Kind.REGEN -> "↙  Regen · Net to pack"
            Kind.CHARGING -> "↙  Charging"
            Kind.INCOMING -> "↙  Power in"
            Kind.UNKNOWN -> "Power"
            Kind.IDLE -> "Power"
        }
        if (title == caption && lastKw == kw && lastA == amps) return
        caption = title
        tint = if (kw != null && kw <= -Flow.NOTHING) Palette.GREEN else Palette.BLUE
        if (kw != lastKw) kwText = kw?.let(::signedDriveValue) ?: noPower
        if (amps != lastA) ampsText = amps?.let(::signedDriveValue) ?: noCurrent
        lastKw = kw
        lastA = amps
        contentDescription = "$title $kwText kW, Pack current $ampsText A"
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        beginText()
        val w = width.toFloat()
        val h = height.toFloat()
        val small = w < 500*dp
        val title = maxOf(minOf((if (small) 16 else 19)*dp, h*.19f, w*.05f), minOf(11*dp, h*.19f))
        val size = minOf(99*dp, h*.72f, w*.183f)
        val base = h*.86f
        val y = h*.095f + title
        c.write(caption, 0f, y, title, w*.56f, tint, bold = true)
        c.write(if (small) "Current" else "Pack current", w, y, title, w*.39f, Palette.MUTED, Paint.Align.RIGHT)
        val end = c.write(kwText, 0f, base, size, w*.50f,
            if (lastKw == null) Palette.MUTED else if (tint == Palette.GREEN) tint else Color.WHITE, bold = true)
        if (lastKw != null) c.write("kW", end+2*dp, base, size*.36f, w*.12f, Palette.MUTED)
        val aSize = minOf(size*.51f, w*.085f)
        val unit = if (lastA == null) 0f else aSize*.56f
        c.write(ampsText, w-unit, base, aSize, w*.35f-unit, if (lastA == null) Palette.MUTED else Color.WHITE,
            Paint.Align.RIGHT, true)
        if (lastA != null) c.write("A", w, base, aSize*.54f, unit, Palette.MUTED, Paint.Align.RIGHT)
    }
}

private class PackCharge(context: Context, hasSoc: Boolean, estimate: Boolean) : DriveBlock(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var face: Bitmap? = null
    private val empty = absent(hasSoc)
    private val label = if (estimate) "SOC · Est." else "SOC"
    private var value = empty
    private var part = 0f
    init { contentDescription = "$label $empty" }

    fun show(soc: DashSoc?) {
        value = if (soc == null) empty else (if (soc.compared) "" else "~") + soc.percent + "%"
        part = (soc?.percent ?: 0)/100f
        contentDescription = "$label $value"
        face?.let { render(it) }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        face = if (w > 0 && h > 0) dashboardBitmap(resources, w, h).also { render(it) } else null
    }

    override fun onDraw(c: Canvas) {
        face?.let { c.drawBitmap(it, 0f, 0f, null) }
    }

    private fun render(bitmap: Bitmap) {
        bitmap.eraseColor(Palette.NIGHT)
        val c = Canvas(bitmap)
        beginText()
        val w = width.toFloat()
        val h = minOf(height*.69f, w*.62f, 84*dp)
        val cy = height/2f
        val cap = minOf(9*dp, w*.075f)
        val edge = minOf(2*dp, h*.04f)
        val pad = edge*2.6f
        val r = h*.16f
        val right = w-cap
        paint.color = if (value == empty) Palette.MUTED else Palette.GREEN
        c.drawRoundRect(0f, cy-h/2, right, cy+h/2, r, r, paint)
        c.drawRoundRect(right+edge, cy-h*.14f, w, cy+h*.14f, edge, edge, paint)
        paint.color = Palette.PANEL
        c.drawRoundRect(edge, cy-h/2+edge, right-edge, cy+h/2-edge, r-edge, r-edge, paint)
        if (part > 0f) {
            paint.color = 0xff1c6559.toInt()
            c.drawRoundRect(pad, cy-h/2+pad, pad+(right-2*pad)*part, cy+h/2-pad, r/2, r/2, paint)
        }
        c.write(value, right/2, cy+h*.08f, h*.53f, right-2*pad, Color.WHITE, Paint.Align.CENTER, true)
        // At least 10 dp in a split screen, as long as it stays clear of the number.
        c.write(label, right/2, cy+h*.36f, maxOf(h*.17f, minOf(10*dp, h*.27f)), right-2*pad, Color.WHITE, Paint.Align.CENTER)
    }
}

private class PowerLoads(context: Context, private val hasPower: Boolean, private val hasAux: Boolean,
                         star: String, icons: DashIcons) : DriveBlock(context) {
    private val motor = icons.get(DashIcons.MOTOR, Palette.BLUE)
    private val fan = icons.get(DashIcons.FAN, Palette.BLUE)
    private val regen = icons.get(DashIcons.MOTOR, Palette.GREEN)
    private val allLoads = if (hasPower && !hasAux) icons.get(DashIcons.BOLT, Palette.BLUE) else null
    private val plug = icons.get(DashIcons.PLUG, Palette.GREEN)
    private val dc = icons.get(DashIcons.DC, Palette.BLUE)
    private val auxLabel = "12 V$star"
    private var title = ""
    private var first = ""
    private var second = ""
    private var kind = Kind.UNKNOWN
    private var input = false
    private var lastAux: Double? = null
    private var lastValue: Double? = null

    private fun kw(v: Double?, supported: Boolean) = v?.let { tenths(it) + " kW" } ?: absent(supported)

    fun show(f: Flow, incoming: Boolean) {
        val value = when {
            incoming -> null
            !hasAux -> f.battery
            f.kind == Kind.IDLE -> 0.0
            else -> f.rest
        }
        if (title.isNotEmpty() && f.kind == kind && lastValue == value && lastAux == f.aux) return
        input = incoming
        kind = f.kind
        title = when {
            kind == Kind.REGEN -> "Motor"
            kind == Kind.CHARGING -> "Charger"
            kind == Kind.INCOMING -> "Source unknown"
            !hasAux && hasPower -> "All loads"
            kind == Kind.STANDING -> "HVAC + other"
            else -> "Drive + HVAC"
        }
        first = when (kind) {
            Kind.REGEN -> "Regen"
            Kind.CHARGING -> "Charging"
            Kind.INCOMING -> "Power in"
            else -> kw(value, hasPower)
        }
        if (second.isEmpty() || lastAux != f.aux) second = kw(f.aux, hasAux)
        lastAux = f.aux
        lastValue = value
        contentDescription = "$title $first, $auxLabel $second"
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        beginText()
        val w = width.toFloat()
        val h = height.toFloat()
        val stacked = w < 245*dp && h >= 78*dp
        // A third of a car screen leaves about 100 dp: the floor keeps it readable there.
        val textSize = maxOf(minOf(if (stacked) 14*dp else 18*dp, w*.084f, h*.16f), minOf(11*dp, h*.16f))
        val valueSize = maxOf(minOf(28*dp, h*.205f, w*.15f), minOf(17*dp, h*.205f))
        val iconSize = textSize*1.28f
        for (i in 0..1) {
            val cy = h * (if (i == 0) .25f else .75f)
            val iconY = if (stacked) cy - h*.085f else cy
            var x = minOf(10*dp, w*.05f)
            val symbol = when {
                i == 1 -> dc
                kind == Kind.REGEN -> regen
                kind == Kind.CHARGING -> plug
                kind == Kind.INCOMING -> null
                allLoads != null -> allLoads
                kind == Kind.STANDING -> fan
                else -> motor
            }
            if (symbol != null) {
                val y = (iconY-iconSize/2).toInt()
                val end = (iconY+iconSize/2).toInt()
                symbol.setBounds(x.toInt(), y, (x+iconSize).toInt(), end)
                symbol.draw(c)
                x += iconSize + 3*dp
                if (symbol === motor && w >= 160*dp && hasAux && h >= 80*dp) {
                    fan.setBounds(x.toInt(), y, (x+iconSize).toInt(), end)
                    fan.draw(c)
                    x += iconSize + 3*dp
                }
            }
            val limit = if (stacked) w else w*.615f
            c.write(if (i == 0) title else auxLabel, x, iconY + textSize*.35f,
                textSize, limit-x, Palette.MUTED)
            val text = if (i == 0) first else second
            val tint = when {
                text == NO_DATA || text == "--" -> Palette.MUTED
                i == 0 && input -> Palette.GREEN
                else -> Color.WHITE
            }
            c.write(text, if (stacked) 8*dp else w, cy + (if (stacked) h*.155f else valueSize*.34f),
                valueSize, if (stacked) w-8*dp else w*.37f, tint,
                if (stacked) Paint.Align.LEFT else Paint.Align.RIGHT, true)
        }
    }
}
