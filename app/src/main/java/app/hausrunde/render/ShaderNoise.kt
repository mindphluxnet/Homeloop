package app.hausrunde.render

internal const val NOISE = """
float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
// Wertrauschen, periodisch mit per (in Rauschkoordinaten)
float pnoise(vec2 p, float per) {
    vec2 i = floor(p); vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    vec2 i0 = mod(i, per); vec2 i1 = mod(i + 1.0, per);
    float a = hash(i0), b = hash(vec2(i1.x, i0.y)), c = hash(vec2(i0.x, i1.y)), d = hash(i1);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}
// Wellen auf dem Wasser (Höhe in Rauscheinheiten), drei Lagen, wandern mit der Zeit; Perioden passend zu PERIOD
float wave(vec2 p, float t, float k2) {
    return pnoise(p * 0.45 + vec2(t * 0.35, t * 0.22), 864.0) * 0.6
         + pnoise(p * 1.3 + vec2(-t * 0.30, t * 0.45), 2496.0) * 0.3
         + pnoise(p * 3.7 + vec2(t * 0.60, -t * 0.50), 7104.0) * 0.12 * k2;
}
"""
