package app.hausrunde.render

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import app.hausrunde.route.Route
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Zeichnet Himmel, Gelände, Bäume, Straße und den animierten Fahrer. */
class WorldRenderer(route: Route, internal val ride: RideView) : GLSurfaceView.Renderer {
    @Volatile var world: World? = null
    /** gefahrene Strecke (Darstellungshöhen); wechselt beim Abbiegen auf einen Abzweig */
    @Volatile var route: Route = route
    /** Testhilfe: feste Ortszeit in Stunden (z. B. 19.5), sonst NaN = echte Uhrzeit */
    @Volatile var hourOverride = Double.NaN
    /** Testhilfe: Kamera (zurück, Höhe, Blickpunkt voraus) in m statt der Verfolgerkamera */
    @Volatile var camOverride: FloatArray? = null

    /** ein Szenenprogramm mit den Orten seiner Uniforms */
    internal class Scene(val id: Int) {
        internal fun loc(name: String) = glGetUniformLocation(id, name)
        val uVP = loc("uVP")
        val uModel = loc("uModel")
        val uRel = loc("uRel")
        val uCam = loc("uCam")
        val uFog = loc("uFog")
        val uSun = loc("uSun")
        val uOrigin = loc("uOrigin")
        val uTime = loc("uTime")
        val uSway = loc("uSway")
        val uCloud = loc("uCloud")
        val uNightM = loc("uNight")
        val uLampPos = loc("uLampPos")
        val uLampDir = loc("uLampDir")
        val uRearPos = loc("uRearPos")
        val uLamp = loc("uLamp")
        val uStreet = loc("uStreet")
        val uSunCol = loc("uSunCol")
        val uAmbSky = loc("uAmbSky")
        val uAmbGnd = loc("uAmbGnd")
        val uZen = loc("uZen")
        val uMode = loc("uMode")
        val uSpin = loc("uSpin")
        val uYaw = loc("uYaw")
        val uPhase = loc("uPhase")
        val uClock = loc("uClock")
        val uSig = loc("uSig")
        val uWire = loc("uWire")
    }

    internal val sunState = Sun()
    internal val home = route.toLatLon(route.x[0], route.z[0])
    internal var sunT = 0L
    /** nächste Straßenlaternen zur Kamera (x, y, z, aktiv) für die Lichtflecken; Abstände zum Sortieren */
    internal val street = FloatArray(STREET_N * 4); internal val streetD = FloatArray(STREET_N)
    internal val v4 = FloatArray(4); internal val lampP = FloatArray(4); internal val lampD = FloatArray(4); internal val rearP = FloatArray(4)
    internal var uSkyZen = 0; internal var uSkySunCol = 0; internal var uSkyCloudCol = 0; internal var uSkyNight = 0; internal var uSkyDisc = 0

    /** Szene: [solid] deckend (fast alles), [tall] hohe Teile, durchsichtig im Dunst (siehe [drawTall]) */
    internal lateinit var solid: Scene; internal lateinit var tall: Scene
    internal var sky = 0; internal var shadow = 0
    internal var uSkyCloud = 0; internal var uSkyOff = 0
    /** Wolkenverschiebung (zieht mit dem Wind) und Baumwiegen */
    internal var cloudX = 0f; internal var cloudZ = 0f; internal var swayPhase = 0f
    internal var uSkyInv = 0; internal var uSkySun = 0; internal var uSkyTime = 0; internal var uSkyHor = 0
    /** Windräder: Gondel und Rotor (Modelle), Drehwinkel, Blickrichtung in den Wind */
    internal var nacelleVbo = 0; internal var nacelleCount = 0; internal var rotorVbo = 0; internal var rotorCount = 0
    internal var spin = 0f; internal var yawX = 0f; internal var yawZ = 1f
    internal var farVbo = IntArray(0); internal var farLineVbo = IntArray(0); internal var rotorInst = 0
    internal val sigPos = Route.Pos()
    internal var uShMVP = 0
    internal var tileIbo = 0; internal var tileIdxCount = 0
    /** eigene Indizes je Kachel (verfeinertes Gelände), 0 = gemeinsamer [tileIbo] */
    internal var tileIdx = IntArray(0)
    /** sichtbare Baumkacheln je Bild: Abstand² << 20 | Kachelindex */
    internal var treeOrder = LongArray(0)
    /** Baummodelle je Art und Detailstufe: Index Art · 3 + lod */
    internal val tree = IntArray(6); internal val treeVerts = IntArray(6)
    /** tan des halben waagerechten Öffnungswinkels (für die Sichtprüfung der Bäume) */
    internal var tanHalfH = 2f
    internal var bikeVbo = 0; internal var bikeCount = 0
    internal var wheelVbo = 0; internal var wheelCount = 0
    internal var upperVbo = 0; internal var upperCount = 0
    internal var legsVbo = 0; internal var shadowVbo = 0
    internal val legs = VB(512)
    internal var tileVbo = IntArray(0); internal var sideVbo = IntArray(0); internal var houseVbo = IntArray(0); internal var waterVbo = IntArray(0); internal var treeInst = Array(0) { IntArray(2) }; internal var roadVbo = IntArray(0); internal var mainVbo = IntArray(0)
    internal var uploaded: World? = null

