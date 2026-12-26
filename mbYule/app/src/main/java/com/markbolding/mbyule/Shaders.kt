package com.markbolding.mbyule

// ===========================================================================
// All the GLSL (OpenGL ES 3.0, fragment shaders only).
//
// World units: the short side of the screen is 1. x runs from the middle, y up from the hearth
// floor. uSize is the screen in those units, uBase how far the floor sits above the bottom edge.
// ===========================================================================

const val HEAD = """#version 300 es
precision highp float;
precision highp sampler2D;
uniform vec2 uSize;
uniform float uBase;
uniform float uTime;
vec2 toWorld(vec2 uv) { return vec2((uv.x - 0.5) * uSize.x, uv.y * uSize.y - uBase); }
vec2 toUv(vec2 p) { return vec2(p.x / uSize.x + 0.5, (p.y + uBase) / uSize.y); }
float hash1(vec2 p) { vec3 q = fract(vec3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
vec2 hash2(vec2 p) { vec3 q = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973)); q += dot(q, q.yzx + 33.33); return fract((q.xx + q.yz) * q.zy); }
float hash3(vec3 p) { p = fract(p * 0.1031); p += dot(p, p.zyx + 31.32); return fract((p.x + p.y) * p.z); }
float vnoise(vec2 p) {
  vec2 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash1(i), hash1(i + vec2(1, 0)), f.x), mix(hash1(i + vec2(0, 1)), hash1(i + vec2(1, 1)), f.x), f.y);
}
float vnoise3(vec3 p) {
  vec3 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(mix(hash3(i), hash3(i + vec3(1, 0, 0)), f.x), mix(hash3(i + vec3(0, 1, 0)), hash3(i + vec3(1, 1, 0)), f.x), f.y),
             mix(mix(hash3(i + vec3(0, 0, 1)), hash3(i + vec3(1, 0, 1)), f.x), mix(hash3(i + vec3(0, 1, 1)), hash3(i + vec3(1, 1, 1)), f.x), f.y), f.z);
}
float fbm3(vec3 p) { return 0.55 * vnoise3(p) + 0.28 * vnoise3(p * 2.03 + 7.1) + 0.17 * vnoise3(p * 4.1 + 3.7); }
"""

const val QUAD_VS = """#version 300 es
precision highp float;
out vec2 vUv;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vUv = p;
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
"""

