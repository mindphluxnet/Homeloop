package app.hausrunde

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import app.hausrunde.geo.Features
import app.hausrunde.geo.Snap
import app.hausrunde.route.Detours
import app.hausrunde.route.Route
import java.util.Locale
import kotlin.concurrent.thread

// Fahrt: Gabelungen und Abzweige

/** Gabelung, die als Nächstes kommt (bis 400 m voraus), und ihr Streckenmeter */
internal fun RideActivity.nextFork(): Pair<Detours.Fork, Double>? {
    val d = det ?: return null; val s = sim ?: return null
    for (f in d.forks) {
        if (f in declined) continue
        val i = d.forkIndex(plan, f)
        if (i < 0) continue
        val at = i * Route.STEP
        if (at - s.distance in 15.0..400.0) return f to at
    }
    return null
}

internal fun RideActivity.updateFork() {
    val s = sim ?: return
    val box = forkBox ?: return
    if (undoPlan != null && s.distance > undoAt + 5) { undoPlan = null; undoFork = null }
    val uf = undoFork
    val text: String
    val side: Int
    if (uf != null) {
        side = uf.side
        text = str(R.string.fork_chosen,
            if (side < 0) "⬅" else "➡", uf.via?.let { str(R.string.via, it) } ?: "", str(if (side < 0) R.string.left else R.string.right), undoAt - s.distance)
        offer = null
    } else {
        val nf = nextFork()
        offer = nf?.first
        if (nf == null) { box.visibility = View.GONE; return }
        val (f, at) = nf
        side = f.side
        val what = when {
            f.mTo >= (det?.mainN ?: 0) - 1 && f.delta < 0 -> str(R.string.shortcut_home)
            f.delta < 0 -> str(R.string.shortcut)
            else -> str(R.string.extension)
        }
        text = str(R.string.fork_offer,
            if (side < 0) "⬅" else "➡", what, at - s.distance, f.via?.let { str(R.string.via, it) } ?: "",
            f.delta / 1000, f.climb, f.mainClimb, if (side < 0) "←" else "→")
    }
    box.text = text
    (box.layoutParams as FrameLayout.LayoutParams).let { lp ->
        val g = Gravity.CENTER_VERTICAL or if (side < 0) Gravity.START else Gravity.END
        if (lp.gravity != g) { lp.gravity = g; box.layoutParams = lp }
    }
    box.visibility = View.VISIBLE
}

/** Click links/rechts (dir −1/+1), andere freie Taste oder Antippen (0): abbiegen bzw. Abzweig abwählen */
internal fun RideActivity.turn(dir: Int) {
    val d = det ?: return; val s = sim ?: return
    val up = undoPlan
    if (up != null) {
        if (s.distance < undoAt) {
            undoFork?.let { declined.add(it) }
            undoPlan = null; undoFork = null
            applyPlan(up)
            Hub.ble.log("Abzweig abgewählt")
        }
        updateHud(); return
    }
    val f = offer ?: return
    if (dir != 0 && dir != f.side) { declined.add(f); offer = null; updateHud(); return }
    val i = d.forkIndex(plan, f)
    if (i < 0) return
    undoPlan = plan; undoFork = f; undoAt = i * Route.STEP
    applyPlan(d.take(plan, f))
    Hub.ble.log(String.format(Locale.GERMANY, "Abzweig %s bei %.2f km gewählt", f.name, undoAt / 1000))
    updateHud()
}

/** gefahrene Strecke auf [p] umstellen (bis zur aktuellen Stelle deckungsgleich) */
internal fun RideActivity.applyPlan(p: List<IntRange>) {
    val d = det ?: return; val s = sim ?: return; val ws = worldShown ?: return
    plan = p
    val r = d.compose(p, d.world)
    val st = if (Hub.prefs.stops) d.mapStops(p, mainStops, { it.at }) { o, at -> Features.OnRoute(at, o.signal) } else emptyList()
    s.reroute(r, st)
    renderer.route = d.compose(p, ws).laned()
    profile?.route = r
    val g = geo
    thread(name = "abzweig") {
        val pl = g?.places?.along(r)
        val stn = g?.ways?.filter { !it.crossing }?.takeIf { it.isNotEmpty() }?.let { Snap.streets(r, it) }
        main.post { if (sim?.route === r) { places = pl; streets = stn } }
    }
}
