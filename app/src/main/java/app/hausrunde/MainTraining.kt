package app.hausrunde

import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import app.hausrunde.MainActivity.Companion.CARD
import app.hausrunde.ui.PlanView
import app.hausrunde.workout.Library
import app.hausrunde.workout.Training

// Reiter „Training“

internal fun MainActivity.trainingPage(): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(18)) }
    col.addView(text("Training", 22f, bold = true).apply { setPadding(0, 0, 0, dp(12)) })
    fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(12)) }
    val f = card()
    f.addView(sub(str(R.string.ftp_title)))
    ftpRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    f.addView(ftpRow)
    f.addView(text(str(R.string.ftp_hint), 13f, Color.GRAY))
    col.addView(f)
    val r = card()
    r.addView(sub(str(R.string.ramp_test)))
    r.addView(text(str(R.string.ramp_test_hint), 14f, Color.LTGRAY))
    r.addView(button(str(R.string.start_ramp_test)) {
        withTrainer { demo -> startActivity(Intent(this, WorkoutActivity::class.java).putExtra("demo", demo)) }
    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
    col.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    col.addView(sub(str(R.string.workouts)).apply { setPadding(0, dp(18), 0, dp(2)) })
    col.addView(text(str(R.string.workouts_hint), 13f, Color.GRAY))
    planList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(planList)
    return ScrollView(this).apply { addView(col) }
}

/** Karten der Trainings mit Profil; die Wattzahlen folgen der FTP */
private fun MainActivity.refreshPlans() {
    planList.removeAllViews()
    // gemeinsamer Höhenmaßstab, damit sich die Trainings vergleichen lassen
    val top = prefs.ftp * Library.plans.maxOf { p -> p.blocks.maxOf { maxOf(it.from, it.to) } } / 100
    for (p in Library.plans) {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(12)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        head.addView(oneLine(text(p.name, 16f, bold = true)), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(text(str(R.string.minutes, p.seconds / 60), 13f, Color.GRAY))
        card.addView(head)
        card.addView(text(p.info, 13f, Color.LTGRAY).apply { setPadding(0, dp(2), 0, dp(6)) })
        card.addView(PlanView(this, Training(p, prefs.ftp).ahead(0), prefs.ftp, top), LinearLayout.LayoutParams(-1, dp(48)))
        card.setOnClickListener {
            withTrainer { demo ->
                startActivity(Intent(this, TrainingActivity::class.java).putExtra("demo", demo).putExtra("plan", p.name))
            }
        }
        planList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }
}

/** Eingabefeld neu füllen (nach einem Test hat sich die FTP vielleicht geändert) */
internal fun MainActivity.refreshTraining() {
    ftpRow.removeAllViews()
    ftpRow.addView(numberRow("FTP (W)", prefs.ftp.toString(), false) { it.toIntOrNull()?.let { v -> if (v in 40..600) { prefs.ftp = v; refreshPlans() } } })
    refreshPlans()
}
