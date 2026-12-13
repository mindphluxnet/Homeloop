package app.hausrunde.sim

import app.hausrunde.R
import app.hausrunde.str
import app.hausrunde.Prefs
import app.hausrunde.ble.Ble
import app.hausrunde.route.Route
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Fahrphysik: Geschwindigkeit aus der Leistung, virtuelle Gänge und die an den Trainer gesendete Steigung.
 * Läuft auf dem Hauptthread; [distance] und [speed] liest auch der GL-Thread.
 */
class Sim(route: Route, private val ble: Ble, prefs: Prefs, val demo: Boolean, val weather: Weather = Weather.CALM) {
    private val mass = (prefs.riderKg + prefs.bikeKg).toDouble()
    private val physRatio = prefs.chainring.toDouble() / prefs.cog
    private val difficulty = prefs.difficulty / 100.0

    /** laufendes Training: der Trainer bekommt dann eine Leistung (ERG) statt der Steigung, außer in freien Blöcken */
    var session: app.hausrunde.workout.Session? = null
    /** in früheren Durchgängen gefahren (im Training beginnt die Strecke am Ende von vorn) */
    @Volatile private var lapped = 0.0
    /** insgesamt gefahren (m) */
    val total get() = lapped + distance
    /** Demo-Testfahrer: höchstens so viel Leistung (W) */
    var demoMaxPower = Double.MAX_VALUE
    /** Demo-Testhilfe: Trainingsuhr schneller laufen lassen */
    var demoWarp = 1.0

    /** gefahrene Strecke; wechselt beim Abbiegen (bis zur Gabelung deckungsgleich, siehe [reroute]) */
    @Volatile var route: Route = route; private set
    @Volatile var distance = 0.0; private set

    /**
     * Auf eine andere Strecke wechseln, die bis zur aktuellen Stelle mit der bisherigen übereinstimmt (Abzweig
     * gewählt oder abgewählt). Halte gelten neu; ein schon entschiedener nächster Halt bleibt, wenn er derselbe ist.
     */
    fun reroute(r: Route, newStops: List<app.hausrunde.geo.Features.OnRoute>) {
        val cur = stops.getOrNull(nextStop)
        route = r
        stops = newStops
        var k = 0
        while (k < newStops.size && newStops[k].at < distance - 1.0) k++
        if (newStops.getOrNull(k)?.at != cur?.at) { redUntil = Double.NaN; heldSince = Double.NaN; mustStop = false }
        nextStop = k
        finished = false
    }

    /** Demo: an anderer Stelle beginnen (zum Testen bestimmter Streckenstellen) */
    fun startAt(d: Double) {
        if (!demo) return
        distance = d.coerceIn(0.0, route.length)
        // auch rückwärts: Halte ab der neuen Stelle wieder gültig
        var k = 0
        while (k < stops.size && stops[k].at < distance - 1.0) k++
        nextStop = k; redUntil = Double.NaN; heldSince = Double.NaN; mustStop = false
        finished = false
    }
    @Volatile var speed = 0.0; private set
    var gear = 11; private set
    var paused = false
    var finished = false; private set
    var rideTime = 0.0; private set
    var power = 0.0; private set
    @Volatile var cadence = 0.0; private set
    /** Kadenz gemessen (Sensor oder Trainer) bzw. in der Demo vorgegeben, nicht nur geschätzt */
    @Volatile var cadenceMeasured = false; private set
    var heartRate = 0.0; private set
    var grade = 0.0; private set
    /** getretene Arbeit in J (nur ohne Pause) */
    var work = 0.0; private set
    /**
     * Verbrauchte Energie in kcal: Arbeit / Wirkungsgrad des Körpers (~24 %). Ergibt fast genau
     * 1 kcal je kJ – so rechnen auch Garmin, Zwift und Strava bei Leistungsdaten.
     */
    val kcal get() = work / 4184.0 / 0.24
    var trainerGrade = 0.0; private set

    /** Windschutz je Streckenpunkt (1 = offen, kleiner = geschützt, z. B. im Ort) */
    var shelter: ((Int) -> Double)? = null
    /** Wind in Fahrerhöhe (m/s) */
    @Volatile var wind = 0.0; private set
    /** Gegenwindanteil in Fahrerhöhe (m/s, negativ = Rückenwind) */
    var headwind = 0.0; private set
    /** Richtung, in die der Wind weht, relativ zur Fahrtrichtung (rad, 0 = von hinten, π = von vorn, + = nach rechts) */
    var windRel = 0.0; private set
    /** Wind in 10 m Höhe als Vektor in Weltkoordinaten (x = Ost, z = Süd), für Wolken und Bäume */
    @Volatile var windX = 0.0; private set
    @Volatile var windZ = 0.0; private set
    /** Ampeln und Stoppschilder auf der Strecke (Streckenmeter, aufsteigend) */
    var stops: List<app.hausrunde.geo.Features.OnRoute> = emptyList()
    private var nextStop = 0
    /** für den nächsten Halt entschieden: Ampel rot bis (Uhr) bzw. Stoppschild; NaN = noch offen */
    private var redUntil = Double.NaN
    @Volatile private var mustStop = false
    /** bremst auf einen Halt zu oder wartet dort (der Fahrer rollt bzw. steht, ohne zu treten) */
    val stopping get() = mustStop
    private var heldSince = Double.NaN
    private val rnd = java.util.Random()
    /** nächste Ampel in Sichtweite (Streckenmeter) oder NaN, und ihr Zustand: 0 grün, 1 rot, 2 rot-gelb */
    @Volatile var signalAt = Double.NaN; private set
    @Volatile var signalState = 0; private set
    /** Hinweis für die Anzeige, leer = nichts */
    var stopText = ""; private set
    /** Rollwiderstand am aktuellen Ort (nach Untergrund) */
    var crr = CRR; private set
    private var clock = 0.0
    private val wbuf = DoubleArray(2)
    private var acc = 0.0
    private val pos = Route.Pos()

