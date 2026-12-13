package app.hausrunde.render


internal const val SKY_VS = """#version 300 es
uniform mat4 uInv;
out vec4 vDir;
void main() {
    vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
    vDir = uInv * vec4(p, 1.0, 1.0);
    gl_Position = vec4(p, 1.0, 1.0);
}"""
internal const val SKY_FS = """#version 300 es
precision highp float;
in vec4 vDir;
uniform vec3 uSun;
uniform vec3 uHor;
uniform vec3 uZen;
uniform vec3 uSunCol;
uniform vec3 uCloudCol;
uniform vec3 uDisc;
uniform float uNight;
uniform float uTime;
uniform float uCloud;
uniform vec2 uOff;
out vec4 o;
$NOISE
float fbm(vec2 p) {
    float s = 0.0, a = 0.5;
    for (int i = 0; i < 4; i++) { s += a * pnoise(p, 4096.0); p = p * 2.03 + 17.0; a *= 0.5; }
    return s / 0.9375;
}
void main() {
    vec3 d = normalize(vDir.xyz / vDir.w);
    float y = max(d.y, 0.0);
    vec3 col = mix(uHor, uZen, pow(y, 0.55));
    float sd = max(dot(d, uDisc), 0.0);
    float over = smoothstep(0.4, 1.0, uCloud);
    col = mix(col, uCloudCol * vec3(0.72, 0.75, 0.80), over * 0.55);
    // Sonnenhof, bei tiefer Sonne breiter und kräftiger
    float low = 1.0 - smoothstep(0.0, 0.35, uDisc.y);
    col += uSunCol * vec3(1.0, 0.9, 0.72) * (pow(sd, 8.0 - 5.0 * low) * (0.18 + 0.3 * low) + pow(sd, 120.0) * 0.4) * (1.0 - over * 0.8);
    // Sterne (kleine Zellen auf der Himmelskugel), nur nachts und wo keine Wolken sind
    float stars = 0.0;
    if (uNight > 0.0 && d.y > 0.0) {
        vec3 q = floor(d * 900.0);
        float h = hash(q.xy + q.z * 1.731);
        stars = step(0.9965, h) * (0.4 + 0.6 * hash(q.yz + 3.1)) * smoothstep(0.0, 0.25, d.y) * uNight;
    }
    // Wolken auf einer Ebene über dem Fahrer
    if (d.y > 0.0) {
        vec2 uv = d.xz / (d.y + 0.06) * 1.6 - uOff;
        float n = fbm(uv);
        float lo = mix(0.64, 0.22, uCloud);
        float cov = smoothstep(lo, lo + 0.28, n);
        float shade = smoothstep(0.5, 0.95, fbm(uv * 1.7 + 3.0));
        vec3 cc = mix(vec3(1.0, 0.99, 0.97), vec3(0.74, 0.78, 0.85), shade * 0.7);
        cc = mix(cc, vec3(0.62, 0.65, 0.70) * (0.9 + 0.2 * shade), over * 0.7);
        cc = cc * uCloudCol + uSunCol * pow(sd, 6.0) * (0.25 + 0.35 * low);
        float a = cov * smoothstep(0.0, 0.18, d.y) * 0.92;
        col = mix(col, cc, a);
        stars *= 1.0 - a;
    }
    col += vec3(0.9, 0.93, 1.0) * stars;
    // Sonnenscheibe (wahre Position), beim Untergang orange
    vec3 discC = uSunCol / max(uSunCol.r, 0.05);
    col += discC * smoothstep(0.9993, 0.9997, sd) * (1.0 - over) * smoothstep(-0.01, 0.01, uDisc.y) * clamp(uSunCol.r * 3.0, 0.0, 1.0);
    o = vec4(col, 1.0);
}"""

internal const val SH_VS = """#version 300 es
layout(location=0) in vec3 aPos;
uniform mat4 uMVP;
out vec2 vL;
void main() { vL = aPos.xz; gl_Position = uMVP * vec4(aPos, 1.0); }"""
internal const val SH_FS = """#version 300 es
precision mediump float;
in vec2 vL;
out vec4 o;
void main() {
    float a = (1.0 - smoothstep(0.25, 1.0, length(vL))) * 0.38;
    o = vec4(0.0, 0.0, 0.0, a);
}"""
