package app.hausrunde.render

import android.opengl.GLES30.*
import app.hausrunde.render.WorldRenderer.Companion.LOD_FAR
import app.hausrunde.render.WorldRenderer.Companion.LOD_NEAR
import app.hausrunde.render.WorldRenderer.Companion.STREET_N
import kotlin.math.abs
import kotlin.math.sqrt

// Zeichnen: Bäume, hohe Teile, Sichtprüfung

/**
 * Hohe Teile (Windräder, Masten, Leiterseile) nach dem Himmel und durchsichtig: sie verschwinden im selben Dunst
 * wie der Boden unter ihnen (sonst schweben sie), aber in das, was wirklich dahinter ist – in Dunstfarbe gefärbt
 * stünden sie als Schattenriss vor Wolken und blauem Himmel. Seile verblassen schon viel früher als ihre Masten.
 */
internal fun WorldRenderer.drawTall(up: World, cx: Float, cz: Float, fx: Float, fz: Float) {
    glVertexAttrib4f(3, 0f, 0f, 0f, 1f)
    glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
    glUniform1i(tall.uWire, 0)
    for (i in up.far.indices) {
        val f = up.far[i]
        if (farVbo[i] == 0 || !visible(f.cx, f.cz, cx, cz, fx, fz, 720f)) continue
        glBindBuffer(GL_ARRAY_BUFFER, farVbo[i]); Gl.bindVertex()
        glDrawArrays(GL_TRIANGLES, 0, f.count)
    }
    if (rotorInst != 0) {
        glUniform1i(tall.uMode, 1)
        glUniform2f(tall.uYaw, yawX, yawZ)
        for ((vbo, cnt, sp) in arrayOf(Triple(nacelleVbo, nacelleCount, 0f), Triple(rotorVbo, rotorCount, 1f))) {
            glUniform1f(tall.uSpin, spin * sp); glUniform1f(tall.uPhase, sp)
            glBindBuffer(GL_ARRAY_BUFFER, vbo); Gl.bindVertex()
            glEnableVertexAttribArray(3); glVertexAttribDivisor(3, 1)
            glBindBuffer(GL_ARRAY_BUFFER, rotorInst)
            glVertexAttribPointer(3, 4, GL_FLOAT, false, 16, 0)
            glDrawArraysInstanced(GL_TRIANGLES, 0, cnt, up.rotorCount)
            glVertexAttribDivisor(3, 0); glDisableVertexAttribArray(3)
        }
        glVertexAttrib4f(3, 0f, 0f, 0f, 1f)
        glUniform1i(tall.uMode, 0)
    }
    // Seile zuletzt und ohne Tiefe zu schreiben (fast durchsichtig)
    glUniform1i(tall.uWire, 1)
    glDepthMask(false)
    for (i in up.far.indices) {
        val f = up.far[i]
        if (farLineVbo[i] == 0 || !visible(f.cx, f.cz, cx, cz, fx, fz, 720f)) continue
        glBindBuffer(GL_ARRAY_BUFFER, farLineVbo[i]); Gl.bindVertex()
        glDrawArrays(GL_LINES, 0, f.lineCount)
    }
    glDepthMask(true)
    glDisable(GL_BLEND)
}

internal fun WorldRenderer.draw(m: FloatArray, vbo: Int, count: Int) {
    glUniformMatrix4fv(solid.uModel, 1, false, m, 0)
    glBindBuffer(GL_ARRAY_BUFFER, vbo)
    Gl.bindVertex()
    glDrawArrays(GL_TRIANGLES, 0, count)
}

internal fun WorldRenderer.visible(x: Float, z: Float, cx: Float, cz: Float, fx: Float, fz: Float, radius: Float): Boolean {
    val dx = x - cx; val dz = z - cz
    val dist = sqrt(dx * dx + dz * dz)
    if (dist > 1700f + radius) return false
    return dx * fx + dz * fz > -radius
}

