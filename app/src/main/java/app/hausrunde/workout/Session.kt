package app.hausrunde.workout

/** Laufendes Training ohne Strecke (Rampentest oder Trainingsplan), von der Fahrphysik fortgeschrieben */
interface Session {
    /** Soll-Leistung (W); in freien Blöcken nur Richtwert */
    val target: Int
    /** frei: der Trainer folgt Gang und Steigung wie auf der Strecke, statt eine Leistung zu halten */
    val free: Boolean
    val finished: Boolean
    /** [cadence] ist NaN, wenn gerade keine gemessen wird (kein Sensor) */
    fun step(dt: Double, power: Double, cadence: Double)
}