// ---------------------------------------------------------------------------
// The still life: logs, coals, bricks, hearth. Ray marched a strip at a time into two textures,
// so it costs nothing while the fire burns. uBurn 0 is a fresh log, 1 is all embers.
//   out 0: colour, and how open the spot is to the light
//   out 1: normal x and y, how readily it glows, and depth (0 = walls and floor, else 0.3 to 1)
// ---------------------------------------------------------------------------
const val STILL_FS = HEAD + """
uniform float uBurn;
in vec2 vUv;
layout(location = 0) out vec4 oCol;
layout(location = 1) out vec4 oMat;

const float WALL = -0.62;
vec3 gA[4]; vec3 gB[4]; float gR[4];

// Distance to the nearest cell edge, and a random number for the cell.
vec2 cells(vec2 p) {
  vec2 i = floor(p), f = fract(p);
  float d1 = 9.0, d2 = 9.0, id = 0.0;
  for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
    vec2 g = vec2(float(x), float(y));
    vec2 h = hash2(i + g);
    vec2 r = g + 0.15 + 0.7 * h - f;
    float d = dot(r, r);
    if (d < d1) { d2 = d1; d1 = d; id = h.x; } else if (d < d2) { d2 = d; }
  }
  return vec2(sqrt(d2) - sqrt(d1), id);
}

void setLogs() {
  float s = mix(1.0, 0.60, smoothstep(0.35, 1.0, uBurn));
  float r0 = 0.112 * s, r1 = 0.088 * s, r2 = 0.080 * s, r3 = 0.040 * s;
  float y0 = 0.050 + r0, y1 = 0.040 + r1;
  gA[0] = vec3(-0.43, y0, -0.20);        gB[0] = vec3(0.40, y0 + 0.012, -0.23);     gR[0] = r0;
  gA[1] = vec3(-0.34, y1 + 0.012, 0.13); gB[1] = vec3(0.42, y1, 0.07);              gR[1] = r1;
  float y2 = max(y0 + 0.72 * (r0 + r2), y1 + 0.72 * (r1 + r2));
  gA[2] = vec3(-0.35, y2 - 0.03, 0.05);  gB[2] = vec3(0.29, y2 + 0.045, -0.13);     gR[2] = r2;
  gA[3] = vec3(0.10, 0.07 + r3, 0.27);   gB[3] = vec3(0.36, y2 + 0.10 * s, -0.10);  gR[3] = r3;
}

// Local coordinates on log k: along, around, and out from the axis.
vec3 logCoord(vec3 p, int k, out float len) {
  vec3 ax = gB[k] - gA[k]; len = length(ax); ax /= len;
  vec3 q = p - gA[k];
  float a = dot(q, ax);
  vec3 rad = q - ax * a;
  vec3 up = normalize(vec3(0.0, 1.0, 0.0) - ax * ax.y);
  vec3 side = cross(ax, up);
  // The seam goes to the underside at the back.
  float ang = atan(dot(rad, side) * 0.8 + dot(rad, up) * -0.6, dot(rad, up) * 0.8 + dot(rad, side) * 0.6);
  return vec3(a, ang, length(rad));
}

float logSkin(vec3 c, int k) {
  float fk = float(k) * 17.3;
  vec3 q = vec3(c.x * 7.0 + fk, cos(c.y) * 1.3, sin(c.y) * 1.3);
  float lump = fbm3(q) - 0.5;
  float ridge = abs(vnoise(vec2(c.x * 9.0 + fk, c.y * 6.5 + 1.2 * lump)) - 0.5) * 2.0;
  vec2 cr = cells(vec2(c.x * 21.0 + fk + lump * 2.0, c.y * 3.0 + lump * 1.6));
  float bark = 0.016 * lump + 0.007 * ridge;
  float ch = 0.020 * lump + 0.0075 * smoothstep(0.0, 0.30, cr.x) - 0.004;
  return mix(bark, ch, smoothstep(0.05, 0.40, uBurn));
}

float logDist(vec3 p, int k) {
  float len; vec3 c = logCoord(p, k, len);
  float r = gR[k];
  float da = max(-c.x, c.x - len);
  float dr = c.z - r;
  if (max(da, dr) > 0.06) return max(length(max(vec2(da, dr), 0.0)) - 0.02, 0.02);
  dr -= logSkin(c, k) * (r / 0.09);
  da -= 0.010 * (vnoise(vec2(c.z * 60.0, c.y * 2.0)) - 0.5);
  vec2 e = vec2(da, dr) + 0.008;
  return min(max(e.x, e.y), 0.0) + length(max(e, 0.0)) - 0.008;
}

float coalTop(vec2 q) {
  float m = exp(-pow(abs(q.x) / 0.47, 4.0) - pow(abs(q.y - 0.02) / 0.36, 4.0));
  vec2 c = cells(q * vec2(15.0, 17.0) + 3.0);
  vec2 d = cells(q * vec2(34.0, 37.0) + 9.0);
  float lump = smoothstep(0.0, 0.5, c.x) * (0.5 + 0.7 * c.y) + 0.30 * smoothstep(0.0, 0.5, d.x);
  float mound = 0.045 + 0.03 * smoothstep(0.4, 1.0, uBurn);
  return m * (mound + 0.036 * lump) + 0.004 * vnoise(q * 60.0) + 0.012 * m * vnoise(q * 9.0);
}

// kind: 0 to 3 logs, 4 coals and floor, 5 back wall, 6 side walls
float map(vec3 p, out int kind) {
  float d = 1e9; kind = 5;
  float w = p.z - WALL; d = w;
  float s = 0.98 + 0.25 * p.z - abs(p.x); if (s < d) { d = s; kind = 6; }
  float f = p.y < 0.17 ? (p.y - coalTop(p.xz)) * 0.55 : p.y - 0.12;
  if (f < d) { d = f; kind = 4; }
  for (int k = 0; k < 4; k++) { float l = logDist(p, k); if (l < d) { d = l; kind = k; } }
  return d;
}
float mapd(vec3 p) { int k; return map(p, k); }

vec4 bricks(vec2 q) {
  vec2 g = q * vec2(5.2, 13.0);
  float row = floor(g.y);
  g.x += 0.5 * mod(row, 2.0);
  vec2 id = floor(g), f = fract(g);
  vec2 e = min(f, 1.0 - f) / vec2(5.2, 13.0);
  float rough = fbm3(vec3(q * 26.0, 1.0));
  float m = smoothstep(0.004, 0.011, min(e.x, e.y) + 0.006 * (rough - 0.5));
  float h = hash1(id + 3.0);
  vec3 brick = mix(vec3(0.34, 0.15, 0.10), vec3(0.24, 0.12, 0.09), h) * (0.65 + 0.7 * rough);
  vec3 c = mix(vec3(0.20, 0.175, 0.15) * (0.7 + 0.5 * rough), brick, m);
  return vec4(c, m * 0.8 + rough * 0.45);
}

void main() {
  setLogs();
  vec2 p = toWorld(vUv);
  vec3 ro = vec3(0.0, 0.62, 3.0);
  vec3 rd = normalize(vec3(p, 0.0) - ro);
  float t = 2.2; int kind = 5; float d = 0.0;
  for (int i = 0; i < 110; i++) {
    d = map(ro + rd * t, kind);
    if (d < 0.0006 * t * 0.5) break;
    t += d * 0.75;
    if (t > 6.0) break;
  }
  vec3 q = ro + rd * t;
  vec2 e = vec2(0.0012, 0.0);
  vec3 n = normalize(vec3(mapd(q + e.xyy) - mapd(q - e.xyy), mapd(q + e.yxy) - mapd(q - e.yxy), mapd(q + e.yyx) - mapd(q - e.yyx)));
  float ao = 1.0;
  for (int i = 1; i <= 4; i++) { float s = 0.022 * float(i * i); ao -= 0.16 * clamp(1.0 - mapd(q + n * s) / s, 0.0, 1.0); }
  ao = clamp(ao, 0.0, 1.0);

  vec3 col; float heat = 0.0; float depth = 0.0;
  if (kind < 4) {
    float len; vec3 c = logCoord(q, kind, len);
    float fk = float(kind) * 17.3;
    float cut = max(smoothstep(0.004, -0.004, c.x), smoothstep(len - 0.004, len + 0.004, c.x));
    float lump = fbm3(vec3(c.x * 7.0 + fk, cos(c.y) * 1.3, sin(c.y) * 1.3)) - 0.5;
    vec2 cr = cells(vec2(c.x * 21.0 + fk + lump * 2.0, c.y * 3.0 + lump * 1.6));
    float grain = vnoise(vec2(c.x * 30.0 + fk, c.y * 40.0));
    vec3 bark = mix(vec3(0.16, 0.105, 0.07), vec3(0.42, 0.31, 0.22), grain * 0.7 + lump * 0.8 + 0.1);
    float rings = 0.5 + 0.5 * sin(c.z * 420.0 + 6.0 * vnoise(vec2(c.y * 2.0, c.z * 30.0)));
    vec3 wood = mix(vec3(0.62, 0.42, 0.24), vec3(0.42, 0.26, 0.14), rings * 0.6);
    vec3 fresh = mix(bark, wood, cut);
    // Char eats in from below and from the middle, then ash whitens the edges of the blocks.
    float low = 1.0 - smoothstep(-0.8, 0.9, (q.y - gA[kind].y) / gR[kind]);
    float mid = 1.0 - abs(c.x / len - 0.5) * 2.0;
    float ch = clamp(uBurn * 2.4 + low * 0.45 + mid * 0.45 - 0.35 + 0.8 * lump, 0.0, 1.0);
    ch = smoothstep(0.3, 0.75, ch);
    vec3 chc = vec3(0.065, 0.055, 0.050) * (0.6 + grain);
    float ash = smoothstep(0.25, 0.9, uBurn) * smoothstep(0.35, 0.75, vnoise3(q * 26.0) + 0.25 * n.y);
    chc = mix(chc, vec3(0.42, 0.40, 0.37), ash * 0.6);
    col = mix(fresh, chc, ch);
    float crack = 1.0 - smoothstep(0.0, 0.10, cr.x);
    heat = ch * (0.62 * crack * smoothstep(0.50, 0.95, vnoise(vec2(c.x * 9.0 + fk, c.y * 2.3)) + 0.45 * low) + 0.30 * low + 0.22 * mid + 0.5 * lump + 0.25 * cr.y - 0.10 + 0.25 * smoothstep(0.4, 1.0, uBurn));
    heat = max(heat, ch * cut * 0.7);
    depth = 0.3 + 0.7 * clamp((q.z + 0.4) / 0.8, 0.0, 1.0);
  } else if (kind == 4) {
    float m = exp(-pow(abs(q.x) / 0.47, 4.0) - pow(abs(q.z - 0.02) / 0.36, 4.0));
    vec2 c = cells(q.xz * vec2(15.0, 17.0) + 3.0);
    float ash = vnoise(q.xz * 40.0) * 0.6 + 0.4 * vnoise(q.xz * 11.0);
    vec3 stone = vec3(0.20, 0.175, 0.155) * (0.5 + 0.8 * fbm3(q * 22.0));
    vec3 coal = mix(vec3(0.05, 0.045, 0.042), vec3(0.45, 0.42, 0.39), smoothstep(0.45, 0.85, ash + 0.25 * n.y));
    col = mix(stone, coal, smoothstep(0.05, 0.3, m));
    heat = smoothstep(0.10, 0.75, m) * (0.42 + 0.55 * c.y + 0.35 * (1.0 - smoothstep(0.0, 0.25, c.x)) - 0.42 * ash + 0.25 * (1.0 - ao));
    depth = m > 0.12 ? 0.3 + 0.7 * clamp((q.z + 0.4) / 0.8, 0.0, 1.0) : 0.0;
  } else {
    vec2 w = kind == 5 ? q.xy : vec2(q.z + 0.13, q.y);
    vec4 b = bricks(w);
    float bx = bricks(w + vec2(0.002, 0.0)).w - b.w, by = bricks(w + vec2(0.0, 0.002)).w - b.w;
    n = normalize(kind == 5 ? n + vec3(-bx, -by, 0.0) * 1.6 : n + vec3(0.0, -by, -bx) * 1.6);
    // Years of soot up the middle.
    float soot = exp(-pow(q.x / 0.42, 2.0)) * smoothstep(-0.1, 0.7, q.y);
    col = b.rgb * mix(1.0, 0.30, soot);
  }
  oCol = vec4(sqrt(clamp(col, 0.0, 1.0)), ao);
  oMat = vec4(n.xy * 0.5 + 0.5, clamp(heat, 0.0, 1.0), depth);
}
"""