internal fun WorldRenderer.drawTrees(up: World, cx: Float, cz: Float, fx: Float, fz: Float, cone: Boolean) {
    // Bäume (instanziert), je Kachel eine Detailstufe nach Entfernung – gleich viele Draw Calls; ganz fern nur
    // der immer gezeichnete Teil (dichter Wald nur aus der Nähe). Sichtprüfung gegen den waagerechten
    // Bildwinkel (die Kronen ragen höchstens ~20 m über die Kachel), bei Testkamera nur die Halbebene.
    // Sichtbare Kacheln mit Bäumen nach Entfernung sortiert, nahe Detailstufen zuerst
    var nv = 0
    for (i in up.tiles.indices) {
        val t = up.tiles[i]
        if (treeInst[i][0] == 0 && treeInst[i][1] == 0) continue
        if (!visible(t.cx, t.cz, cx, cz, fx, fz, 140f)) continue
        val dx = t.cx - cx; val dz = t.cz - cz
        if (cone && !inCone(dx, dz, fx, fz, 150f)) continue
        val d2 = dx * dx + dz * dz
        treeOrder[nv] = (d2.toLong() shl 20) or i.toLong()
        nv++
    }
    java.util.Arrays.sort(treeOrder, 0, nv)
    for (lod in 0..2) for (k in 0..1) {
        val mesh = k * 3 + lod
        glBindBuffer(GL_ARRAY_BUFFER, tree[mesh])
        Gl.bindVertex()
        glEnableVertexAttribArray(3)
        glVertexAttribDivisor(3, 1)
        for (o in 0 until nv) {
            val i = (treeOrder[o] and 0xFFFFF).toInt()
            val t = up.tiles[i]
            val inst = treeInst[i][k]
            if (inst == 0) continue
            val d2 = (treeOrder[o] shr 20).toFloat()
            val l = if (d2 < LOD_NEAR * LOD_NEAR) 0 else if (d2 < LOD_FAR * LOD_FAR) 1 else 2
            if (l != lod) continue
            val n = if (lod == 2) t.treeBase[k] else t.treeCounts[k]
            if (n == 0) continue
            glBindBuffer(GL_ARRAY_BUFFER, inst)
            glVertexAttribPointer(3, 4, GL_FLOAT, false, 16, 0)
            glDrawArraysInstanced(GL_TRIANGLES, 0, treeVerts[mesh], n)
        }
        glVertexAttribDivisor(3, 0)
        glDisableVertexAttribArray(3)
        glVertexAttrib4f(3, 0f, 0f, 0f, 1f)
    }
}

/** Liegt ein Kreis (Mitte dx/dz relativ zur Kamera, radius) im waagerechten Bildwinkel um die Blickrichtung? */
internal fun WorldRenderer.inCone(dx: Float, dz: Float, fx: Float, fz: Float, radius: Float): Boolean {
    val along = dx * fx + dz * fz
    val side = abs(dx * fz - dz * fx)
    // Abstand des Mittelpunkts zur Kante des Sichtkeils (Kante: side = along · tanHalfH)
    val c = 1f / sqrt(1f + tanHalfH * tanHalfH)
    return (side - along * tanHalfH) * c < radius
}

/** Die [STREET_N] nächsten Laternen (höchstens 90 m) nach Abstand in [street]; Rest mit w = 0 */
internal fun WorldRenderer.nearestLamps(l: FloatArray?, cx: Float, cz: Float) {
    street.fill(0f); streetD.fill(Float.MAX_VALUE)
    if (l == null) return
    var k = 0
    while (k < l.size) {
        val dx = l[k] - cx; val dz = l[k + 2] - cz
        val d = dx * dx + dz * dz
        if (d < 90f * 90f && d < streetD[STREET_N - 1]) {
            var i = STREET_N - 1
            while (i > 0 && streetD[i - 1] > d) {
                streetD[i] = streetD[i - 1]; System.arraycopy(street, (i - 1) * 4, street, i * 4, 4); i--
            }
            streetD[i] = d
            street[i * 4] = l[k]; street[i * 4 + 1] = l[k + 1]; street[i * 4 + 2] = l[k + 2]; street[i * 4 + 3] = 1f
        }
        k += 4
    }
}
