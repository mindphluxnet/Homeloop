package app.hausrunde.workout

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Abschnitt eines Trainings: Dauer (s), Leistung in % FTP am Anfang und Ende (verschieden = Rampe) */
class Block(
    val label: String, val seconds: Int, val from: Int, val to: Int = from,
    /** ohne ERG (Sprints): Leistung ist nur Richtwert */
    val free: Boolean = false,
    /** Soll-Trittfrequenz als Hinweis */
    val cadence: String? = null,
)

class Plan(val name: String, val info: String, val blocks: List<Block>) {
    val seconds get() = blocks.sumOf { it.seconds }
}

/**
 * Ablauf eines Trainings. Reine Logik ohne Android; die Zeit läuft nur über [step].
 *
 * Absturzschutz in ERG-Blöcken: Wird zu langsam getreten, hält der Trainer die Leistung mit immer mehr Widerstand,
 * bis nichts mehr geht. Dann sinkt das Soll auf [RESCUE] und fährt, sobald wieder getreten wird, über [RAMP_BACK] s
 * zurück. Ohne Trittfrequenzsensor (der D100 misst keine) entscheidet die Leistung.
 */
class Training(val plan: Plan, val ftp: Int) : Session {
    var index = 0; private set
    /** Sekunden im aktuellen Block */
    var time = 0.0; private set
    /** Sekunden seit Trainingsbeginn */
    var elapsed = 0.0; private set
    /** Intensität der ERG-Blöcke in % */
    var intensity = 100; private set
    /** Absturzschutz greift */
    var rescued = false; private set

    val block get() = plan.blocks.getOrNull(index)
    val next get() = plan.blocks.getOrNull(index + 1)
    override val finished get() = index >= plan.blocks.size
    override val free get() = block?.free == true
    /** Restzeit im Block (s) */
    val remaining get() = max(0.0, (block?.seconds ?: 0) - time)

    private var smooth = 0.0
    private var weak = 0.0
    private var strong = 0.0
    /** Sekunden seit dem letzten Sprung der Vorgabe: der Trainer braucht dann etwas, bis die Leistung folgt */
    private var settled = 0.0
    /** Sekunden seit Ende des Absturzschutzes */
    private var back = RAMP_BACK

    /** Vorgabe laut Plan zum Zeitpunkt [t] im Block [b] (W) */
    fun watts(b: Block, t: Double): Int {
        val share = b.from + (b.to - b.from) * (t / b.seconds).coerceIn(0.0, 1.0)
        val factor = if (b.free) 1.0 else intensity / 100.0
        return max((ftp * share / 100.0 * factor).roundToInt(), MIN_WATTS)
    }

    private val planned get() = block?.let { watts(it, time) } ?: MIN_WATTS
    private val rescueWatts get() = min(planned, max((ftp * RESCUE).roundToInt(), MIN_WATTS))

    override val target: Int get() = when {
        free -> planned
        rescued -> rescueWatts
        back < RAMP_BACK -> (rescueWatts + (planned - rescueWatts) * (back / RAMP_BACK)).roundToInt()
        else -> planned
    }

    override fun step(dt: Double, power: Double, cadence: Double) {
        val b = block ?: return
        time += dt; elapsed += dt; settled += dt
        smooth += (power - smooth) * (dt / 2.0).coerceAtMost(1.0)
        if (b.free) { rescued = false; weak = 0.0; back = RAMP_BACK } else guard(dt, cadence)
        if (time >= b.seconds) enter(index + 1, time - b.seconds)
    }

    private fun guard(dt: Double, cadence: Double) {
        val measured = !cadence.isNaN()
        if (rescued) {
            val going = if (measured) cadence > RECOVER_CADENCE else smooth >= 0.7 * rescueWatts
            strong = if (going) strong + dt else 0.0
            if (strong >= 3.0) { rescued = false; back = 0.0; weak = 0.0; settled = 0.0 }
            return
        }
        back = min(back + dt, RAMP_BACK)
        val slow = if (measured) cadence < MIN_CADENCE else settled > SETTLE && smooth < 0.5 * target
        weak = if (slow) weak + dt else 0.0
        if (weak >= if (measured) 3.0 else 5.0) { rescued = true; strong = 0.0 }
    }

    private fun enter(i: Int, offset: Double) {
        val before = target
        index = i; time = offset
        if (target > before * 1.15) { settled = 0.0; weak = 0.0 }
    }

    /** Rest des laufenden Blocks überspringen */
    fun skip() { if (!finished) enter(index + 1, 0.0) }

    /** Intensität der ERG-Blöcke um [d] Stufen zu je 5 % ändern */
    fun adjust(d: Int) { intensity = (intensity + 5 * d).coerceIn(70, 130); settled = 0.0 }

    /** Vorgabe für die kommenden Sekunden ab Trainingssekunde [from]; freie Blöcke negativ (Grafik) */
    fun ahead(from: Int): List<Int> {
        val out = ArrayList<Int>()
        var i = index
        // Beginn des Blocks i auf der Zeitachse
        var begin = elapsed - time
        var s = from
        while (i < plan.blocks.size) {
            val b = plan.blocks[i]
            while (s + 0.5 < begin + b.seconds) {
                val w = watts(b, s + 0.5 - begin)
                out.add(if (b.free) -w else w); s++
            }
            begin += b.seconds; i++
        }
        return out
    }

    companion object {
        /** darunter regelt der D100 nicht */
        const val MIN_WATTS = RampTest.EASY
        const val MIN_CADENCE = 50.0
        const val RECOVER_CADENCE = 70.0
        const val RESCUE = 0.5
        const val RAMP_BACK = 10.0
        const val SETTLE = 8.0
    }
}
