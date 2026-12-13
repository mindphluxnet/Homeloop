package app.hausrunde.render

/**
 * Modelle aus einfachen Grundkörpern und Rundprofilen. Modellraum: x rechts, y oben, z vorwärts.
 * Der Fahrer besteht aus Teilen, damit Räder, Kurbeln, Beine und Oberkörper animiert werden können.
 */
object Models {
    const val WHEEL_R = 0.34f
    const val WHEEL_Z = 0.5f
    /** Drehpunkt des Oberkörpers (Hüfte) */
    val HIP = floatArrayOf(0f, 0.92f, -0.2f)

    internal val BB = floatArrayOf(0f, 0.29f, -0.04f)
    internal const val CRANK = 0.17f
    internal const val THIGH = 0.46f
    internal const val SHIN = 0.44f

    internal val SKIN = floatArrayOf(0.88f, 0.70f, 0.56f)
    internal val JERSEY = floatArrayOf(0.85f, 0.17f, 0.15f)
    internal val JERSEY2 = floatArrayOf(0.95f, 0.95f, 0.95f)
    internal val SHORTS = floatArrayOf(0.08f, 0.08f, 0.10f)
    internal val FRAME = floatArrayOf(0.12f, 0.20f, 0.36f)
    internal val DARK = floatArrayOf(0.07f, 0.07f, 0.08f)
    internal val METAL = floatArrayOf(0.62f, 0.63f, 0.66f)
    internal val LAMP_W = floatArrayOf(1.0f, 0.98f, 0.92f)
    internal val LAMP_R = floatArrayOf(1.0f, 0.08f, 0.05f)
    internal val REFL_R = floatArrayOf(0.85f, 0.06f, 0.05f)
    internal val REFL_Y = floatArrayOf(1.0f, 0.62f, 0.10f)

    /** Material für die folgenden Grundkörper */
    internal var mat = Gl.MAT_PLAIN
    internal inline fun with(m: Float, f: () -> Unit) { mat = m; f(); mat = Gl.MAT_PLAIN }

    /** Schattenfläche (Quad) unter dem Rad. */
    fun shadowQuad(): VB {
        val vb = VB(8)
        val p = arrayOf(floatArrayOf(-1f, 0f, -1f), floatArrayOf(1f, 0f, -1f), floatArrayOf(1f, 0f, 1f), floatArrayOf(-1f, 0f, 1f))
        for (i in intArrayOf(0, 1, 2, 0, 2, 3)) vb.put(p[i][0], 0f, p[i][2], 0f, 1f, 0f, 0f, 0f, 0f)
        return vb
    }
}
