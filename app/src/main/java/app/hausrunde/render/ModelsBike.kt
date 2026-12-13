package app.hausrunde.render

// Modelle: Rennrad (Rahmen starr, Laufrad)

/** Rahmen, Gabel, Sattel, Rennlenker, Antrieb (ohne Kurbeln), Flasche, Beleuchtung – starr. */
fun Models.bike(): VB {
    val vb = VB(4096)
    val p = Path(12)
    val by = BB[1]; val bz = BB[2]
    // Rahmen: runde, verjüngte Rohre; abfallendes Oberrohr (Compact)
    loft(vb, p.clear().add(0f, by, bz, 0.027f, 0.031f, FRAME).add(0f, 0.66f, 0.42f, 0.024f, 0.028f, FRAME), 8) // Unterrohr
    tube(vb, 0f, 0.72f, -0.145f, 0f, 0.80f, 0.385f, 0.018f, 0.021f, 8, FRAME)             // Oberrohr
    tube(vb, 0f, by, bz, 0f, 0.74f, -0.15f, 0.019f, 0.018f, 8, FRAME, true)               // Sitzrohr
    tube(vb, 0f, 0.645f, 0.424f, 0f, 0.835f, 0.376f, 0.026f, 0.023f, 8, FRAME, true)      // Steuerrohr
    tube(vb, -0.04f, by, bz, 0.04f, by, bz, 0.024f, 0.024f, 8, FRAME, true)               // Tretlagergehäuse
    tube(vb, -0.076f, by, bz, 0.076f, by, bz, 0.011f, 0.011f, 6, METAL)                   // Welle
    for (i in 0..1) {
        val s = if (i == 0) 1f else -1f
        tube(vb, s * 0.062f, WHEEL_R, -WHEEL_Z, s * 0.03f, by, bz, 0.009f, 0.012f, 6, FRAME)         // Kettenstrebe
        tube(vb, s * 0.062f, WHEEL_R, -WHEEL_Z, s * 0.02f, 0.70f, -0.14f, 0.008f, 0.008f, 6, FRAME)  // Sitzstrebe
        // Gabelscheide, leicht geschwungen
        loft(vb, p.clear().add(s * 0.028f, 0.652f, 0.423f, 0.014f, 0.018f, DARK).add(s * 0.052f, 0.60f, 0.433f, 0.012f, 0.016f, DARK)
            .add(s * 0.056f, 0.48f, 0.461f, 0.011f, 0.014f, DARK).add(s * 0.056f, 0.39f, 0.483f, 0.009f, 0.011f, DARK)
            .add(s * 0.056f, WHEEL_R, WHEEL_Z, 0.008f, 0.009f, DARK), 6, false, true)
        // Rennlenker: Bogen vom Oberlenker nach vorn und unten, Bremsgriff (Hand liegt darauf)
        val x = s * 0.2f; val r = 0.0125f
        loft(vb, p.clear().add(x, 0.855f, 0.47f, r, r, DARK).add(x, 0.857f, 0.51f, r, r, DARK).add(x, 0.846f, 0.548f, r, r, DARK)
            .add(x, 0.806f, 0.565f, r, r, DARK).add(x, 0.757f, 0.547f, r, r, DARK).add(x, 0.737f, 0.495f, r, r, DARK)
            .add(x, 0.737f, 0.44f, r, r, DARK), 6, true, true)
        loft(vb, p.clear().add(x, 0.85f, 0.535f, 0.016f, 0.02f, DARK).add(x, 0.88f, 0.57f, 0.016f, 0.02f, DARK)
            .add(x, 0.912f, 0.588f, 0.014f, 0.016f, DARK).add(x, 0.922f, 0.592f, 0.006f, 0.006f, DARK), 6)
    }
    tube(vb, 0f, 0.72f, -0.145f, 0f, 0.90f, -0.189f, 0.0135f, 0.0135f, 6, METAL)          // Sattelstütze
    // Sattel: hinten breit, schmale Nase
    loft(vb, p.clear().add(0f, 0.926f, -0.335f, 0.02f, 0.006f, DARK).add(0f, 0.925f, -0.32f, 0.062f, 0.013f, DARK)
        .add(0f, 0.918f, -0.27f, 0.068f, 0.016f, DARK).add(0f, 0.915f, -0.2f, 0.045f, 0.015f, DARK)
        .add(0f, 0.915f, -0.12f, 0.022f, 0.013f, DARK).add(0f, 0.915f, -0.065f, 0.014f, 0.008f, DARK), 8, true, true)
    tube(vb, 0f, 0.83f, 0.378f, 0f, 0.855f, 0.47f, 0.017f, 0.015f, 6, DARK, true)         // Vorbau
    tube(vb, -0.2f, 0.855f, 0.47f, 0.2f, 0.855f, 0.47f, 0.0125f, 0.0125f, 6, DARK, true)  // Oberlenker
    // Antrieb: Kettenblatt (Stern dreht mit den Kurbeln, siehe legs), Kassette, Kette, Schaltwerk
    lathe(vb, floatArrayOf(0.063f, 0.078f, 0.067f, 0.078f, 0.067f, 0.1f, 0.063f, 0.1f), 20, by, bz) { _, _ -> METAL }
    loft(vb, p.clear().add(0.02f, WHEEL_R, -WHEEL_Z, 0.055f, 0.055f, METAL).add(0.046f, WHEEL_R, -WHEEL_Z, 0.026f, 0.026f, METAL), 12, true, true)
    seg(vb, floatArrayOf(0.065f, by + 0.1f, bz), floatArrayOf(0.036f, WHEEL_R + 0.04f, -WHEEL_Z), 0.006f, 0.01f, DARK)        // Kette oben
    seg(vb, floatArrayOf(0.065f, by - 0.1f, bz), floatArrayOf(0.04f, 0.228f, -0.462f), 0.006f, 0.01f, DARK)                  // Kette unten
    tube(vb, 0.044f, 0.33f, -0.5f, 0.042f, 0.245f, -0.47f, 0.009f, 0.007f, 4, DARK)                                          // Schaltwerk
    disc(vb, 0.04f, 0.295f, -0.49f, 0.02f, 0.006f, 8, DARK)
    disc(vb, 0.04f, 0.245f, -0.47f, 0.022f, 0.006f, 8, DARK)
    // Trinkflasche am Unterrohr (Richtung 0/0,627/0,779, 65 mm über der Rohrachse); dunkler Ring = Halter
    val fy = 0.416f; val fz = 0.012f; val dy = 0.627f; val dz = 0.779f
    loft(vb, p.clear().add(0f, fy, fz, 0.033f, 0.033f, JERSEY2).add(0f, fy + dy * 0.07f, fz + dz * 0.07f, 0.036f, 0.036f, DARK)
        .add(0f, fy + dy * 0.1f, fz + dz * 0.1f, 0.036f, 0.036f, JERSEY2).add(0f, fy + dy * 0.15f, fz + dz * 0.15f, 0.036f, 0.036f, JERSEY2)
        .add(0f, fy + dy * 0.175f, fz + dz * 0.175f, 0.02f, 0.02f, DARK).add(0f, fy + dy * 0.2f, fz + dz * 0.2f, 0.015f, 0.015f, DARK), 8, true, true)
    // Beleuchtung nach StVZO: Scheinwerfer vorn, Rücklicht und roter Rückstrahler hinten
    tube(vb, 0f, 0.855f, 0.47f, 0f, 0.805f, 0.54f, 0.008f, 0.008f, 4, DARK)                // Halter
    tube(vb, 0f, 0.80f, 0.535f, 0f, 0.80f, 0.583f, 0.026f, 0.032f, 8, DARK, true)          // Scheinwerfer
    with(Gl.MAT_LAMP) { tube(vb, 0f, 0.80f, 0.578f, 0f, 0.80f, 0.589f, 0.027f, 0.027f, 8, LAMP_W, true) }
    // Rücklicht an der Sattelstütze (Stütze bei y 0,78: z ≈ −0,163), unterhalb des Gesäßes
    box(vb, 0f, 0.785f, -0.19f, 0.045f, 0.07f, 0.03f, -0.3f, DARK)
    with(Gl.MAT_LAMP) { box(vb, 0f, 0.785f, -0.207f, 0.036f, 0.058f, 0.006f, -0.3f, LAMP_R) }
    with(Gl.MAT_REFLECT) { box(vb, 0f, 0.58f, -0.27f, 0.06f, 0.05f, 0.008f, -0.4f, REFL_R) }    // Rückstrahler an den Sitzstreben
    return vb
}

