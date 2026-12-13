package app.hausrunde

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import app.hausrunde.MainActivity.Companion.ACCENT

/** Kleines Höhenprofil für die Streckenkarten. */
internal class MiniProfile(ctx: Context, private val h: FloatArray?) : View(ctx) {
    internal val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = ACCENT }

    override fun onDraw(c: Canvas) {
        val p = h ?: return
        if (p.size < 2 || width == 0 || height == 0) return
        val lo = p.min(); val hi = maxOf(p.max(), lo + 50f)
        val w = width.toFloat(); val ht = height.toFloat()
        fun y(v: Float) = ht - (v - lo) / (hi - lo) * ht * 0.9f
        val top = Path(); val area = Path()
        for (i in p.indices) {
            val x = i * w / (p.size - 1)
            if (i == 0) { top.moveTo(x, y(p[i])); area.moveTo(x, ht); area.lineTo(x, y(p[i])) }
            else { top.lineTo(x, y(p[i])); area.lineTo(x, y(p[i])) }
        }
        area.lineTo(w, ht); area.close()
        fill.shader = LinearGradient(0f, 0f, 0f, ht, Color.argb(120, 255, 170, 60), Color.argb(10, 255, 170, 60), Shader.TileMode.CLAMP)
        c.drawPath(area, fill)
        c.drawPath(top, line)
    }
}
