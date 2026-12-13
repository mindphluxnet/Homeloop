package app.hausrunde.render

import android.opengl.GLES30.*
import android.opengl.Matrix

/** Schatten und Fahrer (Rad, Räder, Oberkörper, Beine) */
internal fun WorldRenderer.drawRider() {
    // Schatten
    glUseProgram(shadow)
    System.arraycopy(base, 0, model, 0, 16)
    Matrix.translateM(model, 0, 0.12f, 0.03f, -0.08f)
    Matrix.scaleM(model, 0, 0.42f, 1f, 1.05f)
    Matrix.multiplyMM(tmp, 0, vp, 0, model, 0)
    glUniformMatrix4fv(uShMVP, 1, false, tmp, 0)
    glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
    glDepthMask(false)
    glEnable(GL_POLYGON_OFFSET_FILL); glPolygonOffset(-2f, -4f)
    glBindBuffer(GL_ARRAY_BUFFER, shadowVbo)
    Gl.bindVertex()
    glDrawArrays(GL_TRIANGLES, 0, 6)
    glDisable(GL_POLYGON_OFFSET_FILL)
    glDepthMask(true)
    glDisable(GL_BLEND)

    // Fahrer relativ zu seiner Lage: weit vom Ursprung (80-km-Runde bei km 50: > 20 km) sind Weltkoordinaten nur auf
    // Millimeter genau, Teile im Abstand weniger Millimeter (Trikotstreifen) flimmerten sonst
    glUseProgram(solid.id)
    System.arraycopy(base, 0, rel, 0, 16); rel[12] = 0f; rel[13] = 0f; rel[14] = 0f
    System.arraycopy(vp, 0, vpRel, 0, 16); Matrix.translateM(vpRel, 0, pos.x, pos.y, pos.z)
    glUniformMatrix4fv(solid.uVP, 1, false, vpRel, 0)
    glUniform3f(solid.uRel, pos.x, pos.y, pos.z)
    draw(rel, bikeVbo, bikeCount)
    for (z in floatArrayOf(-Models.WHEEL_Z, Models.WHEEL_Z)) {
        System.arraycopy(rel, 0, model, 0, 16)
        Matrix.translateM(model, 0, 0f, Models.WHEEL_R, z)
        Matrix.rotateM(model, 0, Math.toDegrees(wheelAngle.toDouble()).toFloat(), 1f, 0f, 0f)
        draw(model, wheelVbo, wheelCount)
    }
    System.arraycopy(rel, 0, model, 0, 16)
    val hip = Models.HIP
    Matrix.translateM(model, 0, hip[0], hip[1], hip[2])
    Matrix.rotateM(model, 0, Math.toDegrees(rock.toDouble()).toFloat(), 0f, 0f, 1f)
    Matrix.translateM(model, 0, -hip[0], -hip[1], -hip[2])
    draw(model, upperVbo, upperCount)
    legs.reset()
    Models.legs(legs, crank)
    val n = legs.count
    glBindBuffer(GL_ARRAY_BUFFER, legsVbo)
    val lb = legs.finish()
    glBufferData(GL_ARRAY_BUFFER, lb.limit(), lb, GL_STREAM_DRAW)
    draw(rel, legsVbo, n)
    glUniformMatrix4fv(solid.uVP, 1, false, vp, 0)
    glUniform3f(solid.uRel, 0f, 0f, 0f)
}
