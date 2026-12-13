package app.hausrunde.render


internal const val VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec4 aNor;
layout(location=2) in vec4 aCol;
layout(location=3) in vec4 aInst;
layout(location=4) in vec4 aWall;
uniform mat4 uVP;
uniform mat4 uModel;
// Bezugspunkt, wenn uModel/uVP relativ zu ihm rechnen (Fahrer: Genauigkeit weit vom Ursprung), sonst 0
uniform vec3 uRel;
uniform vec2 uOrigin;
uniform float uTime;
uniform float uSway;
uniform int uMode;      // 1 = Windrad (Instanz: Nabe, Rotorradius)
uniform float uSpin;    // Drehwinkel des Rotors
uniform float uPhase;   // 1 = je Anlage versetzt (Rotor), 0 = Gondel
uniform vec2 uYaw;      // Richtung, in die die Gondel schaut
out vec3 vCol;
out vec3 vNor;
out vec3 vPos;
out vec2 vTex;
out float vMat;
out float vMask;
out vec4 vWall;
float h1(vec2 p) { vec3 p3 = fract(vec3(p.xyx) * 0.1031); p3 += dot(p3, p3.yzx + 33.33); return fract((p3.x + p3.y) * p3.z); }
void main() {
    vec3 lp = aPos * aInst.w;
    vec3 nor = aNor.xyz;
    vec3 c = aCol.rgb;
    if (uMode == 1) {
        float a = uSpin + h1(mod(aInst.xz, 997.0)) * 6.2832 * uPhase;
        float ca = cos(a), sa = sin(a);
        vec3 q = aPos;
        q.xy = vec2(ca * q.x - sa * q.y, sa * q.x + ca * q.y);
        nor.xy = vec2(ca * nor.x - sa * nor.y, sa * nor.x + ca * nor.y);
        q *= aInst.w;
        q.xz = vec2(q.x * uYaw.y + q.z * uYaw.x, -q.x * uYaw.x + q.z * uYaw.y);
        nor.xz = vec2(nor.x * uYaw.y + nor.z * uYaw.x, -nor.x * uYaw.x + nor.z * uYaw.y);
        lp = q;
    } else if (aInst.w != 1.0) {
        // Baum: Farbe, Drehung und Wuchs je Instanz, leichtes Wiegen im Wind
        float h = h1(mod(aInst.xz, 997.0));
        float h2 = h1(mod(aInst.zx, 991.0));
        c *= 0.78 + 0.44 * h;
        c.r *= 0.9 + 0.25 * h2;
        float a = h * 6.2832;
        mat2 rot = mat2(cos(a), sin(a), -sin(a), cos(a));
        vec3 q = aPos;
        q.xz = rot * q.xz * (0.82 + 0.4 * h2);
        nor.xz = rot * nor.xz;
        lp = q * aInst.w;
        float sway = sin(uTime * 1.3 + aInst.x * 0.05 + aInst.z * 0.07) * 0.025 * uSway * aPos.y * aPos.y;
        lp.x += sway * aInst.w; lp.z += sway * 0.6 * aInst.w;
    }
    vec3 p = (uModel * vec4(lp + aInst.xyz, 1.0)).xyz;
    vNor = mat3(uModel) * nor;
    vWall = vec4(aWall.xyz / 64.0, aWall.w);
    vCol = c;
    vPos = p + uRel;
    vTex = vPos.xz - uOrigin;
    vMat = aCol.a;
    vMask = aNor.w;
    gl_Position = uVP * vec4(p, 1.0);
}"""
