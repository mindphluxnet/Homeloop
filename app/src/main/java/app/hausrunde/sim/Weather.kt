package app.hausrunde.sim

import app.hausrunde.R
import app.hausrunde.str
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Wetter einer Fahrt. Wind in 10 m Höhe (wie in Wetterberichten), Richtung meteorologisch: woher er weht,
 * 0° = Nord, 90° = Ost. Über die Fahrt schwankt der Wind in Böen und dreht leicht ([windAt]).
 */
class Weather(
    val windMs: Double,
    val windFromDeg: Double,
    val gustMs: Double,
    val tempC: Double,
    /** Bewölkung 0..1 */
    val cloud: Double,
    /** WMO-Wettercode (Open-Meteo), -1 = unbekannt */
    val code: Int,
    val real: Boolean,
) {
    private val seed = Random.nextDouble(0.0, 1000.0)

    /** Wind zur Zeit t (s): Stärke in m/s (10 m Höhe) und Richtung „woher“ in Grad. */
    fun windAt(t: Double, out: DoubleArray) {
        val u = t + seed
        // Böen: Summe von Sinus mit unterschiedlichen Perioden, ~ −1..1
        val n = 0.5 * sin(u * 2 * PI / 23.0) + 0.3 * sin(u * 2 * PI / 61.0 + 1.3) + 0.35 * sin(u * 2 * PI / 9.7 + 0.4)
        out[0] = (windMs + (gustMs - windMs) * 0.6 * n).coerceAtLeast(0.0)
        out[1] = windFromDeg + 12.0 * sin(u * 2 * PI / 140.0) + 5.0 * sin(u * 2 * PI / 37.0)
    }

    val description: String get() = when (code) {
        0 -> str(R.string.wx_clear)
        1 -> str(R.string.wx_fair)
        2 -> str(R.string.wx_cloudy)
        3 -> str(R.string.wx_overcast)
        45, 48 -> str(R.string.wx_fog)
        51, 53, 55, 56, 57 -> str(R.string.wx_drizzle)
        61, 63, 65, 66, 67, 80, 81, 82 -> str(R.string.wx_rain)
        71, 73, 75, 77, 85, 86 -> str(R.string.wx_snow)
        95, 96, 99 -> str(R.string.wx_thunder)
        else -> when {
            cloud < 0.2 -> str(R.string.wx_fair); cloud < 0.6 -> str(R.string.wx_cloudy); else -> str(R.string.wx_overcast)
        }
    }

    /** z. B. „12 °C, wolkig, Wind 18 km/h aus SW (echt)“ */
    fun summary() = str(R.string.wx_summary,
        tempC, description, windMs * 3.6, compass(windFromDeg), str(if (real) R.string.wx_real else R.string.wx_simulated))

    companion object {
        /** Wind in Fahrerhöhe (~1,5 m) gegenüber 10 m, offenes Gelände (logarithmisches Profil) */
        const val GROUND = 0.6

        val CALM = Weather(0.0, 0.0, 0.0, 15.0, 0.3, -1, false)

        fun compass(deg: Double): String {
            val names = str(R.string.compass).split(',')
            return names[(((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]
        }

        /** Aktuelles Wetter von Open-Meteo (frei, ohne Schlüssel). Wirft bei Netzproblemen. */
        fun fetch(lat: Double, lon: Double): Weather {
            val url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                "&current=temperature_2m,weather_code,cloud_cover,wind_speed_10m,wind_direction_10m,wind_gusts_10m" +
                "&wind_speed_unit=ms", lat, lon)
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 5000
            try {
                if (c.responseCode != 200) throw java.io.IOException("Open-Meteo HTTP ${c.responseCode}")
                val cur = JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("current")
                val w = cur.getDouble("wind_speed_10m")
                return Weather(w, cur.getDouble("wind_direction_10m"), maxOf(w, cur.optDouble("wind_gusts_10m", w * 1.5)),
                    cur.getDouble("temperature_2m"), cur.optDouble("cloud_cover", 30.0) / 100.0, cur.optInt("weather_code", -1), true)
            } finally { c.disconnect() }
        }

        /** Zufälliges, plausibles Wetter (mitteleuropäisch): meist 2–6 m/s, selten stürmisch. */
        fun simulated(r: Random = Random): Weather {
            val wind = (1.0 + abs(r.nextDouble() + r.nextDouble() + r.nextDouble() - 1.5) * 5.0 + r.nextDouble() * 2.0)
            val cloud = r.nextDouble()
            val code = when { cloud < 0.15 -> 0; cloud < 0.4 -> 1; cloud < 0.75 -> 2; else -> 3 }
            // Westwind ist in Deutschland am häufigsten
            val dir = if (r.nextDouble() < 0.5) 200.0 + r.nextDouble() * 100.0 else r.nextDouble() * 360.0
            return Weather(wind, dir, wind * (1.4 + r.nextDouble() * 0.4), 6.0 + r.nextDouble() * 18.0, cloud, code, false)
        }
    }
}