// ---------------------------------------------------------------------------
// The fire: a gas simulation on a grid. Velocity is in world units a second.
// uDye: x temperature, y unburnt gas, and z, w the same for a second fire behind the logs.
// ---------------------------------------------------------------------------
const val VEL_FS = HEAD + """
uniform sampler2D uVel, uDye;
uniform vec2 uTexel;
uniform float uDt, uBuoy, uSwirl, uFlick, uDrag, uDraft, uPull;
uniform vec4 uPoke;   // x, y, velocity x, y
uniform float uPokeR;
in vec2 vUv;
out vec4 o;
float curl(vec2 uv) {
  return (texture(uVel, uv + vec2(uTexel.x, 0)).y - texture(uVel, uv - vec2(uTexel.x, 0)).y)
       - (texture(uVel, uv + vec2(0, uTexel.y)).x - texture(uVel, uv - vec2(0, uTexel.y)).x);
}
void main() {
  vec2 p = toWorld(vUv);
  vec2 v0 = texture(uVel, vUv).xy;
  vec2 v = texture(uVel, vUv - uDt * v0 / uSize).xy;
  vec4 D = texture(uDye, vUv);
  vec2 T = max(D.xy, 0.8 * D.zw);
  // Hot gas rises.
  v.y += uBuoy * min(T.x, 1.4) * uDt;
  // The chimney draws: air already on the move keeps flames tall instead of mushrooming,
  // and the pull towards the middle brings them to a point.
  float hood = exp(-pow(p.x / 0.50, 4.0)) * smoothstep(0.0, 0.2, p.y);
  v.y += (uDraft * hood - v.y) * (1.0 - exp(-2.5 * uDt)) * step(v.y, uDraft * hood);
  float mid = 0.22 * (vnoise(vec2(uTime * 0.45, 8.0)) - 0.5);   // wanders, so the two sides differ
  v.x -= uPull * (p.x - mid) * smoothstep(0.15, 0.6, p.y) * uDt * (0.3 + T.x);
  // Vorticity confinement: put back the small swirls the grid smears out.
  float c = curl(vUv);
  vec2 g = vec2(abs(curl(vUv + vec2(uTexel.x, 0))) - abs(curl(vUv - vec2(uTexel.x, 0))),
                abs(curl(vUv + vec2(0, uTexel.y))) - abs(curl(vUv - vec2(0, uTexel.y))));
  g /= length(g) + 0.02;
  v += uSwirl * uDt * vec2(g.y, -g.x) * clamp(c, -3.0, 3.0);
  // Restless air, so no two licks of flame are alike.
  float n1 = vnoise(vec2(p.x * 6.0, p.y * 5.0 - uTime * 2.6)) - 0.5;
  float n2 = vnoise(vec2(p.x * 15.0 + 9.0, p.y * 11.0 - uTime * 4.5)) - 0.5;
  float n3 = vnoise(vec2(uTime * 0.7, 4.0)) - 0.5;
  v.x += uFlick * uDt * (n1 * 1.2 + n2 * 1.0 + n3 * 0.35) * smoothstep(0.02, 0.4, T.x + T.y);
  // A finger or a poker.
  vec2 d = p - uPoke.xy;
  v += uPoke.zw * exp(-dot(d, d) / (uPokeR * uPokeR));
  v *= exp(-uDrag * uDt);
  o = vec4(clamp(v, -6.0, 6.0), 0.0, 1.0);
}
"""

