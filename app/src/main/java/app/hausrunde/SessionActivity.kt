package app.hausrunde

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import app.hausrunde.route.Route
import app.hausrunde.sim.Recorder
import app.hausrunde.sim.Sim
import app.hausrunde.ui.WorkoutView
import app.hausrunde.workout.Session
import app.hausrunde.workout.WorkoutData
import java.io.File
import java.util.Locale

/** Training ohne Strecke: große Zahlen und die Trainingsgrafik, Aufzeichnung und Speichern. */
abstract class SessionActivity : Activity() {
    protected val main = Handler(Looper.getMainLooper())
    protected lateinit var sim: Sim
    protected lateinit var data: WorkoutData
    protected lateinit var note: TextView
    private lateinit var session: Session
    private lateinit var rec: Recorder
    private lateinit var chart: WorkoutView
    private lateinit var pauseBtn: Button
    private val tiles = HashMap<String, TextView>()
    private val labels = HashMap<String, TextView>()
    private var lastStep = 0L
    private var lastHud = 0L
    private var finishShown = false
    private var ending = false

    /** Name für Fahrtenliste, Datei und Strava */
    protected abstract val sessionName: String
    protected abstract fun createSession(): Session
    protected abstract fun createData(): WorkoutData
    /** Trainingssekunden bisher (in der Pause stehen sie) */
    protected abstract val elapsed: Double
    /** Kacheln: obere (große) und untere Zeile als Schlüssel zu Beschriftung */
    protected abstract val rows: List<List<Pair<String, String>>>
    /** eigene Knöpfe vor „Pause“ und „Ende“ */
    protected abstract fun addButtons(bar: LinearLayout)
    /** Kacheln, Hinweis und Knöpfe aktualisieren */
    protected abstract fun refresh()
    /** bei jedem Takt */
    protected open fun onTick() {}
    /** Kennzahlen der gespeicherten Fahrt ergänzen */
    protected abstract fun describe(meta: org.json.JSONObject)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hub.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val demo = intent.getBooleanExtra("demo", false)
        session = createSession()
        // gedachte flache Strecke: Fahrphysik und Aufzeichnung wie bei einer Fahrt (Kilometer für Strava)
        val n = 2001
        val flat = Route(sessionName, FloatArray(n) { it * Route.STEP.toFloat() }, FloatArray(n), FloatArray(n), FloatArray(n), 0.0, 0.0)
        sim = Sim(flat, Hub.ble, Hub.prefs, demo)
        sim.session = session
        // Testhilfe: files/demo_ramp „Zeitraffer Höchstleistung“, z. B. „20 145“
        if (demo) listOfNotNull(getExternalFilesDir(null), filesDir).map { File(it, "demo_ramp") }.firstOrNull { it.exists() }
            ?.readText()?.trim()?.split(' ')?.mapNotNull { it.toDoubleOrNull() }
            ?.takeIf { it.size == 2 }?.let { sim.demoWarp = it[0].coerceIn(1.0, 60.0); sim.demoMaxPower = it[1] }
        rec = Recorder(sim)
        data = createData()
        if (demo) Hub.ble.log("Demo-Modus")
        setContentView(buildView())
        // erst nach setContentView: vorher gibt es noch keine DecorView (Absturz)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        lastStep = SystemClock.elapsedRealtime()
        main.post(loop)
    }

    private fun buildView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(MainActivity.BG); setPadding(dp(10), dp(10), dp(10), dp(8))
        }
        fun card() = GradientDrawable().apply { setColor(MainActivity.CARD); cornerRadius = dp(8).toFloat() }
        for ((i, keys) in rows.withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((key, label) in keys) {
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = card(); setPadding(dp(4), dp(2), dp(4), dp(4)) }
                val value = TextView(this).apply {
                    textSize = if (i == 0) 48f else 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; isSingleLine = true; text = "–"
                }
                box.addView(value, LinearLayout.LayoutParams(-1, -2))
                val lab = TextView(this).apply { textSize = 12f; setTextColor(Color.LTGRAY); text = label; gravity = Gravity.CENTER }
                box.addView(lab)
                tiles[key] = value; labels[key] = lab
                row.addView(box, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
            }
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        chart = WorkoutView(this, data)
        root.addView(chart, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        note = TextView(this).apply { textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; setPadding(dp(8), 0, 0, 0) }
        bar.addView(note, LinearLayout.LayoutParams(0, -2, 1f))
        addButtons(bar)
        pauseBtn = Button(this).apply {
            text = str(R.string.pause)
            setOnClickListener { sim.paused = !sim.paused; text = str(if (sim.paused) R.string.resume else R.string.pause); update() }
        }
        bar.addView(pauseBtn)
        bar.addView(Button(this).apply { text = str(R.string.end); setOnClickListener { askEnd() } })
        root.addView(bar)
        return root
    }

    private val loop = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            sim.advance((now - lastStep) / 1000.0)
            lastStep = now
            rec.sample()
            collect()
            onTick()
            if (now - lastHud >= 250) { lastHud = now; update() }
            if (sim.finished && !finishShown) {
                finishShown = true
                update()
                AlertDialog.Builder(this@SessionActivity).setTitle(str(R.string.session_ended, sessionName)).setMessage(str(R.string.save_ride_q))
                    .setPositiveButton(str(R.string.save)) { _, _ -> end(true) }
                    .setNegativeButton(str(R.string.discard)) { _, _ -> end(false) }
                    .setCancelable(false).show()
            }
            main.postDelayed(this, 20)
        }
    }

    /** Verlauf für die Grafik: ein Wert je Sekunde Trainingszeit */
    protected open fun collect() {
        while (data.power.size < (elapsed + 1e-6).toInt()) {
            data.power.add(sim.power.toInt()); data.hr.add(sim.heartRate.toInt())
        }
    }

    protected fun tile(key: String, value: String, label: String? = null) {
        tiles[key]?.text = value
        if (label != null) labels[key]?.text = label
    }

    protected fun clock(seconds: Int) = String.format(Locale.GERMANY, "%d:%02d", seconds / 60, seconds % 60)

    protected fun update() {
        collect()
        tile("power", sim.power.toInt().toString())
        tile("hr", if (sim.heartRate > 0) sim.heartRate.toInt().toString() else "–")
        tile("cad", if (sim.demo || Hub.ble.cadenceKnown()) sim.cadence.toInt().toString() else "–")
        tile("trainer", when {
            sim.demo -> str(R.string.demo)
            !Hub.ble.trainerConnected() -> str(R.string.trainer_disconnected)
            !Hub.ble.trainerControllable() -> str(R.string.trainer_no_control)
            session.free -> str(R.string.trainer_free)
            Hub.ble.powerResult > 1 -> str(R.string.trainer_rejects_erg, Hub.ble.powerResult)
            else -> "ERG"
        })
        refresh()
        if (sim.paused) note.text = "PAUSE"
        chart.invalidate()
    }

    private fun askEnd() {
        AlertDialog.Builder(this).setTitle(str(R.string.end_training_q))
            .setPositiveButton(str(R.string.save)) { _, _ -> end(true) }
            .setNeutralButton(str(R.string.keep_riding), null)
            .setNegativeButton(str(R.string.discard)) { _, _ ->
                AlertDialog.Builder(this).setMessage(str(R.string.really_discard_q))
                    .setPositiveButton(str(R.string.discard)) { _, _ -> end(false) }.setNegativeButton(str(R.string.no), null).show()
            }.show()
    }

    private fun end(save: Boolean) {
        if (ending) return
        ending = true
        main.removeCallbacks(loop)
        Hub.ble.setTrainerGrade(0.0)
        if (save) saveRide(rec, sim.demo) { describe(it) }
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = askEnd()

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        Hub.ble.setTrainerGrade(0.0)
    }

    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
