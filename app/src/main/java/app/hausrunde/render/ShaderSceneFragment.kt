package app.hausrunde.render

import app.hausrunde.render.WorldRenderer.Companion.STREET_N


internal const val FS = """#version 300 es
precision highp float;
in vec3 vCol;
in vec3 vNor;
in vec3 vPos;
in vec2 vTex;
in float vMat;
in float vMask;
in vec4 vWall;
uniform vec3 uCam;
uniform vec3 uFog;
uniform vec3 uSun;
uniform vec3 uSunCol;
uniform vec3 uAmbSky;
uniform vec3 uAmbGnd;
uniform vec3 uZen;
uniform float uNight;
uniform vec3 uLampPos;
uniform vec3 uLampDir;
uniform vec3 uRearPos;
uniform float uLamp;
uniform vec4 uStreet[$STREET_N]; // nächste Straßenlaternen, nach Abstand; w = 0 beendet die Liste
uniform float uCloud;
uniform float uClock;
#ifdef TALL
uniform int uWire;      // 1 = Leiterseile
#endif
uniform float uSway;   // Wind (Wellen auf dem Wasser)
uniform vec4 uSig;      // Ampel vor dem Fahrer: x, z, Zustand (0 grün, 1 rot, 2 rot-gelb), aktiv
out vec4 o;
$NOISE
// Acker aus OSM: Grundfarbe aus dem Vertex, Fahrspuren je Feld in fester Richtung (aus der Farbe)
vec3 rows(vec3 c, vec2 t, float dist, float w) {
    float dir = fract(dot(c, vec3(31.0, 17.0, 23.0))) > 0.5 ? t.x : t.y;
    float fade = 1.0 - smoothstep(25.0, 140.0, dist);
    return c * (1.0 - w * fade * 0.1 * (0.5 + 0.5 * sin(dir * 3.3)));
}
vec3 field(vec2 t, float dist) {
    vec2 q = t / vec2(96.0, 64.0);
    vec2 cell = floor(q);
    vec2 f = fract(q);
    float h = hash(mod(cell, vec2(20.0, 30.0)) + 7.0);
    vec3 c;
    if (h < 0.40) c = vec3(0.34, 0.53, 0.21);       // Wiese
    else if (h < 0.55) c = vec3(0.47, 0.60, 0.24);  // junges Getreide
    else if (h < 0.70) c = vec3(0.78, 0.69, 0.38);  // Stoppelfeld
    else if (h < 0.85) c = vec3(0.44, 0.34, 0.24);  // gepflügt
    else c = vec3(0.29, 0.47, 0.19);                // Weide dunkel
    // Fahrspuren / Reihen, mit Entfernung ausblenden
    float rows = (h > 0.55 && h < 0.85) ? 1.0 : 0.35;
    float dir = h > 0.7 ? t.x : t.y;
    float fade = 1.0 - smoothstep(25.0, 140.0, dist);
    c *= 1.0 - rows * fade * 0.1 * (0.5 + 0.5 * sin(dir * 3.3));
    // Feldrand (Hecke/Grasstreifen)
    float edge = min(min(f.x, 1.0 - f.x) * 96.0, min(f.y, 1.0 - f.y) * 64.0);
    c = mix(vec3(0.20, 0.36, 0.14), c, smoothstep(0.8, 2.5, edge));
    return c;
}
// Rechteck um 0 mit halber Größe hs, kantengeglättet über aa (Meter je Pixel)
float box2(vec2 p, vec2 hs, vec2 aa) {
    vec2 e = 1.0 - smoothstep(-aa, aa, abs(p) - hs);
    return e.x * e.y;
}
// Bretter senkrecht (Scheune): Fugen und Helligkeit je Brett
vec3 planks(vec3 c, float u, float aa) {
    float b = floor(u / 0.22);
    float f = fract(u / 0.22);
    float k = 1.0 - smoothstep(0.03, 0.09, aa);
    float joint = 1.0 - smoothstep(0.0, 0.12, min(f, 1.0 - f));
    return c * mix(1.0, (0.88 + 0.2 * hash(vec2(b, 3.0))) * (1.0 - 0.45 * joint), k);
}
// Fassaden aus den Codes von World.house: Fenster, Türen, Sockel, Wellblech, Bretter, Ziegel.
// glass: Anteil Glas (für Spiegelung nach der Beleuchtung)
vec3 facade(vec3 col, vec4 w, vec2 wd, out float glass, out float glow) {
    glass = 0.0; glow = 0.0;
    float code = w.w; float kind = mod(code, 8.0); if (kind < 0.5) return col;
    float floors = mod(floor(code / 8.0), 32.0);
    bool flag = mod(floor(code / 256.0), 2.0) > 0.5; bool darkF = mod(floor(code / 512.0), 2.0) > 0.5;
    float style = mod(floor(code / 1024.0), 8.0); float accI = floor(code / 8192.0);
    vec3 frameC = darkF ? vec3(0.22, 0.22, 0.24) : vec3(0.93, 0.93, 0.91);
    vec2 p = w.xy; float len = w.z;
    vec2 aa = max(wd, vec2(0.003)); float px = max(aa.x, aa.y);
    float detail = 1.0 - smoothstep(0.15, 0.4, px); // Fenster werden kleiner als ein Pixel → Mittelwert
    vec3 c = col; vec3 glassC = vec3(0.07, 0.09, 0.12);
    float frame = 0.0; float cov = 0.0;
    // Roter Klinker (an der Wandfarbe erkannt): Läuferverband mit hellen Fugen, nur aus der Nähe
    bool red = col.r > col.g * 1.35;
    if (red && (kind < 1.5 || (kind > 2.5 && kind < 3.5) || (kind > 5.5 && kind < 6.5))) {
        float kb = 1.0 - smoothstep(0.02, 0.07, px); float row = floor(p.y / 0.085);
        float tu = p.x / 0.26 + row * 0.5; vec2 bf = fract(vec2(tu, p.y / 0.085));
        float mortar = 1.0 - smoothstep(0.0, 0.14, min(bf.y, 1.0 - bf.y)) * smoothstep(0.0, 0.05, min(bf.x, 1.0 - bf.x));
        c = mix(col * (1.0 + 0.09 * kb * sin(floor(tu) * 7.3 + row * 3.1)), vec3(0.60, 0.57, 0.52), 0.45 * kb * mortar);
    }
    if (kind < 1.5 || (kind > 5.5 && kind < 6.5)) {
        // Wohnhaus: Achsen ~3 m, Fenster je Geschoss (2,8 m), Tür in der Mitte der Vorderseite
        float n = max(1.0, floor(len / 3.0 + 0.5)); float bw = len / n;
        float bi = floor(p.x / bw); float bu = p.x - (bi + 0.5) * bw;
        float fi = floor(p.y / 2.8); float fv = p.y - fi * 2.8; float avg = 1.0;
        // Variante je Haus aus der Wandfarbe: Fensterformat (hoch, normal, breit), Klappläden, Türfarbe
        float hv = fract(dot(col, vec3(37.0, 57.0, 91.0)) + 0.013); float hv2 = fract(hv * 7.13);
        vec2 ws = hv2 < 0.3 ? vec2(0.42, 0.70) : hv2 < 0.72 ? vec2(0.55, 0.61) : vec2(0.76, 0.58);
        if (kind < 1.5) {
            bool doorBay = flag && bi == floor(n * 0.5); float wOn = (doorBay && fi < 0.5) ? 0.0 : 1.0;
            c = mix(c, c * 0.55 + vec3(0.1), 1.0 - smoothstep(0.42 - aa.y, 0.42 + aa.y, p.y)); // Sockel
            if (fi >= 0.0 && fi < floors) {
                vec2 q = vec2(bu, fv - 1.6); frame = box2(q, ws + 0.09, aa) * wOn;
                float bar = ws.x < 0.5 ? box2(vec2(0.0, q.y - 0.28), vec2(9.0, 0.03), aa) : box2(vec2(bu, 0.0), vec2(0.035, 9.0), aa); // Kämpfer oder Pfosten
                cov = box2(q, ws, aa) * (1.0 - bar) * wOn;
                c = mix(c, vec3(0.82, 0.81, 0.78), wOn * box2(vec2(bu, q.y + ws.y + 0.13), vec2(ws.x + 0.17, 0.045), aa)); // Fensterbank
                float sh = step(hv, 0.2) * step(ws.x, 0.6) * step(2.7, bw) * wOn * box2(vec2(abs(bu) - ws.x - 0.27, q.y), vec2(0.17, ws.y + 0.06), aa);
                c = mix(c, hv < 0.1 ? vec3(0.17, 0.29, 0.22) : vec3(0.40, 0.18, 0.14), sh); // Klappläden
                float wh = hash(vec2(bi, fi) + floor(len * 7.0));
                glassC = mix(glassC, vec3(0.55, 0.52, 0.47), step(0.75, wh) * 0.6); // manche Fenster mit hellem Vorhang
                float r = 0.25 + wh * 2.5; // Rollladen in Rahmenfarbe, an etwa jedem fünften Fenster teilweise herunter
                cov *= 1.0 - step(wh, 0.22) * box2(vec2(bu, q.y - ws.y * (1.0 - r)), vec2(ws.x, ws.y * r), aa);
                glow = cov * step(0.62, hash(vec2(bi * 1.7, fi + 5.0) + floor(len * 3.0))); avg = 0.82; // abends Licht
            }
            if (doorBay) {
                c = mix(c, vec3(0.62, 0.61, 0.58), box2(vec2(bu, p.y - 0.02), vec2(0.85, 0.15), aa)); // Stufe
                c = mix(c, frameC, box2(vec2(bu, p.y - 1.08), vec2(0.62, 1.12), aa));
                vec3 doorC = darkF ? vec3(0.20, 0.21, 0.23) : hv < 0.4 ? vec3(0.36, 0.23, 0.14) : hv < 0.6 ? vec3(0.16, 0.27, 0.22) : hv < 0.8 ? vec3(0.84, 0.84, 0.81) : vec3(0.25, 0.33, 0.42);
                c = mix(c, doorC, box2(vec2(bu, p.y - 1.08), vec2(0.52, 1.05), aa));
                c = mix(c, vec3(0.10, 0.12, 0.15), box2(vec2(bu, p.y - 1.55), vec2(0.20, 0.36), aa)); // Lichtausschnitt
            }
        } else if (flag) {
            // Giebel: Fenster mittig über der Traufe
            vec2 q = vec2(p.x - len * 0.5, p.y - 1.1); frame = box2(q, vec2(0.5, 0.56), aa);
            cov = box2(q, vec2(0.42, 0.48), aa) * (1.0 - box2(vec2(q.x, 0.0), vec2(0.03, 9.0), aa));
        }
        c = mix(c, frameC, frame);
        c = mix(c, glassC, cov);
        glass = cov * detail;
        glow *= detail;
        return mix(col * avg, c, detail);
    }
    if (kind < 2.5) {
        // Hallen (style): 0 Wellblech + Fensterband, 1 Sandwichpaneele + Firmenband, 2 Trapezblech + Sockel +
        // Lichtschlitze, 3 Laden mit Glasfront, 4 Laderampe mit Toren. Traufe ungefähr aus der Geschosszahl.
        float k = 1.0 - smoothstep(0.03, 0.08, aa.x);
        float ky = 1.0 - smoothstep(0.03, 0.08, aa.y);
        float eave = floors * 2.8 + 1.9;
        vec3 acc = accI < 0.5 ? vec3(0.12, 0.30, 0.62) : accI < 1.5 ? vec3(0.70, 0.13, 0.10) :
                   accI < 2.5 ? vec3(0.10, 0.45, 0.26) : vec3(0.88, 0.52, 0.08);
        bool gateOk = true;
        if (style < 0.5) {
            c *= 1.0 - 0.12 * k * (0.5 + 0.5 * sin(p.x * 6.2832 / 0.3));
            c = mix(c, vec3(0.50, 0.50, 0.50), 1.0 - smoothstep(0.5 - aa.y, 0.5 + aa.y, p.y));
            if (floors >= 2.0) {
                float band = box2(vec2(0.0, p.y - 3.7), vec2(1e4, 0.5), aa);
                float mull = box2(vec2(fract(p.x / 1.5) - 0.5, 0.0), vec2(0.47, 9.0), aa / 1.5);
                c = mix(c, vec3(0.35, 0.37, 0.40), band);
                cov = band * mull;
            }
        } else if (style < 1.5) {
            // waagrechte Paneelfugen je 1 m, senkrechte Stöße je 6 m, Farbband unter der Traufe
            float fj = fract(p.y); float fs = fract(p.x / 6.0);
            c *= 1.0 - 0.16 * ky * (1.0 - smoothstep(0.0, 0.03, min(fj, 1.0 - fj)));
            c *= 1.0 - 0.10 * k * (1.0 - smoothstep(0.0, 0.006, min(fs, 1.0 - fs)));
            c = mix(c, acc, box2(vec2(0.0, p.y - (eave - 1.1)), vec2(1e4, 0.45), aa));
            c = mix(c, vec3(0.45, 0.46, 0.47), 1.0 - smoothstep(0.3 - aa.y, 0.3 + aa.y, p.y));
            if (floors >= 2.0) {
                // einzelne Fenster in Bürohöhe
                vec2 q = vec2(mod(p.x, 4.0) - 2.0, p.y - 3.4);
                float f = box2(q, vec2(0.9, 0.55), aa);
                c = mix(c, vec3(0.30, 0.31, 0.33), box2(q, vec2(0.98, 0.62), aa) - f);
                cov = f;
            }
        } else if (style < 2.5) {
            // Trapezblech senkrecht (1 m), Betonsockel 1,2 m, schmale hohe Lichtschlitze alle 6 m
            float f = fract(p.x);
            c *= 1.0 - 0.17 * k * smoothstep(0.55, 0.6, f) * (1.0 - smoothstep(0.9, 0.95, f));
            c = mix(c, vec3(0.63, 0.62, 0.59), 1.0 - smoothstep(1.2 - aa.y, 1.2 + aa.y, p.y));
            if (floors >= 2.0) {
                vec2 q = vec2(mod(p.x, 6.0) - 3.0, p.y - (1.2 + (eave - 1.2) * 0.5));
                float sl = box2(q, vec2(0.45, max(0.8, (eave - 2.8) * 0.5)), aa);
                c = mix(c, vec3(0.30, 0.31, 0.33), box2(q, vec2(0.52, max(0.87, (eave - 2.8) * 0.5 + 0.07)), aa) - sl);
                cov = sl;
            }
        } else if (style < 3.5) {
            // Laden: Glasfront 0,3–3,4 m mit Pfosten je 1,8 m (höchstens 40 m mittig), Farbband darüber, Eingang
            float gb = box2(vec2(p.x - len * 0.5, p.y - 1.85), vec2(min(len * 0.5 - 1.5, 20.0), 1.55), aa);
            float mull = box2(vec2(fract(p.x / 1.8) - 0.5, 0.0), vec2(0.45, 9.0), aa / 1.8);
            c = mix(c, vec3(0.28, 0.29, 0.31), gb);
            cov = gb * mull;
            glassC = vec3(0.16, 0.19, 0.22);
            glow = cov * 0.7; // Ladenbeleuchtung
            c = mix(c, acc, box2(vec2(0.0, p.y - 4.05), vec2(1e4, 0.5), aa));
            gateOk = false;
            if (flag) {
                vec2 q = vec2(p.x - len * 0.5, p.y - 1.25);
                c = mix(c, vec3(0.22, 0.23, 0.25), box2(q, vec2(1.6, 1.3), aa) - box2(q, vec2(1.5, 1.22), aa));
            }
        } else {
            // Laderampe: Betonsockel 1,2 m, Gruppe von höchstens 9 Toren (je 4,5 m) mittig, dunkle Torabdichtung
            c *= 1.0 - 0.10 * k * (0.5 + 0.5 * sin(p.x * 6.2832 / 0.3));
            c = mix(c, vec3(0.60, 0.59, 0.56), 1.0 - smoothstep(1.2 - aa.y, 1.2 + aa.y, p.y));
            float u = p.x - len * 0.5;
            float inside = step(abs(u), min(len * 0.5 - 4.0, 20.25));
            vec2 q = vec2(mod(u + 2.25, 4.5) - 2.25, p.y - 2.7);
            float gate = box2(q, vec2(1.45, 1.45), aa) * inside;
            float seal = (box2(q, vec2(1.75, 1.65), aa) * inside) - gate;
            c = mix(c, vec3(0.13, 0.13, 0.14), seal);
            c = mix(c, vec3(0.62, 0.63, 0.65) * (1.0 - 0.15 * k * step(0.85, fract(p.y / 0.25))), gate);
            c = mix(c, acc, box2(vec2(0.0, p.y - 4.6), vec2(1e4, 0.18), aa));
            gateOk = false;
        }
        c = mix(c, glassC, cov);
        if (flag && gateOk) {
            vec2 q = vec2(p.x - len * 0.5, p.y - 2.1);
            float gate = box2(q, vec2(2.3, 2.1), aa);
            c = mix(c, vec3(0.56, 0.57, 0.59) * (1.0 - 0.15 * k * step(0.85, fract(p.y / 0.25))), gate);
            c = mix(c, vec3(0.30, 0.30, 0.32), box2(q, vec2(2.45, 2.2), aa) - gate);
        }
        glass = cov * detail;
        glow *= detail;
        return mix(col * 0.95, c, detail);
    }
    if (kind < 3.5 || kind > 6.5) {
        // Hof: roter Klinker gemauert, heller Putz als Fachwerk, sonst Bretter; Giebel immer verbrettert, unten Mauer
        bool light = col.g > 0.6; vec3 b0 = (kind > 6.5 && (red || light)) ? vec3(0.34, 0.26, 0.20) : col;
        if (kind > 6.5 || !(red || light)) c = planks(b0, p.x, aa.x);
        if (kind < 3.5) {
            float m = len / max(1.0, floor(len / 1.3 + 0.5)); // Fachwerk: Ständer etwa alle 1,3 m, Riegel alle 1,4 m
            float dt = min((0.5 - abs(fract(p.x / m) - 0.5)) * m, (0.5 - abs(fract(p.y / 1.4) - 0.5)) * 1.4);
            c = mix(c, vec3(0.21, 0.16, 0.12), light ? 1.0 - smoothstep(0.08 - px, 0.08 + px, dt) : 0.0);
            c = mix(c, vec3(0.58, 0.55, 0.50), 1.0 - smoothstep(0.9 - aa.y, 0.9 + aa.y, p.y));
            if (flag) {
                vec2 q = vec2(p.x - len * 0.5, p.y - 1.8); float gate = box2(q, vec2(1.8, 1.8), aa);
                c = mix(c, vec3(0.30, 0.22, 0.16), box2(q, vec2(1.95, 1.9), aa) - gate);
                vec3 g = planks(light ? vec3(0.34, 0.26, 0.20) : col * 0.75, p.x, aa.x);
                float x1 = abs(q.x - q.y) / 1.414; float x2 = abs(q.x + q.y) / 1.414; // Andreaskreuz
                g = mix(g, g * 0.65, (1.0 - smoothstep(0.08 - px, 0.08 + px, min(x1, x2))) * (1.0 - smoothstep(0.04, 0.1, px)));
                c = mix(c, g, gate);
            }
        }
        return mix(b0 * 0.92, c, detail);
    }
    if (kind < 4.5) {
        // Dachziegel: Reihen 0,32 m mit Schattenkante, versetzte Fugen, Farbe je Ziegel
        float k = 1.0 - smoothstep(0.03, 0.1, px);
        float row = floor(p.y / 0.32);
        float fr = fract(p.y / 0.32);
        float tu = p.x / 0.24 + row * 0.5;
        float ft = fract(tu);
        float t = 0.9 + 0.2 * hash(vec2(floor(tu), row));
        float edge = 0.72 + 0.28 * smoothstep(0.0, 0.35, fr);
        float joint = 1.0 - 0.25 * (1.0 - smoothstep(0.0, 0.06, min(ft, 1.0 - ft)));
        c *= mix(0.95, t * edge * joint, k);
        // Dachrinne: untere Kante dunkler
        c *= 1.0 - 0.35 * (1.0 - smoothstep(0.08 - aa.y, 0.08 + aa.y, p.y));
        return c;
    }
    // Flachdach: Kies
    return c * (0.88 + 0.2 * pnoise(p * 1.5, 4096.0));
}

void main() {
    vec3 n = normalize(vNor);
    vec3 toCam = uCam - vPos;
    float dist = length(toCam);
    bool leaf = vMat > 0.7 && vMat < 0.9;
    bool lamp = vMat > 0.45 && vMat < 0.55;
    bool refl = vMat > 0.55 && vMat < 0.7;
    bool slamp = vMat > 0.4 && vMat < 0.45;
    bool water = vMat > 0.08 && vMat < 0.16;
    if (!leaf && dot(n, toCam) < 0.0) n = -n;
    vec3 col = vCol;
    float near = 1.0 - smoothstep(40.0, 350.0, dist);
    float glass = 0.0; float glow = 0.0;
    vec2 wd = fwidth(vWall.xy); // außerhalb der Verzweigung (Ableitungen nur in einheitlichem Ablauf definiert)
    if (water && vMask < 0.0) discard; // jenseits der Uferlinie
    if (vWall.w > 0.5) {
        col = facade(col, vWall, wd, glass, glow);
    } else if (leaf) {
        // Laub: Blattbüschel aus Rauschen (Höhe schräg eingemischt), in der Ferne glatt
        vec2 q = vTex + vec2(vPos.y * 0.7, -vPos.y * 0.6);
        float lf = pnoise(q * 2.5, 4800.0);
        float lf2 = pnoise(q * 0.6 + 3.1, 1152.0);
        float k = 1.0 - smoothstep(30.0, 260.0, dist);
        col *= mix(1.0, 0.7 + 0.55 * lf * (0.55 + 0.45 * lf2), k);
    } else if (water) {
        // Farbe des Wasserkörpers; Licht und Spiegelung unten
        col = mix(vec3(0.20, 0.22, 0.16), vec3(0.07, 0.12, 0.13), smoothstep(0.0, 0.3, vMask));
    } else if (vMat < 0.1) {
        // Gelände: Felder und feine Struktur
        if (vMask > 0.01) col = mix(col, field(vTex, dist), vMask);
        else if (vMask < -0.01) col = rows(col, vTex, dist, -vMask);
        float big = pnoise(vTex * 0.125, 240.0);
        float mid = pnoise(vTex * 1.0, 1920.0);
        float fine = pnoise(vTex * 4.0, 7680.0);
        col *= 0.86 + 0.22 * big + near * (0.16 * mid + 0.12 * fine - 0.14);
    } else if (vMat < 0.4) {
        // Asphalt: Körnung und Flecken
        float g = pnoise(vTex * 3.0, 5760.0);
        float p = pnoise(vTex * 0.5, 960.0);
        col *= 0.88 + near * 0.22 * g + 0.12 * p;
    }
    float sun = leaf ? max(dot(n, uSun) * 0.7 + 0.3, 0.0) : max(dot(n, uSun), 0.0);
    vec3 amb = mix(uAmbGnd, uAmbSky, n.y * 0.5 + 0.5);
    // bei Bewölkung weniger direkte Sonne, mehr gleichmäßiges Licht
    float direct = 1.0 - 0.65 * smoothstep(0.3, 1.0, uCloud);
    vec3 lit = col * (amb * (0.95 + 0.25 * (1.0 - direct)) + uSunCol * sun * 0.78 * direct);
    // Dunst: zur Sonne hin wärmer
    vec3 v = -toCam / max(dist, 0.001);
    if (leaf) {
        // Gegenlicht scheint durchs Laub
        lit += col * uSunCol * vec3(0.8, 1.06, 0.55) * pow(max(dot(v, uSun), 0.0), 3.0) * 0.55 * direct;
    }
    if (glass > 0.0) {
        // Fenster spiegeln den Himmel, flach gesehen stärker; Sonnenglanz
        vec3 r = reflect(v, n);
        vec3 skyc = mix(uFog, uZen, sqrt(clamp(r.y, 0.0, 1.0)));
        float fres = 0.25 + 0.6 * pow(1.0 - abs(dot(n, v)), 3.0);
        lit = mix(lit, skyc * 0.85, glass * fres);
        lit += uSunCol * pow(max(dot(r, uSun), 0.0), 80.0) * glass * direct * 1.5;
    }
    if (water) {
        // Wasser: Wellennormale (in der Ferne glatt → spiegelnd), Himmel per Fresnel, Sonnenglitzern
        float k = 1.0 - smoothstep(40.0, 500.0, dist);
        float k2 = 1.0 - smoothstep(20.0, 120.0, dist);
        float tw = uClock;
        float h0 = wave(vTex, tw, k2);
        vec2 g = vec2(wave(vTex + vec2(0.15, 0.0), tw, k2) - h0, wave(vTex + vec2(0.0, 0.15), tw, k2) - h0) / 0.15;
        g *= k * (0.10 + 0.06 * uSway);
        vec3 wn = normalize(vec3(-g.x, 1.0, -g.y));
        vec3 r = reflect(v, wn);
        r.y = abs(r.y);
        float cv = clamp(-dot(v, wn), 0.0, 1.0);
        float fres = 0.03 + 0.97 * pow(1.0 - cv, 5.0);
        vec3 skyc = mix(uFog, uZen, pow(r.y, 0.55));
        skyc = mix(skyc, uFog * 0.85 + 0.08, smoothstep(0.4, 1.0, uCloud) * 0.6);
        vec3 body = col * (uAmbSky * 1.1 + uSunCol * max(uSun.y, 0.0) * 0.5 * direct);
        lit = mix(body, skyc, min(fres * 0.95 + 0.08, 1.0));
        float sp = max(dot(r, uSun), 0.0);
        lit += uSunCol * (pow(sp, 250.0) * 2.5 + pow(sp, 24.0) * 0.12) * direct;
    }
    lit = mix(lit, vec3(1.0, 0.76, 0.42), glow * uNight);
    if (uLamp > 0.0) {
        // Scheinwerfer: Kegel mit Hell-Dunkel-Grenze knapp unter der Waagerechten (StVZO, blendet nicht)
        vec3 lv = vPos - uLampPos;
        float ld = max(length(lv), 0.01);
        vec3 l = lv / ld;
        float cone = smoothstep(0.90, 0.975, dot(l, uLampDir));
        float cut = 1.0 - smoothstep(-0.035, -0.012, lv.y / max(length(lv.xz), 0.1));
        float fall = 1.0 / (1.0 + ld * ld * 0.01);
        float lam = 0.35 + 0.65 * max(dot(n, -l), 0.0);
        lit += col * vec3(1.0, 0.96, 0.88) * cone * cut * fall * lam * uLamp * 2.4;
        // Rücklicht: roter Schimmer auf Straße und Rad dahinter
        vec3 rv = vPos - uRearPos;
        float rd = length(rv);
        lit += col * vec3(1.0, 0.06, 0.03) * uLamp * 0.5 / (1.0 + rd * rd * 2.0) * step(dot(rv, uLampDir), 0.0) * step(rv.y, 0.02);
    }
    if (uLamp > 0.0) {
        // Straßenlaternen: warmer Lichtfleck unter dem Kopf, nach ~15 m vorbei; nur was unter der Leuchte liegt
        for (int i = 0; i < $STREET_N; i++) {
            vec4 L = uStreet[i];
            if (L.w < 0.5) break;
            vec3 d = L.xyz - vPos;
            float r2 = max(dot(d, d), 0.01);
            float hd = length(d.xz);
            float lam = 0.35 + 0.65 * max(dot(n, d * inversesqrt(r2)), 0.0);
            float fall = 36.0 / (r2 + 36.0) * (1.0 - smoothstep(9.0, 18.0, hd)) * smoothstep(-0.1, 0.4, d.y);
            lit += col * vec3(1.0, 0.84, 0.60) * fall * lam * 2.4 * uLamp;
        }
    }
    if (refl) lit = max(lit, col * (0.15 + 0.85 * uLamp));
    if (lamp) lit = col * 1.15;
    if (slamp) lit = mix(lit, vec3(1.0, 0.92, 0.78) * 1.6, uLamp);
    if (vMat > 0.94 && vMat < 0.98) {
        // Ampelleuchte: Zustand der Ampel vor dem Fahrer, sonst eigener Umlauf je Kreuzung
        float st;
        if (uSig.w > 0.5 && distance(vPos.xz, uSig.xy) < 8.0) st = uSig.z;
        else {
            float t = fract(uClock / 70.0 + hash(floor(vPos.xz * 0.05)));
            st = t < 0.42 ? 1.0 : (t < 0.45 ? 2.0 : (t < 0.94 ? 0.0 : 3.0));
        }
        float li = vCol.g < 0.3 ? 0.0 : (vCol.r > 0.6 ? 1.0 : 2.0);
        bool on = (li < 0.5 && st > 0.5 && st < 2.5) || (li > 0.5 && li < 1.5 && st > 1.5) || (li > 1.5 && st < 0.5);
        lit = on ? col * 1.4 : col * 0.07;
    }
    float s = pow(max(dot(v, uSun), 0.0), 6.0);
    // tief stehende Sonne färbt den Dunst stärker
    float low = 1.0 + 1.5 * (1.0 - smoothstep(0.05, 0.4, uSun.y));
    vec3 fogc = min(uFog + uSunCol * s * 0.22 * low * direct, vec3(1.0));
    float f = 1.0 - exp(-pow(dist / 1100.0, 2.2));
    f = max(f, smoothstep(1350.0, 1700.0, dist));
#ifdef TALL
    // hohe Teile (siehe drawTall): Dunst als Durchsichtigkeit; Seile sind dünner als ein Pixel und aus einigen
    // hundert Metern nicht mehr zu erkennen
    float thin = uWire == 1 ? 0.5 * (1.0 - smoothstep(30.0, 250.0, dist)) : 1.0;
    o = vec4(lit, (1.0 - f) * thin);
#else
    o = vec4(mix(lit, fogc, f), 1.0);
#endif
}"""
