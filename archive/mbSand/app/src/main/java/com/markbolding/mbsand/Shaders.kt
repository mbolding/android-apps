package com.markbolding.mbsand

// GLSL ES 3.10 shaders for the MLS-MPM simulation and the drawing.
//
// Particle layout, four vec4s (64 bytes) each:
//   P[4p+0] = (x, y, vx, vy)            position and velocity, in box units (box width = 1, y down)
//   P[4p+1] = C row-major (c00 c01 c10 c11)   the APIC affine velocity field
//   P[4p+2] = F row-major (f00 f01 f10 f11)   deformation gradient (sand)
//   P[4p+3] = (J, material, shade, 0)   volume ratio (liquids), 0 dead / 1 sand / 2 water / 3 mercury
//
// The grid accumulates mass and momentum with integer atomics (GLES has no float atomics),
// in fixed point with SCALE.

private const val HEADER = """#version 310 es
precision highp float;
precision highp int;
layout(local_size_x = 128) in;
layout(std430, binding = 0) buffer Parts { vec4 P[]; };
layout(std430, binding = 1) buffer Grid { int G[]; };
layout(std430, binding = 2) buffer GridV { vec4 GV[]; };
layout(std430, binding = 3) buffer Solid { int SOL[]; };
layout(std430, binding = 4) buffer Counts { int CNT[]; };
uniform int uN;
uniform int uGW;
uniform int uGH;
uniform float uDt;
uniform float uDx;
uniform float uInvDx;
const float SCALE = 1048576.0;

mat2 rowMajor(vec4 r) { return mat2(r.x, r.z, r.y, r.w); }
vec4 toRows(mat2 m) { return vec4(m[0][0], m[1][0], m[0][1], m[1][1]); }
mat2 rot(float a) { float c = cos(a), s = sin(a); return mat2(c, s, -s, c); }

// Closed-form 2 x 2 SVD: F = U diag(sig) Vt, U and Vt rotations.
void svd2(mat2 F, out mat2 U, out vec2 sig, out mat2 Vt) {
    float a = F[0][0], b = F[1][0], c = F[0][1], d = F[1][1];
    float E = 0.5 * (a + d), Fh = 0.5 * (a - d), Gg = 0.5 * (c + b), H = 0.5 * (c - b);
    float Q = sqrt(E * E + H * H), R = sqrt(Fh * Fh + Gg * Gg);
    sig = vec2(Q + R, Q - R);
    float a1 = R > 1e-8 ? atan(Gg, Fh) : 0.0;
    float a2 = Q > 1e-8 ? atan(H, E) : 0.0;
    U = rot(0.5 * (a2 + a1));
    Vt = rot(0.5 * (a2 - a1));
}
"""

const val P2G_SHADER = HEADER + """
uniform float uKw;      // water stiffness
uniform float uKm;      // mercury stiffness
uniform float uRhoM;    // mercury density (water is 1)
uniform float uRhoS;    // sand density
uniform float uMu;      // sand shear modulus
uniform float uLam;     // sand Lame lambda
void main() {
    uint p = gl_GlobalInvocationID.x;
    if (int(p) >= uN) return;
    vec4 a = P[4u * p];
    vec4 e = P[4u * p + 3u];
    int mat = int(e.y + 0.5);
    if (mat == 0) return;
    mat2 C = rowMajor(P[4u * p + 1u]);
    float rho;
    mat2 tau;
    if (mat == 1) {
        rho = uRhoS;
        mat2 U; vec2 sig; mat2 Vt;
        svd2(rowMajor(P[4u * p + 2u]), U, sig, Vt);
        vec2 ls = log(max(sig, vec2(1e-3)));
        vec2 d = 2.0 * uMu * ls + uLam * (ls.x + ls.y);
        tau = U * mat2(d.x, 0.0, 0.0, d.y) * transpose(U);
    } else if (mat == 2) {
        rho = 1.0;
        tau = mat2(uKw * (e.x - 1.0));
    } else {
        rho = uRhoM;
        tau = mat2(uKm * (e.x - 1.0));
    }
    mat2 affine = (-uDt * 4.0 * uInvDx * uInvDx) * tau + rho * C;
    vec2 xg = a.xy * uInvDx;
    ivec2 base = ivec2(xg - 0.5);
    vec2 fx = xg - vec2(base);
    vec2 W[3];
    W[0] = 0.5 * (1.5 - fx) * (1.5 - fx);
    W[1] = 0.75 - (fx - 1.0) * (fx - 1.0);
    W[2] = 0.5 * (fx - 0.5) * (fx - 0.5);
    for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
        vec2 off = vec2(float(i), float(j));
        float w = W[i].x * W[j].y;
        vec2 dpos = (off - fx) * uDx;
        vec2 mom = w * (rho * a.zw + affine * dpos);
        int node = (base.y + j) * uGW + base.x + i;
        atomicAdd(G[8 * node], int(round(mom.x * SCALE)));
        atomicAdd(G[8 * node + 1], int(round(mom.y * SCALE)));
        atomicAdd(G[8 * node + 2], int(round(w * rho * SCALE)));
        if (mat == 1) atomicAdd(G[8 * node + 3], int(round(w * rho * SCALE)));
        else if (mat == 3) atomicAdd(G[8 * node + 4], int(round(w * rho * SCALE)));
    }
}
"""