    val gearRatio get() = GEARS[gear]

    fun shift(d: Int) {
        if (session?.free == false) return // im ERG-Modus ohne Wirkung
        val g = (gear + d).coerceIn(0, GEARS.size - 1)
        if (g != gear) { gear = g; ble.noteShift() }
    }

    /** Zeit fortschreiben (Sekunden seit dem letzten Aufruf). */
    fun advance(dt: Double) {
        acc += dt.coerceAtMost(0.5)
        while (acc >= STEP) { step(); acc -= STEP }
    }

    private fun step() {
        route.at(distance, pos)
        grade = pos.grade.toDouble()
        crr = crrAt(pos.index)
        updateWind()
        heartRate = ble.heartRate.get()
        if (demo) {
            cadence = if (paused) 0.0 else 85.0
            cadenceMeasured = true
            val t = session
            power = if (t == null) {
                val vv = cadence / 60.0 * gearRatio * WHEEL
                max(0.0, resist(vv, grade) * vv)
            } else if (paused) 0.0 else minOf(t.target.toDouble(), demoMaxPower)
        } else {
            power = max(0.0, ble.power.get())
            cadence = ble.cadence()
            cadenceMeasured = ble.cadenceKnown()
        }
        if (paused || finished) {
            trainerGrade = 0.0
            ble.setTrainerGrade(0.0)
            if (!finished) speed = 0.0
            return
        }
        if (holding()) {
            // wartet an Ampel/Stoppschild: Trainer leicht, damit das Anfahren klappt
            trainerGrade = 0.0
            ble.setTrainerGrade(0.0)
            return
        }
        session?.let { t ->
            // Uhr steht, solange vom Trainer nichts kommt (Verbindung weg) – sonst gälte das als Aufgeben
            if (demo || ble.power.fresh()) t.step(STEP * if (demo) demoWarp else 1.0, power, if (demo || ble.cadenceKnown()) cadence else Double.NaN)
            if (t.finished) {
                finished = true; speed = 0.0; ble.setTrainerGrade(0.0); return
            }
        }
        // Training: Tempo wie in der Ebene, die Strecke ist nur Kulisse (mit ERG-Leistung stünde man am Berg)
        val a = if (session != null) 0.0 else atan(grade)
        val f = power / max(speed, 1.0) - (mass * G * (crr * cos(a) + sin(a)) + aero(speed))
        speed = max(0.0, speed + f / mass * STEP)
        brakeForStop()
        distance += speed * STEP
        if (speed > 0.1 || power > 0) rideTime += STEP
        work += power * STEP
        if (distance >= route.length) {
            if (session != null) { lapped += route.length; distance = 0.0 }
            else { distance = route.length; finished = true; speed = 0.0 }
        }
        val t = session
        if (t != null && !t.free) { if (!demo) ble.setTrainerPower(t.target) }
        else {
            trainerGrade = computeTrainerGrade()
            ble.setTrainerGrade(trainerGrade)
        }
    }

    /**
     * Nächster Halt: Ab 150 m davor steht fest, ob die Ampel rot ist (dann 8–55 s) – am Stoppschild wird immer kurz
     * gehalten. Steht der Fahrer an der Haltelinie, wartet er hier. true = steht.
     */
    private fun holding(): Boolean {
        while (nextStop < stops.size && stops[nextStop].at < distance - 1.0) { nextStop++; redUntil = Double.NaN; heldSince = Double.NaN; mustStop = false }
        val st = stops.getOrNull(nextStop)
        if (st == null) { signalAt = Double.NaN; stopText = ""; return false }
        val rem = st.at - STOP_BACK - distance
        signalAt = if (st.signal && rem < 250) st.at else Double.NaN
        if (rem > 150) { stopText = ""; signalState = 0; mustStop = false; return false }
        if (redUntil.isNaN()) {
            mustStop = !st.signal || rnd.nextDouble() < 0.5
            redUntil = if (st.signal && mustStop) clock + 8 + rnd.nextDouble() * 47 else clock
        }
        if (st.signal) {
            val left = redUntil - clock
            mustStop = left > 0
            signalState = if (left <= 0) 0 else if (left < 1.5) 2 else 1
            stopText = if (mustStop) str(R.string.red_light, kotlin.math.ceil(left)) else ""
        } else {
            stopText = if (mustStop) str(R.string.stop_sign) else ""
        }
        if (!mustStop) return false
        // an der Haltelinie angekommen und (fast) stehend
        if (rem < 0.8 && speed < 0.6) {
            speed = 0.0
            if (heldSince.isNaN()) heldSince = clock
            if (!st.signal && clock - heldSince > 2.0) { mustStop = false; nextStop++; redUntil = Double.NaN; heldSince = Double.NaN; stopText = ""; return false }
            return true
        }
        return false
    }