/** Ein Laufrad um den Ursprung, Achse = x: Reifen, Hochprofilfelge, Nabe, dünne Speichen. */
fun Models.wheel(): VB {
    val vb = VB(4096)
    val rim = floatArrayOf(0.16f, 0.16f, 0.18f); val logo = floatArrayOf(0.9f, 0.9f, 0.9f); val strip = floatArrayOf(0.72f, 0.72f, 0.70f)
    // Querschnitt: Felgenflanke – Reflexstreifen – Reifen – Reflexstreifen – Felgenflanke
    val prof = floatArrayOf(0f, 0.268f, 0.0125f, 0.308f, 0.0125f, 0.316f, 0.014f, 0.328f, 0.007f, WHEEL_R,
        -0.007f, WHEEL_R, -0.014f, 0.328f, -0.0125f, 0.316f, -0.0125f, 0.308f)
    lathe(vb, prof, 36, 0f, 0f) { j, k ->
        mat = if (j == 1 || j == 7) Gl.MAT_REFLECT else Gl.MAT_PLAIN
        when (j) {
            0, 8 -> if (k % 18 < 4) logo else rim      // Felgen-Logo, macht Drehung sichtbar
            1, 7 -> strip
            else -> DARK
        }
    }
    mat = Gl.MAT_PLAIN
    val p = Path(8)                                     // Nabe mit Flanschen
    loft(vb, p.add(-0.055f, 0f, 0f, 0.008f, 0.008f, METAL).add(-0.035f, 0f, 0f, 0.012f, 0.012f, METAL)
        .add(-0.03f, 0f, 0f, 0.024f, 0.024f, METAL).add(-0.024f, 0f, 0f, 0.012f, 0.012f, METAL)
        .add(0.024f, 0f, 0f, 0.012f, 0.012f, METAL).add(0.03f, 0f, 0f, 0.024f, 0.024f, METAL)
        .add(0.035f, 0f, 0f, 0.012f, 0.012f, METAL).add(0.055f, 0f, 0f, 0.008f, 0.008f, METAL), 8, true, true)
    val t = tab(16)
    for (k in 0 until 16) {
        val c = t[2 * k]; val s = t[2 * k + 1]; val x = if (k % 2 == 0) 0.028f else -0.028f
        tube(vb, x, c * 0.02f, s * 0.02f, 0f, c * 0.272f, s * 0.272f, 0.0025f, 0.002f, 3, METAL)
    }
    with(Gl.MAT_REFLECT) {                              // Speichenreflektoren
        box(vb, 0f, 0.19f, 0f, 0.014f, 0.07f, 0.03f, 0f, REFL_Y)
        box(vb, 0f, -0.19f, 0f, 0.014f, 0.07f, 0.03f, 0f, REFL_Y)
    }
    return vb
}
