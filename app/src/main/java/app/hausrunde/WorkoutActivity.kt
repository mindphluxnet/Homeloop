package app.hausrunde

import android.app.AlertDialog
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import app.hausrunde.workout.RampTest
import app.hausrunde.workout.WorkoutData
import kotlin.math.ceil

/** Der FTP-Rampentest */
class WorkoutActivity : SessionActivity() {
    private lateinit var test: RampTest
    private lateinit var testBtn: Button
    private var asked = false

    override val sessionName get() = str(R.string.ramp_test_name)
    override val elapsed get() = test.elapsed
    override val rows = listOf(
        listOf("target" to str(R.string.t_target_w), "power" to str(R.string.t_actual_w), "hr" to str(R.string.hud_hr), "left" to str(R.string.t_left)),
        listOf("phase" to str(R.string.t_phase), "time" to str(R.string.hud_time), "cad" to str(R.string.hud_rpm), "trainer" to str(R.string.role_trainer)),
    )

    override fun createSession() = RampTest(Hub.prefs.ftp).also { test = it }
    override fun createData() = WorkoutData(ftp = test.oldFtp)
    override fun describe(meta: org.json.JSONObject) { meta.put("test", data.json()) }

    override fun addButtons(bar: LinearLayout) {
        testBtn = Button(this).apply { setOnClickListener { test.advance(); update() } }
        bar.addView(testBtn)
    }

    override fun collect() {
        if (!test.rampStart.isNaN()) data.rampStart = test.rampStart.toInt()
        if (!test.rampEnd.isNaN()) data.rampEnd = test.rampEnd.toInt()
        super.collect()
    }

    override fun refresh() {
        tile("target", test.target.toString())
        tile("left", clock(ceil(test.remaining).toInt().coerceAtLeast(0)))
        tile("phase", when (test.phase) {
            RampTest.Phase.WARMUP -> str(R.string.warmup)
            RampTest.Phase.RAMP -> str(R.string.step_n, test.level)
            RampTest.Phase.COOLDOWN -> str(R.string.cooldown)
            RampTest.Phase.DONE -> str(R.string.done)
        })
        tile("time", clock(test.elapsed.toInt()))
        note.text = when {
            test.phase == RampTest.Phase.WARMUP -> str(R.string.ramp_from, RampTest.FIRST)
            test.phase == RampTest.Phase.RAMP -> str(R.string.next_step, test.target + RampTest.INCREMENT)
            else -> test.result?.let { str(R.string.new_ftp, it) } ?: ""
        }
        testBtn.text = str(if (test.phase == RampTest.Phase.WARMUP) R.string.start_ramp else R.string.end_test)
        testBtn.visibility = if (test.phase == RampTest.Phase.WARMUP || test.phase == RampTest.Phase.RAMP) View.VISIBLE else View.GONE
    }

    /** Sobald die Rampe zu Ende ist: neue FTP anbieten (einmal) */
    override fun onTick() {
        if (asked || test.phase == RampTest.Phase.WARMUP || test.phase == RampTest.Phase.RAMP) return
        asked = true
        val ftp = test.result
        if (ftp == null) {
            Hub.ble.log("Rampentest: zu kurz für ein Ergebnis")
            AlertDialog.Builder(this).setTitle(str(R.string.no_result)).setMessage(str(R.string.ramp_too_short, test.oldFtp))
                .setPositiveButton("OK", null).show()
            return
        }
        data.best = test.best.toInt(); data.result = ftp; data.ftp = ftp
        Hub.ble.log("Rampentest: beste Minute ${data.best} W → FTP $ftp W (bisher ${test.oldFtp} W)${if (sim.demo) ", Demo" else ""}")
        AlertDialog.Builder(this).setTitle(str(R.string.new_ftp, ftp))
            .setMessage(str(R.string.ftp_result, data.best, test.oldFtp) +
                (if (sim.demo) str(R.string.was_demo) else "") + str(R.string.cool_down_now))
            .setPositiveButton(str(R.string.take_over)) { _, _ -> Hub.prefs.ftp = ftp }
            .setNegativeButton(str(R.string.keep_old), null)
            .setCancelable(false).show()
    }
}
