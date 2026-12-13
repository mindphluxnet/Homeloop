package app.hausrunde.render

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sonnenstand und Lichtstimmung. Position nach der vereinfachten NOAA-/Almanach-Formel (genau auf ~0,1°),
 * Farben aus Stützstellen über der Sonnenhöhe: Nacht, Dämmerung, Sonnenuntergang, goldene Stunde, Tag.
 */
class Sun {
    /** Richtung zur Sonne in Weltkoordinaten (x = Ost, y = oben, z = Süd), Länge 1 */
    val dir = FloatArray(3)
    /** wahre Richtung (auch unter dem Horizont) – für die Sonnenscheibe am Himmel */
    val disc = FloatArray(3)
    /** Sonnenhöhe in Grad */
    var elevation = 45f; private set
    /** direktes Sonnenlicht (Farbe × Stärke) */
    val light = FloatArray(3)
    /** Umgebungslicht von oben (Himmel) und von unten (Boden) */
    val ambSky = FloatArray(3)
    val ambGround = FloatArray(3)
    /** Himmel am Horizont (= Dunst) und im Zenit */
    val horizon = FloatArray(3)
    val zenith = FloatArray(3)
    /** Grundhelligkeit der Wolken */
    val cloud = FloatArray(3)
    /** 0 = Tag … 1 = Nacht (Sterne) */
    var night = 0f; private set

    /** [utcMillis]: Zeitpunkt, [lat]/[lon]: Ort in Grad. */
    fun update(utcMillis: Long, lat: Double, lon: Double) {
        val d = utcMillis / 86400000.0 + 2440587.5 - 2451545.0 // Tage seit J2000
        val rad = PI / 180
        val g = (357.529 + 0.98560028 * d) * rad
        val q = 280.459 + 0.98564736 * d
        val l = (q + 1.915 * sin(g) + 0.020 * sin(2 * g)) * rad
        val e = (23.439 - 0.00000036 * d) * rad
        val ra = atan2(cos(e) * sin(l), cos(l))
        val dec = asin(sin(e) * sin(l))
        val gmst = (18.697374558 + 24.06570982441908 * d) * 15 * rad
        val h = gmst + lon * rad - ra // Stundenwinkel
        val la = lat * rad
        val el = asin(sin(la) * sin(dec) + cos(la) * cos(dec) * cos(h))
        val az = atan2(-sin(h) * cos(dec), sin(dec) * cos(la) - cos(dec) * sin(la) * cos(h)) // ab Nord im Uhrzeigersinn
        setAngles(el.toFloat(), az.toFloat())
    }

    /** Sonnenhöhe/-azimut (rad, Azimut ab Nord über Ost) setzen und Farben ableiten. */
    fun setAngles(el: Float, az: Float) {
        elevation = (el * 180 / PI).toFloat()
        disc[0] = sin(az) * cos(el); disc[1] = sin(el); disc[2] = -cos(az) * cos(el)
        // Lichtrichtung nie ganz flach: knapp über dem Horizont streift das Licht sonst nur noch die Wände
        val le = maxOf(el, 0.05f)
        dir[0] = sin(az) * cos(le); dir[1] = sin(le); dir[2] = -cos(az) * cos(le)
        val n = sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2])
        for (i in 0..2) dir[i] /= n
        palette(elevation)
    }

    private fun palette(el: Float) {
        // Stützstellen über der Sonnenhöhe (Grad)
        var k = 0
        while (k < KEYS.size - 2 && el > KEYS[k + 1].el) k++
        val a = KEYS[k]; val b = KEYS[k + 1]
        val t = ((el - a.el) / (b.el - a.el)).coerceIn(0f, 1f)
        val s = t * t * (3 - 2 * t)
        fun mix(out: FloatArray, x: FloatArray, y: FloatArray) { for (i in 0..2) out[i] = x[i] + (y[i] - x[i]) * s }
        mix(light, a.light, b.light); mix(ambSky, a.sky, b.sky); mix(ambGround, a.ground, b.ground)
        mix(horizon, a.hor, b.hor); mix(zenith, a.zen, b.zen); mix(cloud, a.cloud, b.cloud)
        night = ((-el - 4f) / 8f).coerceIn(0f, 1f)
    }

    private class Key(val el: Float, val light: FloatArray, val sky: FloatArray, val ground: FloatArray,
                      val hor: FloatArray, val zen: FloatArray, val cloud: FloatArray)

    companion object {
        private fun c(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

        /**
         * Nachts bleibt es mondhell-bläulich und gut erkennbar (man fährt ja trotzdem), in der Dämmerung kühles
         * Blau mit rosa Horizont, beim Untergang orangefarbenes Streiflicht, ab ~25° das bisherige Tageslicht.
         */
        private val KEYS = arrayOf(
            Key(-18f, c(0f, 0f, 0f), c(0.22f, 0.26f, 0.38f), c(0.08f, 0.08f, 0.10f), c(0.09f, 0.11f, 0.19f), c(0.02f, 0.03f, 0.08f), c(0.10f, 0.11f, 0.15f)),
            Key(-6f, c(0f, 0f, 0f), c(0.24f, 0.27f, 0.42f), c(0.10f, 0.09f, 0.11f), c(0.42f, 0.36f, 0.46f), c(0.08f, 0.13f, 0.32f), c(0.35f, 0.30f, 0.38f)),
            Key(0f, c(0.55f, 0.28f, 0.12f), c(0.34f, 0.34f, 0.46f), c(0.20f, 0.16f, 0.14f), c(0.96f, 0.62f, 0.42f), c(0.17f, 0.28f, 0.55f), c(0.98f, 0.66f, 0.50f)),
            Key(8f, c(0.98f, 0.68f, 0.40f), c(0.44f, 0.48f, 0.62f), c(0.28f, 0.24f, 0.19f), c(0.92f, 0.80f, 0.70f), c(0.22f, 0.40f, 0.74f), c(1.0f, 0.88f, 0.76f)),
            Key(25f, c(1.0f, 0.94f, 0.82f), c(0.50f, 0.58f, 0.72f), c(0.30f, 0.28f, 0.23f), c(0.78f, 0.85f, 0.92f), c(0.24f, 0.45f, 0.80f), c(1.0f, 0.99f, 0.97f)),
            Key(90f, c(1.0f, 0.96f, 0.88f), c(0.50f, 0.58f, 0.72f), c(0.30f, 0.28f, 0.23f), c(0.76f, 0.84f, 0.93f), c(0.22f, 0.43f, 0.80f), c(1.0f, 1.0f, 1.0f)),
        )
    }
}
