package app.hausrunde.workout

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * FTP-Rampentest: Einfahren, dann jede Minute eine Stufe mehr, bis nichts mehr geht, danach Ausfahren.
 * FTP = 75 % des besten gleitenden 60-s-Mittels der getretenen Leistung in der Rampe.
 * Reine Ablauflogik ohne Android; die Zeit läuft nur über [step] (in der Pause also nicht).
 */
class RampTest(val oldFtp: Int) : Session {
    enum class Phase { WARMUP, RAMP, COOLDOWN, DONE }

    var phase = Phase.WARMUP; private set
    /** Sekunden in der aktuellen Phase */
    var time = 0.0; private set
    /** Sekunden seit Testbeginn (alle Phasen), Zeitachse der Grafik */
    var elapsed = 0.0; private set
    /** Beginn und Ende der Rampe auf dieser Achse; NaN = noch nicht erreicht */
    var rampStart = Double.NaN; private set
    var rampEnd = Double.NaN; private set
    /** FTP-Vorschlag (W), sobald die Rampe beendet ist und mindestens 60 s gedauert hat */
    var result: Int? = null; private set
    /** bestes 60-s-Mittel der Rampe (W) */
    var best = 0.0; private set

    /** Nummer der Stufe, ab 1 */
    val level get() = (time / LEVEL).toInt() + 1

    override val free get() = false
    override val finished get() = phase == Phase.DONE

    /** Soll-Leistung (W) */
    override val target get() = if (phase == Phase.RAMP) FIRST + (level - 1) * INCREMENT else EASY

    /** Restzeit (s) in Einfahren, Stufe bzw. Ausfahren */
    val remaining get() = when (phase) {
        Phase.WARMUP -> WARMUP - time
        Phase.RAMP -> LEVEL - time % LEVEL
        Phase.COOLDOWN -> COOLDOWN - time
        Phase.DONE -> 0.0
    }

    // volle Sekunden der Rampe, gleitend über 60 s
    private val last = DoubleArray(60)
    private var count = 0
    private var secSum = 0.0
    private var secTime = 0.0
    /** gleitendes Mittel über etwa 3 s für Abbruch und Anzeige */
    var smooth = 0.0; private set
    private var weak = 0.0
    private var pedalled = false

    override fun step(dt: Double, power: Double, cadence: Double) {
        if (phase == Phase.DONE) return
        if (cadence > 0) pedalled = true
        time += dt
        elapsed += dt
        smooth += (power - smooth) * (dt / 3.0).coerceAtMost(1.0)
        when (phase) {
            Phase.WARMUP -> if (time >= WARMUP) startRamp()
            Phase.RAMP -> {
                secSum += power * dt; secTime += dt
                if (secTime >= 1.0 - 1e-9) {
                    last[count % last.size] = secSum / secTime; count++
                    secSum = 0.0; secTime = 0.0
                    if (count >= last.size) best = max(best, last.average())
                }
                // Trittfrequenz zählt nur, wenn überhaupt eine ankommt (der D100 misst keine) – sonst entscheidet die Leistung
                weak = if ((pedalled && cadence < MIN_CADENCE) || smooth < MIN_SHARE * target) weak + dt else 0.0
                if (weak >= GIVE_UP) endRamp()
            }
            Phase.COOLDOWN -> if (time >= COOLDOWN) phase = Phase.DONE
            Phase.DONE -> {}
        }
    }

    /** Knopf: Einfahren abkürzen bzw. Rampe beenden */
    fun advance() {
        when (phase) {
            Phase.WARMUP -> startRamp()
            Phase.RAMP -> endRamp()
            else -> {}
        }
    }

    private fun startRamp() { rampStart = elapsed; phase = Phase.RAMP; time = 0.0; weak = 0.0; smooth = max(smooth, FIRST.toDouble()) }

    private fun endRamp() {
        rampEnd = elapsed
        result = if (best > 0) (best * SHARE).roundToInt() else null
        phase = Phase.COOLDOWN; time = 0.0
    }

    companion object {
        const val WARMUP = 300.0
        const val COOLDOWN = 300.0
        const val LEVEL = 60.0
        /** erste Stufe und Zuwachs je Stufe (W) – unabhängig von der bisherigen FTP: eine veraltete FTP machte die
         *  Rampe sonst so flach und lang, dass das Ergebnis zu niedrig ausfiel */
        const val FIRST = 100
        const val INCREMENT = 20
        /** Leistung beim Ein- und Ausfahren (W); darunter regelt der D100 nicht (Bereich 50–600 W) */
        const val EASY = 50
        const val MIN_CADENCE = 50.0
        const val MIN_SHARE = 0.8
        /** so lange zu schwach → Rampe zu Ende (s) */
        const val GIVE_UP = 10.0
        const val SHARE = 0.75
    }
}
