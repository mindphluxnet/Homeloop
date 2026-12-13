package app.hausrunde.render

import android.opengl.GLES30.*
import android.opengl.Matrix

/** Himmel mit Sonne und Wolken */
internal fun WorldRenderer.drawSky(sn: Sun, time: Float, cloud: Float) {
    // Himmel zuletzt (Tiefe = Fernebene, LEQUAL): nur sichtbare Pixel werden berechnet.
    // Strahlrichtung aus inverser (Projektion × Blickrichtung ohne Verschiebung)
    System.arraycopy(view, 0, tmp, 0, 16); tmp[12] = 0f; tmp[13] = 0f; tmp[14] = 0f
    Matrix.multiplyMM(model, 0, proj, 0, tmp, 0)
    Matrix.invertM(tmp, 0, model, 0)
    glDepthFunc(GL_LEQUAL)
    glDepthMask(false)
    glUseProgram(sky)
    glUniformMatrix4fv(uSkyInv, 1, false, tmp, 0)
    glUniform3f(uSkySun, sn.dir[0], sn.dir[1], sn.dir[2])
    glUniform3f(uSkyDisc, sn.disc[0], sn.disc[1], sn.disc[2])
    glUniform3f(uSkyHor, sn.horizon[0], sn.horizon[1], sn.horizon[2])
    glUniform3f(uSkyZen, sn.zenith[0], sn.zenith[1], sn.zenith[2])
    glUniform3f(uSkySunCol, sn.light[0], sn.light[1], sn.light[2])
    glUniform3f(uSkyCloudCol, sn.cloud[0], sn.cloud[1], sn.cloud[2])
    glUniform1f(uSkyNight, sn.night)
    glUniform1f(uSkyTime, time)
    glUniform1f(uSkyCloud, cloud)
    glUniform2f(uSkyOff, cloudX, cloudZ)
    glBindBuffer(GL_ARRAY_BUFFER, 0)
    for (a in 0..4) glDisableVertexAttribArray(a)
    glDrawArrays(GL_TRIANGLES, 0, 3)
    glDepthMask(true)
    glDepthFunc(GL_LESS)
}
