package app.hausrunde.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import app.hausrunde.workout.RampTest
import app.hausrunde.workout.WorkoutData
import kotlin.math.abs
import kotlin.math.max

/**
 * Trainingsgrafik: Soll-Stufen als Balken in der Farbe der Leistungszone (kommende blass), darüber die getretene
 * Leistung (weiß) und der Puls (rot, rechte Achse). Auf dem Bildschirm und im geteilten Bild dieselbe Zeichnung.
 */
object WorkoutChart {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val HR = Color.rgb(255, 85, 105)

    /** Zonen nach Coggan, Anteil an der FTP */
    private fun zone(share: Double) = when {
        share < 0.56 -> Color.rgb(125, 130, 140)
        share < 0.76 -> Color.rgb(55, 135, 225)
        share < 0.91 -> Color.rgb(60, 175, 90)
        share < 1.06 -> Color.rgb(225, 190, 40)
        share < 1.21 -> Color.rgb(240, 130, 35)
        else -> Color.rgb(215, 60, 55)
    }

    private val FREE = Color.rgb(160, 95, 215)

    /** [dp] = Pixel je Maßeinheit für Schrift und Linien */
    fun draw(c: Canvas, area: RectF, d: WorkoutData, dp: Float) {
        val now = d.power.size
        val plan = d.plan
        val level = RampTest.LEVEL.toInt()
        val done = d.rampEnd >= 0
        // Rampentest: voraus zeigen: Stufen bis etwas über die erwartete Höchstleistung, danach das Ausfahren
        val expected = ((d.ftp / RampTest.SHARE - d.first) / d.increment).toInt() + 3
        val start = if (d.rampStart >= 0) d.rampStart else max(RampTest.WARMUP.toInt(), now)
        val steps = if (done) (d.rampEnd - start + level - 1) / level
            else max(expected, if (d.rampStart >= 0) (now - start) / level + 3 else 0)
        val rampStop = if (done) d.rampEnd else start + steps * level
        val finished = done && now >= d.rampEnd + RampTest.COOLDOWN.toInt() - 1
        val span = (if (plan != null) max(plan.size, now)
            else max(if (finished) now else rampStop + RampTest.COOLDOWN.toInt(), now)).coerceAtLeast(1)
        val planTop = plan?.maxOfOrNull { abs(it) } ?: (d.first + max(steps - 1, 0) * d.increment)
        val top = max(planTop, d.power.maxOrNull() ?: 0) * 1.12f
        val hrTop = max(180, (d.hr.maxOrNull() ?: 0) + 10).toFloat()
        val hrLow = 60f

        val plot = RectF(area.left + 40 * dp, area.top + 8 * dp, area.right - 40 * dp, area.bottom - 20 * dp)
        fun x(t: Float) = plot.left + plot.width() * t / span
        fun y(w: Float) = plot.bottom - plot.height() * (w / top).coerceIn(0f, 1f)
        fun yHr(v: Float) = plot.bottom - plot.height() * ((v - hrLow) / (hrTop - hrLow)).coerceIn(0f, 1f)

        paint.style = Paint.Style.FILL; paint.textSize = 11 * dp; paint.strokeWidth = dp
        // Achsen: Watt links, Puls rechts, Minuten unten
        var w = 0
        while (w <= top) {
            paint.color = Color.argb(35, 255, 255, 255); c.drawLine(plot.left, y(w.toFloat()), plot.right, y(w.toFloat()), paint)
            paint.color = Color.LTGRAY; paint.textAlign = Paint.Align.RIGHT
            c.drawText(if (w == 0) "W" else w.toString(), plot.left - 5 * dp, y(w.toFloat()) + 4 * dp, paint)
            w += 50
        }
        if (d.hr.any { it > 0 }) {
            paint.color = HR; paint.textAlign = Paint.Align.LEFT
            var v = 80
            while (v <= hrTop) { c.drawText(v.toString(), plot.right + 5 * dp, yHr(v.toFloat()) + 4 * dp, paint); v += 20 }
        }
        paint.color = Color.LTGRAY; paint.textAlign = Paint.Align.CENTER
        for (m in 0..span / 60 step if (span > 2400) 10 else 5)
            c.drawText("$m min", x(m * 60f), plot.bottom + 15 * dp, paint)

        // Soll-Balken: gefahrener Teil kräftig, der Rest blass
        val ftp = max(d.ftp, 1).toDouble()
        fun bar(from: Int, to: Int, watts: Int) {
            if (to <= from) return
            val color = zone(watts / ftp)
            val gap = 0.75f * dp
            fun part(a: Int, b: Int, alpha: Int) {
                if (b <= a) return
                paint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
                c.drawRect(x(a.toFloat()) + (if (a == from) gap else 0f), y(watts.toFloat()), x(b.toFloat()) - (if (b == to) gap else 0f), plot.bottom, paint)
            }
            part(from, minOf(to, now), 210)
            part(max(from, now), to, 70)
        }
        if (plan != null) planBars(c, plot, plan, ftp, now, span, top, 0.75f * dp)
        else {
            bar(0, start, RampTest.EASY)
            for (i in 0 until steps) bar(start + i * level, minOf(start + (i + 1) * level, rampStop), d.first + i * d.increment)
            if (!finished) bar(rampStop, span, RampTest.EASY)
        }

        // Linien: Leistung (über 3 s geglättet) und Puls
        paint.style = Paint.Style.STROKE; paint.strokeJoin = Paint.Join.ROUND
        val path = Path()
        for (i in 0 until now) {
            var sum = 0; var n = 0
            for (k in max(0, i - 2)..i) { sum += d.power[k]; n++ }
            if (i == 0) path.moveTo(x(0f), y(sum.toFloat() / n)) else path.lineTo(x(i.toFloat()), y(sum.toFloat() / n))
        }
        paint.color = Color.WHITE; paint.strokeWidth = 1.8f * dp; c.drawPath(path, paint)
        path.reset()
        var open = false
        for (i in 0 until d.hr.size) {
            if (d.hr[i] <= 0) { open = false; continue }
            if (open) path.lineTo(x(i.toFloat()), yHr(d.hr[i].toFloat())) else path.moveTo(x(i.toFloat()), yHr(d.hr[i].toFloat()))
            open = true
        }
        paint.color = HR; c.drawPath(path, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * Balken eines Trainingsplans (Vorgabe je Sekunde, negativ = frei): zusammenhängende Sekunden gleicher Farbe als
     * eine Fläche, damit Rampen glatt bleiben; an Sprüngen eine schmale Lücke. Vor [now] kräftig, danach blass.
     */
    fun planBars(c: Canvas, plot: RectF, plan: List<Int>, ftp: Double, now: Int, span: Int, top: Float, gap: Float) {
        paint.style = Paint.Style.FILL
        fun x(t: Int) = plot.left + plot.width() * t / span
        fun y(w: Int) = plot.bottom - plot.height() * (abs(w) / top).coerceIn(0f, 1f)
        fun color(w: Int) = if (w < 0) FREE else zone(w / ftp)
        fun jump(i: Int) = i == 0 || i == plan.size || abs(plan[i] - plan[i - 1]) > 2
        val path = Path()
        var a = 0
        while (a < plan.size) {
            val color = color(plan[a])
            var b = a + 1
            while (b < plan.size && b != now && !jump(b) && color(plan[b]) == color) b++
            val left = x(a) + if (jump(a)) gap else 0f
            val right = max(x(b) - if (jump(b)) gap else 0f, left + 1f)
            path.reset()
            path.moveTo(left, plot.bottom)
            path.lineTo(left, y(plan[a]))
            // Stufen einer Rampe durch ihre Mitten verbinden
            for (i in a + 1 until b - 1) path.lineTo((x(i) + x(i + 1)) / 2, y(plan[i]))
            path.lineTo(right, y(plan[b - 1]))
            path.lineTo(right, plot.bottom)
            path.close()
            paint.color = Color.argb(if (a < now) 210 else 70, Color.red(color), Color.green(color), Color.blue(color))
            c.drawPath(path, paint)
            a = b
        }
    }
}

/** Nur das Profil eines Trainings, für die Liste */
class PlanView(context: Context, private val plan: List<Int>, private val ftp: Int, private val top: Int) : View(context) {
    override fun onDraw(c: Canvas) = WorkoutChart.planBars(c, RectF(0f, 0f, width.toFloat(), height.toFloat()), plan,
        ftp.toDouble(), plan.size, plan.size.coerceAtLeast(1), top.toFloat(), 0.5f * resources.displayMetrics.density)
}

/** Die Grafik als Ansicht */
class WorkoutView(context: Context, private val data: WorkoutData) : View(context) {
    override fun onDraw(c: Canvas) =
        WorkoutChart.draw(c, RectF(0f, 0f, width.toFloat(), height.toFloat()), data, resources.displayMetrics.density)
}
