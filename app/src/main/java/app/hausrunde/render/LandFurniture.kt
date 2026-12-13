package app.hausrunde.render

import app.hausrunde.render.Land.Companion.BUS_GREEN
import app.hausrunde.render.Land.Companion.BUS_YELLOW
import app.hausrunde.render.Land.Companion.FRAME
import app.hausrunde.render.Land.Companion.GLASS
import app.hausrunde.render.Land.Companion.LAMP_POLE
import app.hausrunde.render.Land.Companion.ROOF_DARK
import app.hausrunde.render.Land.Companion.ROOF_HUT
import app.hausrunde.render.Land.Companion.STONE
import app.hausrunde.render.Land.Companion.WOOD
import app.hausrunde.render.Land.Companion.WOOD_DARK

// Landschaft: Haltestellen, Bänke, Hütten, Wegkreuze

/** Punkt im Objektsystem: u entlang (rechts von der Vorderseite), f nach vorn, y absolut */
internal fun Land.at(x: Float, z: Float, fx: Float, fz: Float, u: Float, f: Float, y: Float) =
    floatArrayOf(x - fz * u + fx * f, y, z + fx * u + fz * f)

/** Wartehäuschen: Glas hinten und an den Seiten, Flachdach, Sitzbank; Vorderseite (fx, fz) zur Straße */
internal fun Land.busShelter(vb: VB, x: Float, z: Float, y0: Float, fx: Float, fz: Float) {
    val l = 1.6f; val d = 0.7f; val h = 2.4f
    fun p(u: Float, f: Float, y: Float) = at(x, z, fx, fz, u, f, y0 + y)
    for (u in floatArrayOf(-l, l)) for (f in floatArrayOf(-d, d)) Props.beam(vb, p(u, f, -0.2f), p(u, f, h), 0.07f, FRAME)
    val back = floatArrayOf(-fx, 0f, -fz)
    Props.quad(vb, p(-l, -d, 0.15f), p(l, -d, 0.15f), p(l, -d, h - 0.1f), p(-l, -d, h - 0.1f), back, GLASS)
    for (u in floatArrayOf(-l, l)) {
        val n = floatArrayOf(-fz * kotlin.math.sign(u), 0f, fx * kotlin.math.sign(u))
        Props.quad(vb, p(u, -d, 0.15f), p(u, d * 0.2f, 0.15f), p(u, d * 0.2f, h - 0.1f), p(u, -d, h - 0.1f), n, GLASS)
    }
    val up = floatArrayOf(0f, 1f, 0f)
    Props.quad(vb, p(-l - 0.15f, -d - 0.15f, h + 0.06f), p(l + 0.15f, -d - 0.15f, h + 0.06f), p(l + 0.15f, d + 0.25f, h + 0.06f), p(-l - 0.15f, d + 0.25f, h + 0.06f), up, ROOF_DARK)
    Props.quad(vb, p(-l - 0.15f, d + 0.25f, h - 0.06f), p(l + 0.15f, d + 0.25f, h - 0.06f), p(l + 0.15f, d + 0.25f, h + 0.06f), p(-l - 0.15f, d + 0.25f, h + 0.06f), floatArrayOf(fx, 0f, fz), ROOF_DARK)
    Props.quad(vb, p(-1.2f, -d + 0.05f, 0.46f), p(1.2f, -d + 0.05f, 0.46f), p(1.2f, -d + 0.42f, 0.46f), p(-1.2f, -d + 0.05f + 0.37f, 0.46f), up, WOOD)
    for (u in floatArrayOf(-1f, 1f)) Props.beam(vb, p(u, -d + 0.2f, 0f), p(u, -d + 0.2f, 0.45f), 0.05f, FRAME)
}

/** Haltestellenschild: grüner Ring, gelbe Scheibe, grünes H; Schild quer zur Straße (Normale (nx, nz)) */
internal fun Land.busSign(vb: VB, x: Float, z: Float, y0: Float, nx: Float, nz: Float) {
    Props.beam(vb, floatArrayOf(x, y0 - 0.3f, z), floatArrayOf(x, y0 + 2.62f, z), 0.07f, LAMP_POLE)
    val cy = y0 + 2.35f
    val hx = -nz; val hz = nx // waagrecht in der Schildebene
    for (sg in floatArrayOf(1f, -1f)) {
        fun m(o: Float) = floatArrayOf(x + nx * o * sg, cy, z + nz * o * sg)
        Props.disc(vb, m(0.04f), nx * sg, nz * sg, 0.27f, 16, BUS_GREEN, mat = Gl.MAT_REFLECT)
        Props.disc(vb, m(0.05f), nx * sg, nz * sg, 0.22f, 16, BUS_YELLOW, mat = Gl.MAT_REFLECT)
        val o = 0.06f
        fun q(u0: Float, v0: Float, u1: Float, v1: Float) {
            fun c(u: Float, v: Float) = floatArrayOf(x + nx * o * sg + hx * u, cy + v, z + nz * o * sg + hz * u)
            Props.quad(vb, c(u0, v0), c(u1, v0), c(u1, v1), c(u0, v1), floatArrayOf(nx * sg, 0f, nz * sg), BUS_GREEN, Gl.MAT_REFLECT)
        }
        q(-0.1f, -0.12f, -0.055f, 0.12f); q(0.055f, -0.12f, 0.1f, 0.12f); q(-0.055f, -0.025f, 0.055f, 0.025f)
    }
}

