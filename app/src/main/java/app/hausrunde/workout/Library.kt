package app.hausrunde.workout

import app.hausrunde.R
import app.hausrunde.str
/** Fest eingebaute Trainings, von leicht nach hart */
object Library {
    private fun warmup(min: Int) = Block(str(R.string.warmup), min * 60, 45, 70)
    private fun cooldown(min: Int = 5) = Block(str(R.string.cooldown), min * 60, 60, 40)
    private fun easy(seconds: Int, percent: Int = 55) = Block(str(R.string.b_recovery), seconds, percent)

    /** [n] mal [work], dazwischen [rest]; die Blöcke werden durchnummeriert */
    private fun repeat(n: Int, rest: Block?, name: String = str(R.string.b_interval), work: (String) -> List<Block>) =
        (1..n).flatMap { i -> work("$name $i/$n") + listOfNotNull(rest.takeIf { i < n }) }

    private fun plan(name: String, info: String, warm: Int, main: List<Block>) =
        Plan(name, info, listOf(warmup(warm)) + main + cooldown())

    val plans = listOf(
        plan(str(R.string.p_recovery), str(R.string.p_recovery_i), 5,
            listOf(Block(str(R.string.b_easy), 20 * 60, 52))),
        plan(str(R.string.b_endurance), str(R.string.p_endurance_i), 10,
            listOf(Block(str(R.string.b_endurance), 45 * 60, 68))),
        plan(str(R.string.p_tempo), str(R.string.p_tempo_i), 10,
            repeat(3, easy(3 * 60)) { listOf(Block(it, 10 * 60, 83)) }),
        plan(str(R.string.p_force), str(R.string.p_force_i), 10,
            repeat(4, easy(4 * 60)) { listOf(Block(it, 6 * 60, 85, cadence = str(R.string.b_cadence_low))) }),
        plan("Sweet Spot 3×12", str(R.string.p_ss_i), 10,
            repeat(3, easy(4 * 60)) { listOf(Block(it, 12 * 60, 90)) }),
        plan(str(R.string.p_threshold), str(R.string.p_threshold_i), 12,
            repeat(2, easy(5 * 60)) { listOf(Block(it, 20 * 60, 97)) }),
        plan("Over-Unders 3×12", str(R.string.p_ou_i), 10,
            repeat(3, easy(5 * 60), str(R.string.b_set)) { set ->
                (1..4).flatMap { listOf(Block(str(R.string.b_under, set), 2 * 60, 95), Block(str(R.string.b_over, set), 60, 106)) }
            }),
        plan("30/30", str(R.string.p_3030_i), 10,
            repeat(2, easy(5 * 60), str(R.string.b_set)) { set ->
                (1..10).flatMap { listOf(Block(str(R.string.b_hard, set, it), 30, 120), Block(str(R.string.b_easy_set, set), 30, 50)) }
            }),
        plan("VO2max 5×4", str(R.string.p_vo2_i), 12,
            repeat(5, easy(4 * 60, 50)) { listOf(Block(it, 4 * 60, 112)) }),
        plan("Sprints 8×15 s", str(R.string.p_sprints_i), 12,
            repeat(8, null, "Sprint") { listOf(Block(it, 15, 175, free = true), easy(3 * 60 + 45)) }),
    )

    fun byName(name: String?) = plans.firstOrNull { it.name == name }
}
