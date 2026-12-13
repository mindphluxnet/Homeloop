package app.hausrunde.workout

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Verlauf eines Trainings für die Grafik: Leistung und Puls je Sekunde. Beim Rampentest dazu die Lage der Rampe auf
 * dieser Zeitachse ([rampStart] −1 = noch beim Einfahren, [rampEnd] −1 = Rampe läuft noch), bei Trainings die Vorgabe
 * je Sekunde in [plan] (gefahren und noch kommend; negativ = freier Block).
 */
class WorkoutData(
    val power: MutableList<Int> = ArrayList(), val hr: MutableList<Int> = ArrayList(),
    var rampStart: Int = -1, var rampEnd: Int = -1,
    val first: Int = RampTest.FIRST, val increment: Int = RampTest.INCREMENT,
    var ftp: Int, var best: Int = 0, var result: Int = 0,
    val name: String? = null, val plan: MutableList<Int>? = null,
) {
    fun json(): JSONObject = JSONObject().put("power", JSONArray(power)).put("hr", JSONArray(hr))
        .put("rampStart", rampStart).put("rampEnd", rampEnd).put("first", first).put("increment", increment)
        .put("ftp", ftp).put("best", best).put("result", result)
        .apply { if (plan != null) put("name", name).put("plan", JSONArray(plan)) }

    val avgPower get() = if (power.isEmpty()) 0 else power.sum() / power.size

    /** Normalized Power: 4. Potenz-Mittel der über 30 s gemittelten Leistung; 0 = zu kurz */
    val normalizedPower: Int get() {
        if (power.size < 60) return 0
        var sum = 0.0; var window = 0
        for (i in power.indices) {
            window += power[i]
            if (i >= 30) window -= power[i - 30]
            if (i >= 29) sum += (window / 30.0).pow(4)
        }
        return (sum / (power.size - 29)).pow(0.25).roundToInt()
    }

    companion object {
        fun from(j: JSONObject): WorkoutData {
            fun list(k: String) = j.getJSONArray(k).let { a -> MutableList(a.length()) { a.getInt(it) } }
            return WorkoutData(list("power"), list("hr"), j.getInt("rampStart"), j.getInt("rampEnd"),
                j.getInt("first"), j.getInt("increment"), j.getInt("ftp"), j.getInt("best"), j.getInt("result"),
                if (j.has("plan")) j.getString("name") else null, if (j.has("plan")) list("plan") else null)
        }

        /**
         * Ältere Tests ohne gespeicherten Verlauf: Leistung und Puls aus der TCX-Datei, die Rampe wird gesucht –
         * für beide früheren Stufungen der Beginn, bei dem die getretene Leistung am längsten zu den Stufen passt.
         */
        fun fromTcx(tcx: String): WorkoutData? {
            val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            val time = Regex("<Time>([^<]+)</Time>")
            val watts = Regex("<ns3:Watts>(\\d+)<")
            val beat = Regex("<HeartRateBpm><Value>(\\d+)<")
            val power = ArrayList<Int>(); val hr = ArrayList<Int>()
            var t0 = 0L
            for (point in tcx.split("<Trackpoint>").drop(1)) {
                val t = time.find(point)?.let { iso.parse(it.groupValues[1])?.time } ?: continue
                if (power.isEmpty()) t0 = t
                val sec = ((t - t0) / 1000).toInt()
                if (sec < power.size || sec > 4 * 3600) continue
                // Die Aufzeichnung lässt etwa alle 80 s eine Sekunde aus (Takt knapp über 1 s): mit dem letzten Wert
                // füllen. Längere Lücken (Pause, Stand) sind 0 W
                val short = sec - power.size <= 2
                while (power.size < sec) {
                    power.add(if (short) power.lastOrNull() ?: 0 else 0); hr.add(if (short) hr.lastOrNull() ?: 0 else 0)
                }
                power.add(watts.find(point)?.groupValues?.get(1)?.toInt() ?: 0)
                hr.add(beat.find(point)?.groupValues?.get(1)?.toInt() ?: 0)
            }
            var found: WorkoutData? = null
            var score = 0
            for ((first, inc) in listOf(60 to 10, RampTest.FIRST to RampTest.INCREMENT)) {
                for (start in 0 until power.size - 60) {
                    var smooth = first.toDouble(); var weak = 0; var s = 0; var t = start
                    while (t < power.size && weak < RampTest.GIVE_UP) {
                        val target = first + ((t - start) / 60) * inc
                        smooth += (power[t] - smooth) / 3.0
                        weak = if (smooth < RampTest.MIN_SHARE * target) weak + 1 else 0
                        s += if (abs(power[t] - target) <= maxOf(6, target / 20)) 1 else -1
                        t++
                    }
                    if (s > score) { score = s; found = WorkoutData(power, hr, start, t, first, inc, ftp = 0) }
                }
            }
            val d = found ?: return null
            var best = 0.0
            for (a in d.rampStart..d.rampEnd - 60) best = maxOf(best, power.subList(a, a + 60).average())
            if (best <= 0) return null
            d.best = best.toInt(); d.result = (best * RampTest.SHARE).roundToInt(); d.ftp = d.result
            return d
        }
    }
}