const val DIV_FS = HEAD + """
uniform sampler2D uVel, uDye;
uniform vec2 uTexel;
uniform float uCell, uSwell;
in vec2 vUv;
out vec4 o;
void main() {
  float d = texture(uVel, vUv + vec2(uTexel.x, 0)).x - texture(uVel, vUv - vec2(uTexel.x, 0)).x
          + texture(uVel, vUv + vec2(0, uTexel.y)).y - texture(uVel, vUv - vec2(0, uTexel.y)).y;
  // Burning gas swells.
  vec2 T = texture(uDye, vUv).xy;
  o = vec4(0.5 * d / uCell - uSwell * T.y * smoothstep(0.1, 0.5, T.x), 0.0, 0.0, 1.0);
}
"""

const val PRES_FS = HEAD + """
uniform sampler2D uPres, uDiv;
uniform vec2 uTexel;
uniform float uCell, uKeep;
in vec2 vUv;
out vec4 o;
void main() {
  // Two Jacobi steps folded into one, since each pass costs the driver far more than the sums do.
  vec2 x = vec2(uTexel.x, 0.0), y = vec2(0.0, uTexel.y);
  float s = 4.0 * texture(uPres, vUv).x
          + 2.0 * (texture(uPres, vUv + x + y).x + texture(uPres, vUv + x - y).x + texture(uPres, vUv - x + y).x + texture(uPres, vUv - x - y).x)
          + texture(uPres, vUv + 2.0 * x).x + texture(uPres, vUv - 2.0 * x).x + texture(uPres, vUv + 2.0 * y).x + texture(uPres, vUv - 2.0 * y).x;
  float d = 4.0 * texture(uDiv, vUv).x
          + texture(uDiv, vUv + x).x + texture(uDiv, vUv - x).x + texture(uDiv, vUv + y).x + texture(uDiv, vUv - y).x;
  // Open on every side, so the fire can draw in air.
  vec2 e = min(vUv, 1.0 - vUv);
  float open = step(1.5 * uTexel.x, e.x) * step(1.5 * uTexel.y, e.y);
  o = vec4(open * (s * uKeep - uCell * uCell * d) / 16.0, 0.0, 0.0, 1.0);
}
"""

