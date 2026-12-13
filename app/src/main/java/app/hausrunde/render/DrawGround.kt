package app.hausrunde.render

import android.opengl.GLES30.*

/** Gelände, Wasser, Straßen und Gebäude; [cone]: Bäume nur im Blickkegel (Verfolgerkamera) */
internal fun WorldRenderer.drawGround(up: World, cx: Float, cz: Float, fx: Float, fz: Float, cone: Boolean) {
        // Bäume zuerst und von nah nach fern: dichter Wald verdeckt viel, der Tiefentest verwirft das Dahinterliegende
        // (Gelände, ferne Bäume) dann vor dem teuren Fragmentshader
        drawTrees(up, cx, cz, fx, fz, cone)
        // Gelände
        for (i in up.tiles.indices) {
            val t = up.tiles[i]
            if (!visible(t.cx, t.cz, cx, cz, fx, fz, 140f)) continue
            glBindBuffer(GL_ARRAY_BUFFER, tileVbo[i])
            Gl.bindVertex()
            val own = tileIdx.getOrElse(i) { 0 }
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, if (own != 0) own else tileIbo)
            glDrawElements(GL_TRIANGLES, if (own != 0) t.indexCount else tileIdxCount, GL_UNSIGNED_SHORT, 0)
        }
        // Wasserspiegel
        for (i in up.tiles.indices) {
            val t = up.tiles[i]
            if (waterVbo[i] == 0 || !visible(t.cx, t.cz, cx, cz, fx, fz, 140f)) continue
            glBindBuffer(GL_ARRAY_BUFFER, waterVbo[i])
            Gl.bindVertex()
            glDrawArrays(GL_TRIANGLES, 0, t.waterCount)
        }
        // Nebenstraßen aus den Kartendaten. Nur konstanter Tiefenversatz: der neigungsabhängige Anteil wird
        // bei flachem Blick in die Ferne zu mehreren Metern, dann scheint die Straße durch Kuppen hindurch.
        glEnable(GL_POLYGON_OFFSET_FILL)
        glPolygonOffset(0f, -2f)
        for (i in up.tiles.indices) {
            val t = up.tiles[i]
            if (sideVbo[i] == 0 || !visible(t.cx, t.cz, cx, cz, fx, fz, 140f)) continue
            glBindBuffer(GL_ARRAY_BUFFER, sideVbo[i])
            Gl.bindVertex()
            glDrawArrays(GL_TRIANGLES, 0, t.roadCount)
        }
        // Strecke (über den Nebenstraßen)
        glPolygonOffset(0f, -4f)
        for (i in up.tiles.indices) {
            val t = up.tiles[i]
            if (mainVbo.getOrElse(i) { 0 } == 0 || !visible(t.cx, t.cz, cx, cz, fx, fz, 140f)) continue
            glBindBuffer(GL_ARRAY_BUFFER, mainVbo[i])
            Gl.bindVertex()
            glDrawArrays(GL_TRIANGLES, 0, t.mainCount)
        }
        for (i in up.roads.indices) {
            val r = up.roads[i]
            // nach Lage (Abzweige haben keine Streckenmeter der gefahrenen Strecke)
            val ex = r.cx - pos.x; val ez = r.cz - pos.z
            if (ex * ex + ez * ez > 2100f * 2100f) continue
            glBindBuffer(GL_ARRAY_BUFFER, roadVbo[i])
            Gl.bindVertex()
            glDrawArrays(GL_TRIANGLES, 0, r.count)
        }
        glDisable(GL_POLYGON_OFFSET_FILL)
        // Gebäude
        for (i in up.tiles.indices) {
            val t = up.tiles[i]
            if (houseVbo[i] == 0 || !visible(t.cx, t.cz, cx, cz, fx, fz, 140f)) continue
            glBindBuffer(GL_ARRAY_BUFFER, houseVbo[i])
            Gl.bindHouse()
            glDrawArrays(GL_TRIANGLES, 0, t.houseCount)
        }
        glDisableVertexAttribArray(4)
}