    internal val proj = FloatArray(16); internal val view = FloatArray(16); internal val vp = FloatArray(16)
    internal val base = FloatArray(16); internal val rel = FloatArray(16); internal val vpRel = FloatArray(16); internal val model = FloatArray(16); internal val tmp = FloatArray(16)
    internal val ident = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    internal val pos = Route.Pos(); internal val back = Route.Pos()
    internal var camH = Float.NaN; internal var camY = 0f
    /** gezeigte Streckenposition (geglättet) */
    internal var shownD = Double.NaN
    internal var lastT = 0L
    internal var frames = 0; internal var fpsT = 0L
    internal val t0 = SystemClock.elapsedRealtime()
    internal var crank = 0f; internal var wheelAngle = 0f; internal var rock = 0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        solid = Scene(Gl.program(VS, FS))
        // eigenes Programm statt Schalter: mit veränderlichem Alpha in der Ausgabe lief das ganze Bild ein Viertel
        // langsamer (die GPU kann Verdecktes dann nicht mehr vorab verwerfen)
        tall = Scene(Gl.program(VS, FS.replaceFirst("\n", "\n#define TALL\n")))
        sky = Gl.program(SKY_VS, SKY_FS)
        shadow = Gl.program(SH_VS, SH_FS)
        uSkyZen = glGetUniformLocation(sky, "uZen"); uSkySunCol = glGetUniformLocation(sky, "uSunCol")
        uSkyCloudCol = glGetUniformLocation(sky, "uCloudCol"); uSkyNight = glGetUniformLocation(sky, "uNight")
        uSkyDisc = glGetUniformLocation(sky, "uDisc")
        uSkyCloud = glGetUniformLocation(sky, "uCloud"); uSkyOff = glGetUniformLocation(sky, "uOff")
        uSkyInv = glGetUniformLocation(sky, "uInv"); uSkySun = glGetUniformLocation(sky, "uSun")
        uSkyTime = glGetUniformLocation(sky, "uTime"); uSkyHor = glGetUniformLocation(sky, "uHor")
        uShMVP = glGetUniformLocation(shadow, "uMVP")
        // gemeinsamer Index für alle Geländekacheln
        val n = World.N
        val idx = Gl.direct(n * n * 6 * 2)
        for (j in 0 until n) for (i in 0 until n) {
            val a = (j * (n + 1) + i).toShort(); val b = (a + 1).toShort()
            val c = (a + n + 1).toShort(); val d = (c + 1).toShort()
            idx.putShort(a).putShort(c).putShort(b).putShort(b).putShort(c).putShort(d)
        }
        tileIdxCount = n * n * 6
        tileIbo = Gl.buffer(GL_ELEMENT_ARRAY_BUFFER, idx)
        for (lod in 0..2) {
            Models.conifer(lod).let { treeVerts[lod] = it.count; tree[lod] = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
            Models.broadleaf(lod).let { treeVerts[3 + lod] = it.count; tree[3 + lod] = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
        }
        Models.bike().let { bikeCount = it.count; bikeVbo = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
        Models.nacelle().let { nacelleCount = it.count; nacelleVbo = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
        Models.rotor().let { rotorCount = it.count; rotorVbo = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
        Models.wheel().let { wheelCount = it.count; wheelVbo = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
        Models.upper().let { upperCount = it.count; upperVbo = Gl.buffer(GL_ARRAY_BUFFER, it.finish()) }
        shadowVbo = Gl.buffer(GL_ARRAY_BUFFER, Models.shadowQuad().finish())
        legsVbo = IntArray(1).also { glGenBuffers(1, it, 0) }[0]
        uploaded = null
        glEnable(GL_DEPTH_TEST)
        glDisable(GL_CULL_FACE)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        glViewport(0, 0, w, h)
        Matrix.perspectiveM(proj, 0, 55f, w.toFloat() / h, 0.3f, FAR_PLANE)
        tanHalfH = tan(Math.toRadians(27.5).toFloat()) * w / h
    }

    internal fun upload(w: World) {
        tileVbo = IntArray(w.tiles.size) { Gl.buffer(GL_ARRAY_BUFFER, w.tiles[it].verts) }
        tileIdx = IntArray(w.tiles.size) { w.tiles[it].index?.let { b -> Gl.buffer(GL_ELEMENT_ARRAY_BUFFER, b) } ?: 0 }
        sideVbo = IntArray(w.tiles.size) { i -> w.tiles[i].roads?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 }
        waterVbo = IntArray(w.tiles.size) { i -> w.tiles[i].water?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 }
        houseVbo = IntArray(w.tiles.size) { i -> w.tiles[i].houses?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 }
        treeOrder = LongArray(w.tiles.size)
        treeInst = Array(w.tiles.size) { i -> IntArray(2) { k -> w.tiles[i].trees[k]?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 } }
        roadVbo = IntArray(w.roads.size) { Gl.buffer(GL_ARRAY_BUFFER, w.roads[it].verts) }
        mainVbo = IntArray(w.tiles.size) { i -> w.tiles[i].main?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 }
        farVbo = IntArray(w.far.size) { i -> w.far[i].verts?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 }
        farLineVbo = IntArray(w.far.size) { i -> w.far[i].lines?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0 }
        rotorInst = w.rotors?.let { Gl.buffer(GL_ARRAY_BUFFER, it) } ?: 0
        // Grafikspeicher voll: glBufferData lässt Puffer still leer (Kacheln fehlen) – wenigstens im Log sichtbar
        val err = glGetError()
        if (err != GL_NO_ERROR) android.util.Log.w("Hausrunde", "GL-Fehler beim Hochladen der Welt: 0x${Integer.toHexString(err)}")
        uploaded = w
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastT == 0L) 0f else ((now - lastT) / 1000f).coerceAtMost(0.2f)
        lastT = now
        val time = (now - t0) / 1000f
        // Bildrate alle 10 s ins Systemprotokoll (logcat), zum Prüfen der Leistung
        frames++
        if (now - fpsT >= 10000) { if (fpsT > 0) android.util.Log.d("Hausrunde", "fps ${frames * 1000 / (now - fpsT)}"); fpsT = now; frames = 0 }
        // Sonnenstand am Streckenstart, jede Sekunde neu
        if (now - sunT > 1000 || sunT == 0L) {
            sunT = now
            var utc = System.currentTimeMillis()
            val ho = hourOverride
            if (!ho.isNaN()) {
                val cal = java.util.Calendar.getInstance()
                cal.set(java.util.Calendar.HOUR_OF_DAY, 0); cal.set(java.util.Calendar.MINUTE, 0)
                cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
                utc = cal.timeInMillis + (ho * 3600000).toLong()
            }
            sunState.update(utc, home[0], home[1])
        }
        val sn = sunState
        val w = world
        if (w != null && uploaded !== w) upload(w)

        // Animation
        val cad = ride.cadence.toFloat(); val spd = ride.speed.toFloat(); val pwr = ride.power.toFloat()
        if (cad > 1f) crank = (crank + cad / 60f * 2 * PI.toFloat() * dt) % (2 * PI.toFloat())
        else {
            // ohne Treten die Pedale langsam waagerecht stellen (Kurbel bei ±90°)
            val target = if (crank < PI.toFloat()) PI.toFloat() / 2 else 1.5f * PI.toFloat()
            crank += (target - crank).coerceIn(-1.5f * dt, 1.5f * dt)
        }
        wheelAngle = (wheelAngle + spd / Models.WHEEL_R * dt) % (2 * PI.toFloat())
        val rockTarget = if (cad > 5) sin(crank) * (0.015f + min(pwr, 600f) / 600f * 0.06f) else 0f
        rock += (rockTarget - rock) * min(1f, dt * 12f)
        // Wetter: Wolken ziehen mit dem Wind (in Wolkenebenen-Einheiten), Bäume wiegen stärker und schneller
        val wx = ride.windX.toFloat(); val wz = ride.windZ.toFloat()
        val wind = sqrt(wx * wx + wz * wz)
        cloudX += (0.002f + wx * 0.004f) * dt; cloudZ += (0.001f + wz * 0.004f) * dt
        swayPhase += (1.0f + wind * 0.12f) * dt
        val sway = 0.35f + wind / 5f
        // Windräder: drehen ab ~2,5 m/s, volle Drehzahl (~15/min) ab ~10 m/s; Rotor zeigt in den Wind
        spin = (spin + 1.6f * ((wind - 2.5f) / 7.5f).coerceIn(0f, 1f) * dt) % (2 * PI.toFloat())
        if (wind > 0.3f) {
            val tx = -wx / wind; val tz = -wz / wind
            val k = min(1f, dt * 0.3f)
            yawX += (tx - yawX) * k; yawZ += (tz - yawZ) * k
            val yl = sqrt(yawX * yawX + yawZ * yawZ).coerceAtLeast(1e-3f); yawX /= yl; yawZ /= yl
        }
        val cloud = ride.cloud.toFloat()

        // Fahrer und Kamera
        // Die Simulation rückt im 20-ms-Takt des Hauptthreads vor (unregelmäßig), gezeichnet wird mit 60 Hz:
        // direkt übernommen springt die Kamera je Bild mal 0, mal 1–2 Schritte → Rütteln bei hohem Tempo.
        // Daher mit dem Tempo fortschreiben und nur weich zur Simulation ziehen; große Sprünge sofort.
        val sd = ride.distance
        if (shownD.isNaN() || abs(sd - shownD) > 15.0) shownD = sd
        else {
            val nd = shownD + ride.speed * dt
            shownD = max(shownD, nd + (sd - nd) * (1 - exp(-dt * 3.0)))
        }
        val d = shownD
        val route = this.route
        route.at(d, pos)
        route.at(d - 4.5, back)
        if (camH.isNaN()) { camH = pos.heading; camY = max(back.y, pos.y) + 1.9f }
        var dh = pos.heading - camH
        while (dh > PI) dh -= 2 * PI.toFloat(); while (dh < -PI) dh += 2 * PI.toFloat()
        camH += dh * (1 - exp(-dt * 3f))
        camY += (max(back.y + 1.9f, pos.y + 1.3f) - camY) * (1 - exp(-dt * 4f))
        val fx = sin(camH); val fz = cos(camH)
        // leicht rechts versetzt, damit man Beine und Kurbel sieht; Blick knapp links am Fahrer vorbei nach vorn
        val rx = -fz; val rz = fx
        var cx = pos.x - fx * 4.2f + rx * 1.1f; var cz = pos.z - fz * 4.2f + rz * 1.1f
        val co = camOverride
        if (co != null) {
            cx = pos.x - fx * co[0]; cz = pos.z - fz * co[0]; camY = pos.y + co[1]
            Matrix.setLookAtM(view, 0, cx, camY, cz, pos.x + fx * co[2], pos.y, pos.z + fz * co[2], 0f, 1f, 0f)
        } else
        Matrix.setLookAtM(view, 0, cx, camY, cz, pos.x + fx * 8f + rx * 0.3f, pos.y + 1.0f, pos.z + fz * 8f + rz * 0.3f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        // Grundmatrix des Fahrers
        Matrix.setIdentityM(base, 0)
        Matrix.translateM(base, 0, pos.x, pos.y, pos.z)
        Matrix.rotateM(base, 0, Math.toDegrees(pos.heading.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(base, 0, -Math.toDegrees(atan(pos.grade.toDouble())).toFloat(), 1f, 0f, 0f)
        // Scheinwerfer (leicht nach unten geneigt) und Rücklicht in Weltkoordinaten
        v4[0] = 0f; v4[1] = 0.80f; v4[2] = 0.6f; v4[3] = 1f; Matrix.multiplyMV(lampP, 0, base, 0, v4, 0)
        v4[0] = 0f; v4[1] = -0.045f; v4[2] = 1f; v4[3] = 0f; Matrix.multiplyMV(lampD, 0, base, 0, v4, 0)
        v4[0] = 0f; v4[1] = 0.785f; v4[2] = -0.23f; v4[3] = 1f; Matrix.multiplyMV(rearP, 0, base, 0, v4, 0)
        val ll = sqrt(lampD[0] * lampD[0] + lampD[1] * lampD[1] + lampD[2] * lampD[2])

        // Licht wirkt ab der Dämmerung
        val lampOn = ((3f - sn.elevation) / 7f).coerceIn(0f, 1f)
        nearestLamps(if (lampOn > 0f) world?.lamps else null, cx, cz)
        /** Programm wählen und alles setzen, was für das ganze Bild gilt */
        fun use(p: Scene) {
            glUseProgram(p.id)
            glUniformMatrix4fv(p.uVP, 1, false, vp, 0)
            glUniformMatrix4fv(p.uModel, 1, false, ident, 0)
            glUniform3f(p.uRel, 0f, 0f, 0f)
            glUniform3f(p.uCam, cx, camY, cz)
            glUniform3f(p.uFog, sn.horizon[0], sn.horizon[1], sn.horizon[2])
            glUniform3f(p.uSun, sn.dir[0], sn.dir[1], sn.dir[2])
            glUniform3f(p.uSunCol, sn.light[0], sn.light[1], sn.light[2])
            glUniform3f(p.uAmbSky, sn.ambSky[0], sn.ambSky[1], sn.ambSky[2])
            glUniform3f(p.uAmbGnd, sn.ambGround[0], sn.ambGround[1], sn.ambGround[2])
            glUniform3f(p.uZen, sn.zenith[0], sn.zenith[1], sn.zenith[2])
            glUniform1f(p.uNightM, ((-sn.elevation + 1f) / 6f).coerceIn(0f, 1f))
            glUniform1f(p.uLamp, lampOn)
            glUniform4fv(p.uStreet, STREET_N, street, 0)
            glUniform3f(p.uLampPos, lampP[0], lampP[1], lampP[2])
            glUniform3f(p.uLampDir, lampD[0] / ll, lampD[1] / ll, lampD[2] / ll)
            glUniform3f(p.uRearPos, rearP[0], rearP[1], rearP[2])
            // Ursprung für Rauschmuster, in Schritten der Musterperiode (Genauigkeit bei großen Koordinaten)
            glUniform2f(p.uOrigin, floor(cx / PERIOD) * PERIOD, floor(cz / PERIOD) * PERIOD)
            glUniform1f(p.uTime, swayPhase)
            glUniform1f(p.uSway, sway)
            glUniform1f(p.uCloud, cloud)
            glUniform1i(p.uMode, 0)
            glUniform1f(p.uClock, time)
            // Ampel, auf die der Fahrer zufährt: Zustand aus der Fahrphysik
            val sa = ride.signalAt
            if (!sa.isNaN()) {
                route.at(sa - 4.0, sigPos)
                glUniform4f(p.uSig, sigPos.x, sigPos.z, ride.signalState.toFloat(), 1f)
            } else glUniform4f(p.uSig, 0f, 0f, 0f, 0f)
            glDisableVertexAttribArray(3)
            glVertexAttrib4f(3, 0f, 0f, 0f, 1f)
            glDisableVertexAttribArray(4)
            glVertexAttrib4f(4, 0f, 0f, 0f, 0f)
        }
        use(solid)

        val up = uploaded
        if (up != null) drawGround(up, cx, cz, fx, fz, co == null)
        drawRider()
        drawSky(sn, time, cloud)
        if (up != null) {
            use(tall)
            drawTall(up, cx, cz, fx, fz)
        }
    }

    companion object {
        /** so viele Laternen beleuchten gleichzeitig (Shaderschleife) */
        const val STREET_N = 12
        /** Periode der Rauschmuster in Metern (Vielfaches von Kachel- und Feldgröße) */
        const val PERIOD = 1920f
        /** Ab diesen Entfernungen (Kachelmitte) einfache Baummodelle bzw. fern nur noch jeder dritte Waldbaum */
        const val LOD_NEAR = 160f
        const val LOD_FAR = 450f
        /** Fernebene (m); gezeichnet wird höchstens bis gut 2 km, dahinter ist alles Dunst */
        const val FAR_PLANE = 3500f
    }
}