const val GRID_SHADER = HEADER + """
uniform vec2 uGrav;
uniform vec4 uFing[5];   // finger centre and velocity, box units
uniform int uNF;
uniform float uFR[5];    // finger radii
uniform float uVMax;
uniform float uTable;    // gravity into the glass: friction with it when the phone lies flat
void main() {
    int idx = int(gl_GlobalInvocationID.x);
    if (idx >= uGW * uGH) return;
    int m = G[8 * idx + 2];
    vec2 v = vec2(0.0);
    if (m > 0) {
        float mass = float(m) / SCALE;
        v = vec2(float(G[8 * idx]), float(G[8 * idx + 1])) / SCALE / mass;
        v += uDt * uGrav;
        // Friction against the glass: sand grips, liquids slip a little. Lying flat this
        // stops what a finger throws; held upright there's none.
        float sp0 = length(v);
        if (sp0 > 0.0 && uTable > 0.0) {
            float mu = 0.3 + 0.4 * float(G[8 * idx + 3]) / float(m);
            v *= max(0.0, 1.0 - uDt * mu * uTable / sp0);
        }
        int i = idx % uGW;
        int j = idx / uGW;
        vec2 pos = vec2(float(i), float(j)) * uDx;
        // Fingers are moving discs: nothing passes into them, and they carry what they hit along.
        for (int k = 0; k < 5; k++) {
            if (k >= uNF) break;
            vec2 d = pos - uFing[k].xy;
            float dist = length(d);
            if (dist < uFR[k]) {
                vec2 n = dist > 1e-5 ? d / dist : vec2(0.0, -1.0);
                vec2 rel = v - uFing[k].zw;
                float vn = dot(rel, n);
                if (vn < 0.0) rel -= vn * n;
                rel += n * (uFR[k] - dist) * 30.0;
                v = uFing[k].zw + rel;
            }
        }
        if (SOL[idx] != 0) v = vec2(0.0);
        // Walls: nothing goes through. Where there's sand, Coulomb friction too, so heaps
        // grip the floor instead of sliding apart on it.
        float fric = 0.6 * float(G[8 * idx + 3]) / float(m);
        vec2 nrm = vec2(0.0);
        if (i < 2) nrm = vec2(1.0, 0.0);
        else if (i > uGW - 3) nrm = vec2(-1.0, 0.0);
        if (j < 2) nrm += vec2(0.0, 1.0);
        else if (j > uGH - 3) nrm += vec2(0.0, -1.0);
        if (nrm != vec2(0.0)) {
            nrm = normalize(nrm);
            float vn = dot(v, nrm);
            if (vn < 0.0) {
                vec2 vt = v - vn * nrm;
                float lt = length(vt);
                v = lt > 1e-6 ? vt * max(0.0, 1.0 - fric * -vn / lt) : vec2(0.0);
            }
        }
        float sp = length(v);
        if (sp > uVMax) v *= uVMax / sp;
    }
    // z: how much mercury is here, w: what share of the node it is, for its surface tension next.
    float mz = float(G[8 * idx + 4]) / SCALE;
    GV[idx] = vec4(v, mz, m > 0 ? mz * SCALE / float(m) : 0.0);
    G[8 * idx] = 0;
    G[8 * idx + 1] = 0;
    G[8 * idx + 2] = 0;
    G[8 * idx + 3] = 0;
    G[8 * idx + 4] = 0;
}
"""

// Mercury's surface tension, on the grid so the pressure sees it: each node with mercury
// is pulled towards where there's more mercury. Squeezing shows up in J, so drops pull
// round and hold together instead of collapsing.
const val COH_SHADER = HEADER + """
uniform float uCoh;
void main() {
    int idx = int(gl_GlobalInvocationID.x);
    if (idx >= uGW * uGH) return;
    vec4 g = GV[idx];
    if (g.w <= 0.0) return;
    int i = idx % uGW;
    int j = idx / uGW;
    if (i < 1 || j < 1 || i > uGW - 2 || j > uGH - 2 || SOL[idx] != 0) return;
    vec2 grad = vec2(GV[idx + 1].z - GV[idx - 1].z, GV[idx + uGW].z - GV[idx - uGW].z) * 0.5 * uInvDx;
    vec2 v = g.xy + uDt * uCoh * g.w * grad;
    if (i < 2 && v.x < 0.0) v.x = 0.0;
    if (i > uGW - 3 && v.x > 0.0) v.x = 0.0;
    if (j < 2 && v.y < 0.0) v.y = 0.0;
    if (j > uGH - 3 && v.y > 0.0) v.y = 0.0;
    GV[idx].xy = v;
}
"""

