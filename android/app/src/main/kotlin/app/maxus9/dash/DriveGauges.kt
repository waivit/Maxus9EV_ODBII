@file:Suppress("ViewConstructor")

package app.maxus9.dash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.LinearLayout
import app.maxus9.dash.core.CarProfile
import app.maxus9.dash.core.Flow
import app.maxus9.dash.core.Flow.Kind
import app.maxus9.dash.core.Pid
import app.maxus9.dash.core.Snapshot

/** Landscape only. The profile, never the last response, determines the left instrument. */
internal class DriveGauges(context: Context, car: CarProfile, star: String, icons: DashIcons,
                           lower: View, warning: View?) : LinearLayout(context) {
    private val speed = car.has(Pid.SPEED)
    private val hasPower = car.has(Pid.PACK_V, Pid.CURRENT)
    private val motion = DriveMotion(this)
    private val left = DriveDial(context, if (speed) DriveDial.Scale.SPEED else DriveDial.Scale.POWER,
        speed || hasPower, motion)
    private val motor = DriveDial(context, DriveDial.Scale.MOTOR, car.has(Pid.MOTOR_RPM), motion)
    private val summary = GaugeSummary(context, icons, speed, hasPower, car.has(Pid.CURRENT))
    private val energy = DriveFlowRow(context, car, star, icons, compact = true, motion = motion)

    init {
        val dp = resources.displayMetrics.density
        val center = LinearLayout(context).apply {
            orientation = VERTICAL
            fun rule() = addView(View(context).apply { setBackgroundColor(Palette.LINE) },
                LayoutParams(-1, maxOf(1, dp.toInt())))
            addView(summary, LayoutParams(-1, 0, .29f))
            rule()
            addView(energy, LayoutParams(-1, 0, .41f))
            rule()
            addView(lower, LayoutParams(-1, 0, .25f))
            if (warning != null) addView(warning, LayoutParams(-1, (17*dp).toInt()))
        }
        val side = when {
            resources.configuration.screenWidthDp >= 1000 -> .31f
            resources.configuration.screenWidthDp >= 700 -> .30f
            else -> .27f
        }
        addView(left, LayoutParams(0, -1, side))
        addView(center, LayoutParams(0, -1, 1f - 2*side))
        addView(motor, LayoutParams(0, -1, side))
    }

    override fun onDetachedFromWindow() {
        motion.stop()
        super.onDetachedFromWindow()
    }

    fun show(snapshot: Snapshot?) {
        val flow = Flow.of(snapshot)
        val kw = flow.signedKw
        left.show(if (speed) snapshot?.get(Pid.SPEED) else kw, flow.kind)
        motor.show(snapshot?.get(Pid.MOTOR_RPM))
        summary.show(flow.kind, if (speed) kw else null, snapshot?.get(Pid.CURRENT))
        energy.show(snapshot, flow)
    }
}

/** Speed stays visible as No data when the power dial takes the left position. */
private class GaugeSummary(context: Context, icons: DashIcons, private val showPower: Boolean,
                           hasPower: Boolean, hasCurrent: Boolean) : DriveBlock(context) {
    private val noPower = absent(hasPower)
    private val noAmps = absent(hasCurrent)
    private val symbol = icons.get(if (showPower) DashIcons.BOLT else 0, Palette.BLUE)
    private val current = icons.get(DashIcons.CURRENT, Palette.BLUE)
    private val separator = Paint().apply { color = Palette.LINE; strokeWidth = dp }
    private var caption = ""
    private var power = if (showPower) noPower else NO_DATA
    private var amps = noAmps
    private var lastKw: Double? = null
    private var lastA: Double? = null

    fun show(kind: Kind, kw: Double?, a: Double?) {
        val title = if (!showPower) "Speed" else when (kind) {
            Kind.REGEN -> "Net regen"
            Kind.DRIVING, Kind.STANDING -> "Power out"
            Kind.CHARGING -> "Charging"
            Kind.INCOMING -> "Power in"
            else -> "Power"
        }
        if (title == caption && kw == lastKw && a == lastA) return
        caption = title
        if (kw != lastKw) power = kw?.let(::signedDriveValue) ?: noPower
        if (a != lastA) amps = a?.let(::signedDriveValue) ?: noAmps
        lastKw = kw
        lastA = a
        contentDescription = "$caption $power" + (if (kw == null) "" else " kW") +
            ", Pack current $amps" + (if (a == null) "" else " A")
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        beginText()
        val w = width * .5f
        val h = height.toFloat()
        c.drawLine(w, h*.21f, w, h*.79f, separator)
        val small = w < 155*dp
        val labelSize = minOf(17*dp, h*.20f, w*.095f)
        val size = minOf(43*dp, h*.48f, w*.22f)
        for (i in 0..1) {
            val x = (i+.5f)*w
            val label = if (i == 0) caption else if (small) "Current" else "Pack current"
            val icon = if (i == 0) symbol else current
            val edge = labelSize*1.15f
            val span = c.write(label, x+edge*.65f, h*.25f+labelSize*.34f, labelSize,
                w*.92f-edge*1.3f, Palette.MUTED, Paint.Align.CENTER)
            val l = (x - (span+edge*1.3f)/2).toInt()
            val t = (h*.25f - edge/2).toInt()
            icon.setBounds(l, t, l+edge.toInt(), t+edge.toInt())
            icon.draw(c)
            val raw = if (i == 0) lastKw else lastA
            val text = if (i == 0) power else amps
            val tint = when {
                raw == null -> Palette.MUTED
                i == 0 && raw <= -Flow.NOTHING -> Palette.GREEN
                else -> Color.WHITE
            }
            val unit = if (raw == null) 0f else size * (if (i == 0) .92f else .5f)
            val base = h*.82f
            val digits = c.write(text, x-unit/2, base, size, w*.94f-unit, tint, Paint.Align.CENTER, true)
            if (raw != null) c.write(if (i == 0) "kW" else "A", x+digits/2+size*.05f, base,
                size*.54f, unit, Palette.MUTED, Paint.Align.CENTER)
        }
    }
}
