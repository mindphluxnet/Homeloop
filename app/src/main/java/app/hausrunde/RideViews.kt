package app.hausrunde

import android.graphics.Color
import android.opengl.GLSurfaceView
import android.view.View
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/** Windpfeil: zeigt, wohin der Wind weht (oben = Fahrtrichtung); rot bei Gegen-, grün bei Rückenwind. */
internal class WindArrow(ctx: android.content.Context) : android.view.View(ctx) {
    internal val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    internal val path = android.graphics.Path()
    internal var angle = 0f
    internal var head = 0.0

    fun set(rel: Float, headwind: Double) {
        angle = Math.toDegrees(rel.toDouble()).toFloat(); head = headwind; invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        paint.color = when {
            head > 1.0 -> Color.rgb(255, 120, 100)
            head < -1.0 -> Color.rgb(110, 220, 130)
            else -> Color.WHITE
        }
        c.save()
        c.rotate(angle, w / 2, h / 2)
        path.reset()
        path.moveTo(w * 0.5f, h * 0.05f); path.lineTo(w * 0.85f, h * 0.5f); path.lineTo(w * 0.62f, h * 0.5f)
        path.lineTo(w * 0.62f, h * 0.95f); path.lineTo(w * 0.38f, h * 0.95f); path.lineTo(w * 0.38f, h * 0.5f)
        path.lineTo(w * 0.15f, h * 0.5f); path.close()
        c.drawPath(path, paint)
        c.restore()
    }
}

/** 4× MSAA, sonst ohne. */
internal class MsaaChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        for (samples in intArrayOf(4, 0)) {
            val attrs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 24, EGL10.EGL_RENDERABLE_TYPE, 0x40 /* EGL_OPENGL_ES3_BIT */,
                EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples,
                EGL10.EGL_NONE,
            )
            val cfg = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            if (egl.eglChooseConfig(display, attrs, cfg, 1, n) && n[0] > 0) return cfg[0]!!
        }
        throw IllegalStateException("keine EGL-Konfiguration")
    }
}