const val G2P_SHADER = HEADER + """
uniform float uAlpha;    // sand friction (Drucker-Prager)
uniform float uMu;
uniform float uLam;
uniform vec2 uUp;
uniform float uHd;       // box height
uniform float uJMaxM;    // how far mercury can stretch
void main() {
    uint p = gl_GlobalInvocationID.x;
    if (int(p) >= uN) return;
    vec4 a = P[4u * p];
    vec4 e = P[4u * p + 3u];
    int mat = int(e.y + 0.5);
    if (mat == 0) return;
    vec2 xg = a.xy * uInvDx;
    ivec2 base = ivec2(xg - 0.5);
    vec2 fx = xg - vec2(base);
    vec2 W[3];
    W[0] = 0.5 * (1.5 - fx) * (1.5 - fx);
    W[1] = 0.75 - (fx - 1.0) * (fx - 1.0);
    W[2] = 0.5 * (fx - 0.5) * (fx - 0.5);
    vec2 nv = vec2(0.0);
    mat2 nC = mat2(0.0);
    for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
        vec2 off = vec2(float(i), float(j));
        float w = W[i].x * W[j].y;
        vec4 gg = GV[(base.y + j) * uGW + base.x + i];
        nv += w * gg.xy;
        nC += (4.0 * uInvDx * w) * outerProduct(gg.xy, off - fx);
    }
    vec2 x = a.xy + uDt * nv;
    // Drawn over by ink: work its way out, upwards.
    ivec2 cell = ivec2(x * uInvDx + 0.5);
    if (SOL[clamp(cell.y, 0, uGH - 1) * uGW + clamp(cell.x, 0, uGW - 1)] != 0) x += uUp * uDx * 0.25;
    x = clamp(x, vec2(1.5 * uDx), vec2((float(uGW) - 2.0) * uDx, (float(uGH) - 2.0) * uDx));
    vec4 f = P[4u * p + 2u];
    if (mat == 1) {
        mat2 F = (mat2(1.0) + uDt * nC) * rowMajor(f);
        mat2 U; vec2 sig; mat2 Vt;
        svd2(F, U, sig, Vt);
        sig = max(sig, vec2(1e-3));
        vec2 eps = log(sig);
        float tr = eps.x + eps.y;
        if (tr >= 0.0) {
            sig = vec2(1.0);                 // pulled apart: no cohesion, no stress
        } else {
            vec2 eh = eps - 0.5 * tr;
            float ehn = length(eh);
            float dg = ehn + (2.0 * uLam + 2.0 * uMu) / (2.0 * uMu) * tr * uAlpha;
            if (dg > 0.0 && ehn > 1e-8) sig = exp(eps - dg / ehn * eh);   // slips: friction cone
        }
        F = U * mat2(sig.x, 0.0, 0.0, sig.y) * Vt;
        f = toRows(F);
    } else {
        float J = e.x * (1.0 + uDt * (nC[0][0] + nC[1][1]));
        // Water can't be stretched (no tension, it splashes apart); mercury can a little (it holds together).
        e.x = clamp(J, 0.6, mat == 2 ? 1.0 : uJMaxM);
    }
    if (any(isnan(x)) || any(isnan(nv)) || any(isnan(f))) {
        x = a.xy; nv = vec2(0.0); nC = mat2(0.0); f = vec4(1.0, 0.0, 0.0, 1.0); e.x = 1.0;
    }
    P[4u * p] = vec4(x, nv);
    P[4u * p + 1u] = toRows(nC);
    P[4u * p + 2u] = f;
    P[4u * p + 3u] = e;
}
"""

const val KILL_SHADER = HEADER + """
uniform vec3 uDisc;   // x, y, r
void main() {
    uint p = gl_GlobalInvocationID.x;
    if (int(p) >= uN) return;
    vec4 e = P[4u * p + 3u];
    int mat = int(e.y + 0.5);
    if (mat == 0) return;
    if (distance(P[4u * p].xy, uDisc.xy) < uDisc.z) {
        atomicAdd(CNT[mat], 1);
        P[4u * p] = vec4(-1.0, -1.0, 0.0, 0.0);
        P[4u * p + 3u] = vec4(1.0, 0.0, 0.0, 0.0);
    }
}
"""

