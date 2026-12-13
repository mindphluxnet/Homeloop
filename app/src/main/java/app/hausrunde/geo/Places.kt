package app.hausrunde.geo

import app.hausrunde.route.Route
import org.json.JSONObject

/**
 * Ortsnamen aus OSM (`place`-Punkte). Jeder Streckenpunkt bekommt den Ort, dessen Mittelpunkt – gemessen an
 * der typischen Ausdehnung der Ortsart – am nächsten liegt; so gewinnt im Stadtgebiet der Ortsteil.
 */
class Places private constructor(private val x: FloatArray, private val z: FloatArray, private val r: FloatArray,
                                 private val names: Array<String>) {
    val count get() = names.size

    /** Ort je Streckenpunkt (null = außerhalb); kurze Wechsel (< 150 m) werden geglättet. */
    fun along(route: Route): Array<String?> {
        val out = arrayOfNulls<String>(route.n)
        for (i in 0 until route.n) {
            var best = 1f; var name: String? = null
            for (k in names.indices) {
                val dx = x[k] - route.x[i]; val dz = z[k] - route.z[i]
                val q = (dx * dx + dz * dz) / (r[k] * r[k])
                if (q < best) { best = q; name = names[k] }
            }
            out[i] = name
        }
        // kurze Abschnitte dem vorigen zuschlagen (Ortsrand, Kreuzungen zwischen zwei Orten)
        val min = (150 / Route.STEP).toInt()
        var i = 0
        while (i < out.size) {
            var j = i
            while (j < out.size && out[j] == out[i]) j++
            if (i > 0 && j < out.size && j - i < min) for (k in i until j) out[k] = out[i - 1]
            i = j
        }
        return out
    }

    companion object {
        /** typischer Radius je Ortsart in m */
        private val RADIUS = mapOf("city" to 4000f, "town" to 1800f, "village" to 900f, "suburb" to 900f,
            "quarter" to 600f, "hamlet" to 350f)

        val QUERY_TYPES = RADIUS.keys.joinToString("|")

        fun parse(json: JSONObject, route: Route): Places {
            val els = json.getJSONArray("elements")
            val xs = ArrayList<Float>(); val zs = ArrayList<Float>(); val rs = ArrayList<Float>(); val ns = ArrayList<String>()
            val p = FloatArray(2)
            val seen = HashSet<String>()
            for (i in 0 until els.length()) {
                val e = els.getJSONObject(i)
                val tags = e.optJSONObject("tags") ?: continue
                val name = tags.optString("name").takeIf { it.isNotBlank() } ?: continue
                val rad = RADIUS[tags.optString("place")] ?: continue
                if (!e.has("lat")) continue
                route.project(e.getDouble("lat"), e.getDouble("lon"), p)
                if (!seen.add("$name ${p[0].toInt() / 100} ${p[1].toInt() / 100}")) continue
                xs.add(p[0]); zs.add(p[1]); rs.add(rad); ns.add(name)
            }
            return Places(xs.toFloatArray(), zs.toFloatArray(), rs.toFloatArray(), ns.toTypedArray())
        }
    }
}
