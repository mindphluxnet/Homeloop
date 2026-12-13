package app.hausrunde.geo

import org.json.JSONObject

/**
 * Weide, Auslauf oder Gehege aus OSM: Umrisse (x, z je Ring, ohne wiederholten Schlusspunkt) und die Tierart.
 * [animal] = [NONE]: nur Zaun (Tierart ohne Modell, z. B. Geflügel oder Schweine).
 */
class Pasture(val id: Long, val animal: Int, val rings: List<Pair<FloatArray, FloatArray>>) {
    companion object {
        const val NONE = 0
        const val COW = 1
        const val HORSE = 2
        const val SHEEP = 3
        const val DEER = 4

        /** Tierart aus animal_keeping bzw. animal; ohne Angabe je Fläche fest (aus der Id) Rind, Pferd oder Schaf */
        fun animal(tags: JSONObject, id: Long): Int {
            val v = tags.optString("animal_keeping").ifEmpty { tags.optString("animal") }
                .ifEmpty { tags.optString("livestock") }.substringBefore(';').trim().lowercase()
            if (v.isEmpty() || v == "yes") {
                if (tags.optString("meadow") == "paddock" || tags.optString("landuse") == "paddock") return HORSE
                return intArrayOf(COW, COW, HORSE, SHEEP)[(((id * 2654435761L) ushr 17).toInt() and 3)]
            }
            return when {
                listOf("cow", "cattle", "rind").any { it in v } -> COW
                listOf("horse", "pony", "ponies", "donkey", "pferd").any { it in v } -> HORSE
                listOf("sheep", "goat", "schaf", "ziege").any { it in v } -> SHEEP
                listOf("deer", "hirsch").any { it in v } -> DEER
                else -> NONE
            }
        }
    }
}