    /** vor einem Halt bremsen (höchstens so schnell, dass es mit 2,5 m/s² bis zur Haltelinie reicht) */
    private fun brakeForStop() {
        if (!mustStop) return
        val st = stops.getOrNull(nextStop) ?: return
        val rem = st.at - STOP_BACK - distance
        val vmax = kotlin.math.sqrt(2 * BRAKE * max(0.0, rem - 0.3)) + 0.3
        if (speed > vmax) speed = vmax
    }

    /**
     * Rollwiderstand nach Wegart (gute Rennradreifen): glatte Straße am besten, Radwegasphalt rauer,
     * Wirtschaftsweg/Schotter deutlich zäher. Über ±25 m gemittelt, damit Übergänge nicht ruckeln.
     */
    private fun crrAt(i: Int): Double {
        val k = route.kind ?: return CRR_UNKNOWN
        var s = 0.0; var n = 0
        for (j in (i - 5).coerceAtLeast(0)..(i + 5).coerceAtMost(route.n - 1)) {
            s += when (k[j].toInt() and app.hausrunde.geo.Kind.MASK) {
                app.hausrunde.geo.Kind.MAJOR, app.hausrunde.geo.Kind.SECONDARY -> 0.0042
                app.hausrunde.geo.Kind.MINOR -> 0.0047
                app.hausrunde.geo.Kind.SERVICE -> 0.0052
                app.hausrunde.geo.Kind.CYCLE -> 0.0055
                app.hausrunde.geo.Kind.TRACK -> 0.009
                app.hausrunde.geo.Kind.PATH -> 0.011
                else -> CRR_UNKNOWN
            }
            n++
        }
        return s / n
    }

    /** Fahrwiderstand (N) bei v auf Steigung g – ohne Schwierigkeitsfaktor. */
    private fun resist(v: Double, g: Double): Double {
        val a = atan(g)
        return mass * G * (crr * cos(a) + sin(a)) + aero(v)
    }

    /** Luftwiderstand (N) bei v mit dem aktuellen Gegen-/Rückenwind; Rückenwind schiebt. */
    private fun aero(v: Double): Double {
        val va = v + headwind
        return 0.5 * RHO * CDA * va * abs(va)
    }

    private fun updateWind() {
        clock += STEP
        weather.windAt(clock, wbuf)
        val th = Math.toRadians(wbuf[1])
        windX = -sin(th) * wbuf[0]; windZ = cos(th) * wbuf[0]
        wind = wbuf[0] * Weather.GROUND * (shelter?.invoke(pos.index) ?: 1.0)
        // Fahrtrichtung (x, z) = (sin h, cos h), Wind weht nach (−sin θ, cos θ)
        val h = pos.heading.toDouble()
        val along = wind * (sin(h) * -sin(th) + cos(h) * cos(th))
        val cross = wind * (-cos(h) * -sin(th) + sin(h) * cos(th))
        headwind = -along
        windRel = atan2(cross, along)
    }

    private fun computeTrainerGrade(): Double {
        val vt = if (ble.trainerSpeed.fresh() && ble.trainerSpeed.get() > 0.5) ble.trainerSpeed.get()
        else cadence / 60.0 * physRatio * WHEEL
        val vv = vt * gearRatio / physRatio
        val fv = mass * G * (crr + grade * difficulty) + aero(vv)
        val ft = fv * gearRatio / physRatio
        val gs = (ft - TRAINER_CW * vt * vt) / (mass * G) - TRAINER_CRR
        return gs.coerceIn(-0.10, 0.20)
    }

    companion object {
        const val STEP = 0.02
        /** Haltelinie so weit vor dem Ampel-/Stoppknoten (m) */
        const val STOP_BACK = 4.0
        const val BRAKE = 2.5
        const val G = 9.81
        const val CRR = 0.004
        const val CRR_UNKNOWN = 0.005
        const val CDA = 0.35
        const val RHO = 1.225
        const val WHEEL = 2.1
        /**
         * Cw, das an den Trainer geht. 0, weil der Trainer den Luftwiderstand sonst mit seiner eigenen (wegen der
         * großen echten Übersetzung hohen) Geschwindigkeit rechnet – dann kämen fast nur negative Steigungen heraus
         * und der Trainer bliebe in den meisten Gängen auf Minimalwiderstand. Luftwiderstand steckt schon in F_v.
         */
        const val TRAINER_CW = 0.0
        /** Crr, das an den Trainer geht */
        const val TRAINER_CRR = 0.004
        val GEARS = DoubleArray(24) { 0.75 * (5.49 / 0.75).pow(it / 23.0) }
    }
}
