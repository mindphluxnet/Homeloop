package app.hausrunde

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import app.hausrunde.workout.Library
import app.hausrunde.workout.Training
import app.hausrunde.workout.WorkoutData
import kotlin.math.ceil

/** Ein Training aus der [Library] (Intent-Extra „plan“ = Name) */
class TrainingActivity : SessionActivity() {
    private lateinit var training: Training
    private lateinit var lessBtn: Button
    private lateinit var moreBtn: Button
    private var tone: ToneGenerator? = null
    private var lastIndex = 0
    private var lastBeep = 0
    private var lastSkip = 0L
    private var rescued = false

    private val plan get() = Library.byName(intent.getStringExtra("plan")) ?: Library.plans.first()
    override val sessionName get() = plan.name
    override val elapsed get() = training.elapsed
    override val rows = listOf(
        listOf("target" to str(R.string.t_target_w), "power" to str(R.string.t_actual_w), "hr" to str(R.string.hud_hr), "left" to str(R.string.t_left_block)),
        listOf("phase" to str(R.string.t_block), "time" to str(R.string.hud_time), "cad" to str(R.string.hud_rpm), "level" to str(R.string.t_intensity), "trainer" to str(R.string.role_trainer)),
    )

    override fun createSession() = Training(plan, Hub.prefs.ftp).also { training = it }
    override fun createData() = WorkoutData(ftp = training.ftp, name = plan.name, plan = training.ahead(0).toMutableList())
    override fun describe(meta: org.json.JSONObject) { meta.put("training", data.json()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 90) } catch (e: RuntimeException) { Hub.ble.log("Hinweiston: $e"); null }
        // Click: +/− je nach Block Intensität oder Gang, jede andere Taste überspringt den Block
        Hub.ble.onShift = { d -> main.post { plusMinus(d) } }
        Hub.ble.onTurn = { _ -> main.post { skip() } }
        Hub.ble.log("Training: ${plan.name}, FTP ${training.ftp} W${if (sim.demo) ", Demo" else ""}")
    }

    override fun addButtons(bar: LinearLayout) {
        lessBtn = Button(this).apply { setOnClickListener { plusMinus(-1) } }
        moreBtn = Button(this).apply { setOnClickListener { plusMinus(1) } }
        bar.addView(lessBtn)
        bar.addView(moreBtn)
        bar.addView(Button(this).apply { text = str(R.string.skip_block); setOnClickListener { skip() } })
    }

    private fun plusMinus(d: Int) {
        if (training.finished) return
        if (training.free) sim.shift(d) else { training.adjust(d); replan() }
        update()
    }

    /** nicht öfter als alle 2 s, damit ein doppelter Druck nicht zwei Blöcke kostet */
    private fun skip() {
        val now = SystemClock.elapsedRealtime()
        if (training.finished || sim.paused || now - lastSkip < 2000) return
        lastSkip = now
        collect()
        training.skip()
        replan()
        update()
    }

    /** kommenden Teil der Grafik neu aufbauen (Intensität geändert, Block übersprungen) */
    private fun replan() {
        val p = data.plan ?: return
        while (p.size > data.power.size) p.removeAt(p.size - 1)
        p.addAll(training.ahead(p.size))
    }

    /** Hinweistöne 3, 2, 1 s vor dem Blockwechsel und ein längerer beim Wechsel */
    override fun onTick() {
        if (training.rescued != rescued) {
            rescued = training.rescued
            Hub.ble.log(if (rescued) "Training: Absturzschutz, Soll ${training.target} W" else "Training: weiter nach Plan")
        }
        if (sim.paused) return
        if (training.index != lastIndex) {
            lastIndex = training.index; lastBeep = 0
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 600)
            return
        }
        val left = ceil(training.remaining).toInt()
        if (!training.finished && left in 1..3 && left != lastBeep && training.time > 3) {
            lastBeep = left
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        }
    }

    override fun refresh() {
        val b = training.block
        tile("target", training.target.toString(), str(if (training.free) R.string.t_guide_w else R.string.t_target_w))
        tile("left", clock(ceil(training.remaining).toInt()))
        tile("phase", b?.label ?: str(R.string.done))
        tile("time", "${clock(training.elapsed.toInt())} / ${clock(data.plan?.size ?: 0)}")
        if (training.free) tile("level", (sim.gear + 1).toString(), str(R.string.hud_gear))
        else tile("level", str(R.string.intensity_pct, training.intensity), str(R.string.t_intensity))
        val next = training.next
        note.text = listOfNotNull(
            when {
                training.rescued -> str(R.string.keep_pedaling)
                training.free -> str(R.string.sprint)
                else -> b?.cadence
            },
            when {
                training.finished -> null
                next == null -> str(R.string.last_block)
                else -> str(R.string.then_block, next.label, clock(next.seconds),
                    if (next.from == next.to) "${training.watts(next, 0.0)} W" else "${training.watts(next, 0.0)}–${training.watts(next, next.seconds.toDouble())} W")
            },
        ).joinToString("  ·  ")
        lessBtn.text = if (training.free) str(R.string.gear_minus) else "−5 %"
        moreBtn.text = if (training.free) str(R.string.gear_plus) else "+5 %"
    }

    override fun onDestroy() {
        super.onDestroy()
        Hub.ble.onShift = null
        Hub.ble.onTurn = null
        tone?.release()
    }
}
