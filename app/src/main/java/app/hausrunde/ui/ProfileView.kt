package app.hausrunde.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import app.hausrunde.route.Route

/**
 * Höhenprofil der Strecke mit Positionsmarke. Anstiege sind nach Steigung eingefärbt
 * (ab 3 % gelb, 6 % orange, 9 % rot, 12 % dunkelrot); der gefahrene Teil ist abgedunkelt.
 */
class ProfileView(ctx: Context, route: Route) : View(ctx) {
    /** Strecke; neu zeichnen beim Wechsel (Abzweig) */
    var route: Route = route
        set(v) { field = v; bmp = null; path = null; invalidate() }
    var distance = 0.0
        set(v) { field = v; invalidate() }

    /** Langes Tippen: an diese Stelle springen (nur gesetzt im Demo-Modus); Streckenmeter */
    var onJump: ((Double) -> Unit)? = null
    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = onJump != null
        override fun onLongPress(e: MotionEvent) {
            if (width > 0) onJump?.invoke((e.x / width).coerceIn(0f, 1f) * route.length)
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean = if (onJump == null) super.onTouchEvent(e) else gestures.onTouchEvent(e)

    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 0, 0, 0) }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(220, 30, 30); strokeWidth = 5f }
    private var bmp: Bitmap? = null
    private var path: Path? = null

    private fun colorFor(g: Float): Int = when {
        g >= 0.12f -> Color.argb(220, 140, 20, 30)
        g >= 0.09f -> Color.argb(215, 220, 40, 40)
        g >= 0.06f -> Color.argb(210, 240, 130, 30)
        g >= 0.03f -> Color.argb(200, 245, 210, 50)
        else -> Color.argb(150, 255, 255, 255)
    }

    private fun build(w: Int, h: Int) {
        val lo = route.minH - 5; val hi = maxOf(route.maxH + 5, lo + 60)
        fun y(i: Int) = h - (route.h[i] - lo) / (hi - lo) * h * 0.9f
        val last = route.n - 1
        // Steigung je Pixelspalte gemittelt, mindestens über 100 m, damit einzelne Ausreißer nicht auffallen
        val half = maxOf(10, (route.n / w) / 2)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        val outline = Path().apply { moveTo(0f, h.toFloat()) }
        var prevY = y(0)
        for (px in 0 until w) {
            val i0 = (px.toDouble() / w * last).toInt()
            val i1 = ((px + 1).toDouble() / w * last).toInt().coerceAtMost(last)
            val mid = (i0 + i1) / 2
            val a = (mid - half).coerceAtLeast(0); val e = (mid + half).coerceAtMost(last)
            val g = if (e > a) ((route.h[e] - route.h[a]) / ((e - a) * Route.STEP)).toFloat() else 0f
            val y1 = y(i1)
            p.color = colorFor(g)
            c.drawRect(px.toFloat(), minOf(prevY, y1), px + 1f, h.toFloat(), p)
            outline.lineTo(px.toFloat(), prevY)
            prevY = y1
        }
        outline.lineTo(w.toFloat(), prevY); outline.lineTo(w.toFloat(), h.toFloat()); outline.close()
        bmp = b; path = outline
    }

    override fun onDraw(c: Canvas) {
        val w = width; val h = height
        if (w == 0 || h == 0) return
        if (bmp?.width != w || bmp?.height != h) build(w, h)
        c.drawBitmap(bmp!!, 0f, 0f, null)
        val x = (distance / route.length * w).toFloat()
        c.save(); c.clipRect(0f, 0f, x, h.toFloat()); c.drawPath(path!!, shade); c.restore()
        c.drawLine(x, 0f, x, h.toFloat(), mark)
    }
}