/** Bank, Blick nach (fx, fz) */
internal fun Land.bench(vb: VB, x: Float, z: Float, y0: Float, fx: Float, fz: Float) {
    fun p(u: Float, f: Float, y: Float) = at(x, z, fx, fz, u, f, y0 + y)
    val up = floatArrayOf(0f, 1f, 0f)
    Props.quad(vb, p(-0.9f, -0.22f, 0.45f), p(0.9f, -0.22f, 0.45f), p(0.9f, 0.22f, 0.45f), p(-0.9f, 0.22f, 0.45f), up, WOOD)
    Props.quad(vb, p(-0.9f, -0.24f, 0.55f), p(0.9f, -0.24f, 0.55f), p(0.9f, -0.32f, 0.92f), p(-0.9f, -0.32f, 0.92f), floatArrayOf(fx, 0.2f, fz), WOOD)
    for (u in floatArrayOf(-0.75f, 0.75f)) {
        Props.beam(vb, p(u, 0.15f, -0.1f), p(u, 0.15f, 0.45f), 0.06f, FRAME)
        Props.beam(vb, p(u, -0.2f, -0.1f), p(u, -0.28f, 0.92f), 0.06f, FRAME)
    }
}

/** Schutzhütte aus Holz, vorn offen, Satteldach (First entlang der Vorderseite) */
internal fun Land.hut(vb: VB, x: Float, z: Float, y0: Float, fx: Float, fz: Float, r: Float) {
    val l = r; val d = r * 0.75f; val e = 2.1f; val top = e + r * 0.55f
    fun p(u: Float, f: Float, y: Float) = at(x, z, fx, fz, u, f, y0 + y)
    val back = floatArrayOf(-fx, 0f, -fz)
    Props.quad(vb, p(-l, -d, -0.3f), p(l, -d, -0.3f), p(l, -d, e), p(-l, -d, e), back, WOOD_DARK)
    for (u in floatArrayOf(-l, l)) {
        val n = floatArrayOf(-fz * kotlin.math.sign(u), 0f, fx * kotlin.math.sign(u))
        Props.quad(vb, p(u, -d, -0.3f), p(u, d, -0.3f), p(u, d, e), p(u, -d, e), n, WOOD_DARK)
        Props.quad(vb, p(u, -d, e), p(u, d, e), p(u, 0f, top), p(u, 0f, top), n, WOOD_DARK)
    }
    for (sg in floatArrayOf(-1f, 1f)) {
        val n = floatArrayOf(fx * sg * 0.6f, 0.8f, fz * sg * 0.6f)
        Props.quad(vb, p(-l - 0.3f, sg * (d + 0.4f), e - 0.25f), p(l + 0.3f, sg * (d + 0.4f), e - 0.25f), p(l + 0.3f, 0f, top), p(-l - 0.3f, 0f, top), n, ROOF_HUT)
    }
    Props.quad(vb, p(-l + 0.2f, -d + 0.05f, 0.45f), p(l - 0.2f, -d + 0.05f, 0.45f), p(l - 0.2f, -d + 0.45f, 0.45f), p(-l + 0.2f, -d + 0.45f, 0.45f), floatArrayOf(0f, 1f, 0f), WOOD)
}

/** Wegkreuz: Steinsockel, Kreuz aus Holz oder Stein; Querbalken parallel zur Vorderseite */
internal fun Land.wayCross(vb: VB, x: Float, z: Float, y0: Float, fx: Float, fz: Float) {
    val stone = Noise.hash(x, z, 97) < 0.5f
    val c = if (stone) STONE else WOOD_DARK
    Props.block(vb, x, z, fx, fz, y0 - 0.3f, y0 + 0.5f, 0.32f, 0.28f, STONE)
    Props.beam(vb, floatArrayOf(x, y0 + 0.5f, z), floatArrayOf(x, y0 + 3.0f, z), 0.16f, c)
    Props.beam(vb, at(x, z, fx, fz, -0.5f, 0f, y0 + 2.35f), at(x, z, fx, fz, 0.5f, 0f, y0 + 2.35f), 0.14f, c)
}

/** Bildstock: Steinpfeiler mit Nische und kleinem Dach */
internal fun Land.shrine(vb: VB, x: Float, z: Float, y0: Float, fx: Float, fz: Float) {
    Props.block(vb, x, z, fx, fz, y0 - 0.3f, y0 + 1.3f, 0.2f, 0.18f, STONE)
    Props.block(vb, x, z, fx, fz, y0 + 1.3f, y0 + 1.85f, 0.3f, 0.3f, STONE)
    Props.disc(vb, floatArrayOf(x + fx * 0.31f, y0 + 1.57f, z + fz * 0.31f), fx, fz, 0.16f, 12, floatArrayOf(0.22f, 0.24f, 0.36f))
    Props.block(vb, x, z, fx, fz, y0 + 1.85f, y0 + 2.25f, 0.42f, 0.02f, ROOF_HUT)
}