const val GRAD_FS = HEAD + """
uniform sampler2D uVel, uPres;
uniform vec2 uTexel;
uniform float uCell, uSolid;   // uSolid under 1 lets some air in from the front and back, as a flat fire can't
in vec2 vUv;
out vec4 o;
void main() {
  vec2 g = vec2(texture(uPres, vUv + vec2(uTexel.x, 0)).x - texture(uPres, vUv - vec2(uTexel.x, 0)).x,
                texture(uPres, vUv + vec2(0, uTexel.y)).x - texture(uPres, vUv - vec2(0, uTexel.y)).x);
  o = vec4(texture(uVel, vUv).xy - uSolid * 0.5 * g / uCell, 0.0, 1.0);
}
"""

const val DYE_FS = HEAD + """
uniform sampler2D uVel, uDye, uMat;
uniform vec2 uTexel;
uniform float uDt, uFuel, uCool, uTall;
in vec2 vUv;
out vec4 o;
// Catmull-Rom lookup, clamped to its neighbours: keeps the edges of the flames crisp.
vec4 sharp(vec2 uv) {
  vec2 s = uv / uTexel, c = floor(s - 0.5) + 0.5, f = s - c;
  vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f)), w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
  vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f)), w3 = f * f * (-0.5 + 0.5 * f);
  vec2 w12 = w1 + w2, t0 = (c - 1.0) * uTexel, t3 = (c + 2.0) * uTexel, t12 = (c + w2 / w12) * uTexel;
  vec4 r = texture(uDye, vec2(t12.x, t0.y)) * w12.x * w0.y + texture(uDye, vec2(t0.x, t12.y)) * w0.x * w12.y
         + texture(uDye, t12) * w12.x * w12.y + texture(uDye, vec2(t3.x, t12.y)) * w3.x * w12.y
         + texture(uDye, vec2(t12.x, t3.y)) * w12.x * w3.y;
  r /= w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y;
  vec4 a = texture(uDye, c * uTexel), b = texture(uDye, (c + vec2(1, 0)) * uTexel);
  vec4 d = texture(uDye, (c + vec2(0, 1)) * uTexel), e = texture(uDye, (c + 1.0) * uTexel);
  return clamp(r, min(min(a, b), min(d, e)), max(max(a, b), max(d, e)));
}
void main() {
  vec2 p = toWorld(vUv);
  vec2 v = texture(uVel, vUv).xy;
  vec2 mid = texture(uVel, vUv - 0.5 * uDt * v / uSize).xy;
  vec4 q = sharp(vUv - uDt * mid / uSize);
  vec2 T = q.xz, F = q.yw;   // the fire in front, and the one behind the logs
  // Gas burns where it is hot, and hot gas loses heat fast (it glows it away), so tips taper.
  vec2 burn = F * (1.0 - exp(-uDt * 5.0 * smoothstep(0.05, 0.5, T)));
  F -= burn;
  T += 1.25 * burn;
  float up = max(p.y - 0.30, 0.0) / uTall;
  T -= uDt * uCool * (0.30 + 0.9 * T * T * T + 1.6 * up * up);
  F *= exp(-0.5 * uDt);
  // Gas seeps out of the wood and the coals in patches that wander.
  vec4 m = texture(uMat, vUv);
  float wood = smoothstep(0.2, 0.3, m.a);
  // A soft band along the top edge of the pile. Soft matters: gas crosses it in two or three
  // steps, and a sharp band would leave each step showing as a stripe in the flame.
  float under = 0.0, over = 0.0;
  for (int i = 0; i < 6; i++) {
    float h = 0.02 * (float(i) + 0.5);
    under += smoothstep(0.2, 0.3, texture(uMat, toUv(p - vec2(0.0, h))).a) / 6.0;
    over += smoothstep(0.2, 0.3, texture(uMat, toUv(p + vec2(0.0, h))).a) / 6.0;
  }
  float top = min(1.0, 1.7 * under * (1.0 - over));
  float mid1 = exp(-pow(abs(p.x) / 0.36, 4.0));
  float n = 0.55 * vnoise(vec2(p.x * 9.0 + 3.0, uTime * 0.7 + p.y * 4.0)) + 0.45 * vnoise(vec2(p.x * 24.0, uTime * 2.2 + p.y * 7.0));
  float nb = 0.55 * vnoise(vec2(p.x * 8.0 + 71.0, uTime * 0.6 + p.y * 4.0 + 30.0)) + 0.45 * vnoise(vec2(p.x * 21.0 + 53.0, uTime * 1.9 + p.y * 7.0));
  float patchy = smoothstep(0.60 - 0.42 * uFuel, 0.92 - 0.38 * uFuel, n);
  float src = mid1 * patchy * max(0.55 * wood * smoothstep(0.55, 0.8, vnoise(vec2(p.x * 13.0 + 40.0, p.y * 6.0 - uTime * 1.1))), top) * smoothstep(0.0, 0.25, uFuel);
  float back = exp(-pow(abs(p.x - 0.02) / 0.33, 4.0)) * smoothstep(0.60 - 0.42 * uFuel, 0.92 - 0.38 * uFuel, nb) * top * smoothstep(0.0, 0.25, uFuel);
  vec2 s2 = vec2(src, back);
  // Eased in, since a hard edge here prints a saw tooth on the side of every flame.
  vec2 k = 1.0 - exp(-uDt * 26.0 * s2);
  F += max(s2 * (0.45 + 0.95 * uFuel) - F, 0.0) * k;
  T += max(s2 * 0.85 - T, 0.0) * k;
  vec2 e = min(vUv, 1.0 - vUv) * uSize;
  T *= smoothstep(0.0, 0.04, min(e.x, e.y));
  o = clamp(vec4(T.x, F.x, T.y, F.y), 0.0, 2.0);
}
"""