// Pass 1: each particle as a soft dot, added into a density texture, one channel per material.
const val SPLAT_VS = """#version 310 es
layout(location = 0) in vec4 aPV;
layout(location = 1) in vec4 aE;
uniform float uHd;
uniform float uPoint;
out vec3 vCh;
void main() {
    int mat = int(aE.y + 0.5);
    vCh = mat == 1 ? vec3(1.0, 0.0, 0.0) : mat == 2 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0);
    gl_Position = mat == 0 ? vec4(3.0, 3.0, 0.0, 1.0)
        : vec4(aPV.x * 2.0 - 1.0, 1.0 - aPV.y / uHd * 2.0, 0.0, 1.0);
    gl_PointSize = uPoint;
}
"""

const val SPLAT_FS = """#version 310 es
precision mediump float;
in vec3 vCh;
uniform float uGain;
out vec4 o;
void main() {
    vec2 q = gl_PointCoord * 2.0 - 1.0;
    float r2 = dot(q, q);
    if (r2 > 1.0) discard;
    float a = (1.0 - r2) * (1.0 - r2) * uGain;
    o = vec4(vCh * a, 1.0);
}
"""

const val QUAD_VS = """#version 310 es
const vec2 V[4] = vec2[4](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(-1.0, 1.0), vec2(1.0, 1.0));
out vec2 vUv;
void main() {
    vec2 p = V[gl_VertexID];
    vUv = vec2(p.x * 0.5 + 0.5, 0.5 - p.y * 0.5);
    gl_Position = vec4(p, 0.0, 1.0);
}
"""

// Pass 2: turn densities into surfaces. Sand grainy, water clear blue with a bright edge,
// mercury lit as chrome from a normal made of the density's slope.
const val COMPOSE_FS = """#version 310 es
precision highp float;
in vec2 vUv;
uniform sampler2D uDen;
uniform sampler2D uInk;
uniform vec2 uTexel;
uniform vec3 uPaper;
uniform vec3 uInkCol;
uniform vec2 uPx;      // screen pixels
out vec4 o;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
// The density texture was drawn into a framebuffer, so its rows run bottom-up; vUv runs top-down.
vec3 den(vec2 uv) { return texture(uDen, vec2(uv.x, 1.0 - uv.y)).rgb; }

void main() {
    vec3 d = den(vUv);
    float tot = d.r + d.g + d.b;
    vec3 col = uPaper;
    float cover = smoothstep(0.28, 0.40, tot);
    if (cover > 0.0) {
        vec2 dx = vec2(uTexel.x * 1.5, 0.0);
        vec2 dy = vec2(0.0, uTexel.y * 1.5);
        vec3 l = den(vUv - dx), r = den(vUv + dx);
        vec3 u = den(vUv - dy), b = den(vUv + dy);
        float tl = l.r + l.g + l.b, tr = r.r + r.g + r.b, tu = u.r + u.g + u.b, tb = b.r + b.g + b.b;
        vec2 grad = vec2(tr - tl, tb - tu);
        vec3 mc;
        if (d.b >= d.r && d.b >= d.g) {
            vec3 n = normalize(vec3(-grad * 2.2, 1.0));
            vec3 L = normalize(vec3(-0.45, -0.7, 0.55));
            float diff = max(dot(n, L), 0.0);
            float spec = pow(max(dot(reflect(-L, n), vec3(0.0, 0.0, 1.0)), 0.0), 24.0);
            float env = 0.5 + 0.5 * n.y;           // a dim floor reflected in the lower edge
            mc = vec3(0.50, 0.52, 0.56) * (0.55 + 0.6 * diff) - 0.12 * env + vec3(spec) * 0.95;
        } else if (d.r >= d.g) {
            float h = hash(floor(gl_FragCoord.xy / 3.0));
            vec3 s1 = vec3(0.85, 0.72, 0.49), s2 = vec3(0.76, 0.60, 0.36);
            mc = mix(s1, s2, h) * (0.92 + 0.08 * clamp(1.0 - length(grad), 0.0, 1.0));
            if (d.g > 0.5) mc *= 0.82;              // wet sand under water is darker
        } else {
            float edge = clamp(length(grad) * 0.9, 0.0, 1.0);
            mc = mix(vec3(0.24, 0.49, 0.79), vec3(0.62, 0.79, 0.95), edge);
            if (d.r > 0.35) mc = mix(mc, vec3(0.62, 0.52, 0.35), 0.5);
        }
        col = mix(uPaper, clamp(mc, 0.0, 1.0), cover);
    }
    float k = smoothstep(0.35, 0.65, texture(uInk, vUv).r);
    col = mix(col, uInkCol, k);
    o = vec4(col, 1.0);
}
"""