// What a flame of this temperature looks like, before the exposure.
const val FLAME = """
vec3 flame(float T) {
  float e = max(T - 0.06, 0.0);
  return vec3(2.3 * e, 1.45 * e * e, 0.62 * e * e * e * e) * smoothstep(0.0, 0.40, e);
}
"""

// Fire, shrunk and blurred, stands in for the light it casts.
const val LIGHT_FS = HEAD + FLAME + """
uniform sampler2D uDye;
in vec2 vUv;
out vec4 o;
void main() { vec4 d = texture(uDye, vUv); o = vec4(flame(d.x) + 0.4 * flame(d.z), 1.0); }
"""

const val BLUR_FS = HEAD + """
uniform sampler2D uTex;
uniform vec2 uDir;   // in uv
in vec2 vUv;
out vec4 o;
void main() {
  vec3 c = vec3(0.0); float w = 0.0;
  for (int i = -6; i <= 6; i++) { float x = float(i) / 3.0; float k = exp(-0.5 * x * x); c += k * texture(uTex, vUv + uDir * x).rgb; w += k; }
  o = vec4(c / w, 1.0);
}
"""

// The whole-room brightness comes from the simulated fire itself, looked up once a frame.
const val COMPOSE_VS = """#version 300 es
precision highp float;
uniform highp sampler2D uWide;
uniform vec2 uSize;
uniform float uBase;
out vec2 vUv;
flat out vec3 vRoom;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vUv = p;
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
  vec3 s = vec3(0.0);
  for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) {
    vec2 q = vec2((float(x) - 1.0) * 0.22, 0.20 + 0.22 * float(y));
    s += textureLod(uWide, vec2(q.x / uSize.x + 0.5, (q.y + uBase) / uSize.y), 0.0).rgb;
  }
  vRoom = s / 9.0;
}
"""

const val COMPOSE_FS = HEAD + FLAME + """
uniform sampler2D uDye, uNear, uWide, uCol0, uMat0, uCol1, uMat1;
uniform float uFade, uEmber, uFade0;
uniform vec4 uStir;     // x, y, strength, radius
uniform vec2 uShift;    // slow drift against burn-in, uv
in vec2 vUv;
flat in vec3 vRoom;
out vec4 o;
void main() {
  vec2 uv = vUv + uShift;
  vec2 p = toWorld(uv);
  vec4 c = mix(texture(uCol0, uv), texture(uCol1, uv), uFade);
  vec4 m = mix(texture(uMat0, uv), texture(uMat1, uv), uFade);
  vec3 alb = c.rgb * c.rgb;
  vec2 n = m.xy * 2.0 - 1.0;
  float nz = sqrt(max(0.0, 1.0 - dot(n, n)));
  float isWood = smoothstep(0.18, 0.30, m.a);

  // Light: look a little way along the surface normal into the blurred fire.
  vec3 near = texture(uNear, toUv(p + n * 0.09)).rgb;
  vec3 wide = texture(uWide, toUv(p + n * 0.22)).rgb;
  vec2 toFire = vec2(0.0, 0.34) - p;
  float r2 = dot(toFire, toFire);
  float facing = max(0.0, (dot(n, toFire) + nz * 0.50) / sqrt(r2 + 0.25));
  vec3 room = vRoom * facing * 0.60 / (0.35 + 1.9 * r2);
  vec3 emberLight = vec3(0.55, 0.13, 0.03) * uEmber * exp(-r2 * 2.2) * (0.35 + 0.65 * max(0.0, -n.y + 0.3)) * 0.40;
  vec3 onWood = near * 0.6 + wide * 0.9 + room * 1.1;
  vec3 onWall = room * 1.7 + wide * 0.28;
  vec3 light = mix(onWall, onWood, isWood) + emberLight;
  vec3 col = alb * light * c.a * 1.5;

  // Glowing coals and cracks, breathing slowly.
  float br = vnoise(p * 9.0 + vec2(uTime * 0.13, -uTime * 0.21)) * 0.6 + vnoise(p * 31.0 + vec2(-uTime * 0.5, uTime * 0.4)) * 0.4;
  vec2 ds = p - uStir.xy;
  float stir = uStir.z * exp(-dot(ds, ds) / (uStir.w * uStir.w));
  float g = isWood * clamp((m.z + 0.42 * (br - 0.5) + 0.30 * stir - 0.40) * 1.9, 0.0, 1.0) * (uEmber + stir * 0.7);
  col += vec3(2.3, 0.62, 0.10) * g * g + vec3(0.5, 0.05, 0.0) * g;

  // Flames in two sheets, each with its own gas: one behind the logs, one through them.
  float Tb = texture(uDye, uv).z;
  float Tf = texture(uDye, uv).x;
  float front = smoothstep(0.52, 0.72, m.a);
  col += flame(Tb) * 0.42 * (1.0 - isWood);
  col = mix(col, col * 0.6, clamp(Tf, 0.0, 1.0) * 0.5) + flame(Tf) * mix(1.0, 0.45, front);
  // A soft halo, as a lens would give.
  col += texture(uWide, uv).rgb * 0.045 + texture(uNear, uv).rgb * 0.05;

  col = 1.0 - exp(-col * 1.35);
  col = pow(col, vec3(0.80)) ;
  float grain = hash1(gl_FragCoord.xy + fract(uTime) * 61.0) - 0.5;
  o = vec4((col + grain / 160.0) * uFade0, 1.0);
}
"""

// Sparks: short streaks with a hot core.
const val SPARK_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec4 aPos;    // x, y, across, along
layout(location = 1) in float aHeat;
uniform vec2 uSize;
uniform float uBase;
out vec2 vC;
out float vHeat;
void main() {
  vC = aPos.zw; vHeat = aHeat;
  gl_Position = vec4(aPos.x / uSize.x * 2.0, (aPos.y + uBase) / uSize.y * 2.0 - 1.0, 0.0, 1.0);
}
"""

const val SPARK_FS = """#version 300 es
precision highp float;
in vec2 vC;
in float vHeat;
out vec4 o;
void main() {
  float a = exp(-3.5 * dot(vC, vC)) - 0.03;
  o = vec4(vec3(1.0, 0.25 + 0.5 * vHeat, 0.04 + 0.35 * vHeat * vHeat) * max(a, 0.0) * min(1.0, vHeat * 2.2), 1.0);
}
"""
