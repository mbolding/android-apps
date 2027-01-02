"""Generate Android adaptive-icon vectors (foreground + monochrome) and SVG previews
from one shape list per app. 108 x 108 viewport; the safe zone is a 33-unit radius
around (54, 54)."""
import os, sys

INK, RED, MUTED, PAPER = "#111111", "#C21F1F", "#77756C", "#FFFFF8"

def circle(cx, cy, r):
    return f"M{cx - r},{cy} a{r},{r} 0 1,0 {2 * r},0 a{r},{r} 0 1,0 {-2 * r},0 z"

def rect(x, y, w, h):
    return f"M{x},{y} h{w} v{h} h{-w} z"

def rrect(x, y, w, h, r):
    return (f"M{x + r},{y} H{x + w - r} A{r},{r} 0 0 1 {x + w},{y + r} V{y + h - r} "
            f"A{r},{r} 0 0 1 {x + w - r},{y + h} H{x + r} A{r},{r} 0 0 1 {x},{y + h - r} "
            f"V{y + r} A{r},{r} 0 0 1 {x + r},{y} z")

def fill(d, color, mono_alpha=1.0):
    return dict(d=d, fill=color, mono_alpha=mono_alpha)

def stroke(d, color, width, cap="butt", mono_alpha=1.0):
    return dict(d=d, stroke=color, width=width, cap=cap, mono_alpha=mono_alpha)

ICONS = {}

# Retired apps live in archive/<App>. Their icons stay here but are only written with --archived.
ARCHIVED = {"mbSand", "mbSoma"}

# mbGauss: horseshoe magnet, red north pole, grey south pole, two field lines.
ICONS["mbGauss"] = [
    stroke("M43,37 A11,11 0 0 1 65,37", MUTED, 1.6, mono_alpha=0.6),
    stroke("M47.5,37 A6.5,6.5 0 0 1 60.5,37", MUTED, 1.6, mono_alpha=0.6),
    stroke("M43,45 V63 A11,11 0 0 0 65,63 V45", INK, 8),
    fill(rect(39, 38, 8, 7.5), RED),
    fill(rect(61, 38, 8, 7.5), MUTED, mono_alpha=0.45),
]

# mbPad: 3 x 4 keys, one lit red.
keys = []
cw, ch, gap = 9.5, 8.5, 3.0
x0 = 54 - (3 * cw + 2 * gap) / 2
y0 = 54 - (4 * ch + 3 * gap) / 2
for r in range(4):
    for c in range(3):
        color = RED if (r, c) == (1, 2) else INK
        keys.append(fill(rrect(round(x0 + c * (cw + gap), 2), round(y0 + r * (ch + gap), 2), cw, ch, 1.2), color,
                         mono_alpha=1.0 if color == RED else 0.55))
ICONS["mbPad"] = keys

# mbInfo: phone outline, camera dot, a sparkline and spec-sheet rows.
ICONS["mbInfo"] = [
    stroke(rrect(40, 28, 28, 52, 6), INK, 3.5),
    fill(circle(54, 34.5, 1.9), INK),
    stroke("M45,48 L49,44.5 L52.5,46.5 L56,41.5 L59.5,43.5 L62.5,40.5", INK, 1.8, "round"),
    fill(circle(62.5, 40.5, 2.1), RED),
    stroke("M45,55 H49", MUTED, 2.6, "round", 0.5), stroke("M52.5,55 H63", INK, 2.6, "round"),
    stroke("M45,62 H49", MUTED, 2.6, "round", 0.5), stroke("M52.5,62 H60", INK, 2.6, "round"),
    stroke("M45,69 H49", MUTED, 2.6, "round", 0.5), stroke("M52.5,69 H62", INK, 2.6, "round"),
]

# mbLog: three stacked traces (small multiples) on a range-frame rule, latest point red.
ICONS["mbLog"] = [
    stroke("M33,34 V74", MUTED, 1.6, mono_alpha=0.5),
    stroke("M37,42 L42,37 L47,41 L52,35 L57,40 L62,38 L67,43 L72,37", INK, 3.0, "round", 0.6),
    stroke("M37,55 L42,57 L47,52 L52,56 L57,50 L62,54 L67,51 L72,53", INK, 3.0, "round"),
    stroke("M37,67 L42,71 L47,68 L52,72 L57,66 L62,70 L67,67 L72,71", INK, 3.0, "round", 0.6),
    fill(circle(72, 53, 2.6), RED),
]

# mbSoma: a red source with three radio arcs spreading up and to the right.
ICONS["mbSoma"] = [
    stroke("M39,57 A12,12 0 0 1 51,69", INK, 4.2, "round"),
    stroke("M39,46 A23,23 0 0 1 62,69", INK, 4.2, "round", 0.75),
    stroke("M39,35 A34,34 0 0 1 73,69", INK, 4.2, "round", 0.5),
    fill(circle(39, 69, 5), RED),
]

# mbRadio: an old table radio, speaker grille on the left, a tuning dial with a red needle.
ICONS["mbRadio"] = [
    stroke(rrect(31, 43, 46, 30, 5), INK, 3),
    stroke("M60,43 L71,31", INK, 2.4, "round", 0.75),
    stroke("M37,52 H50 M37,58 H50 M37,64 H50", MUTED, 2.4, "round", 0.55),
    stroke(circle(64, 58, 7), INK, 2.4),
    stroke("M64,58 L68,52", RED, 2.6, "round"),
    fill(circle(64, 58, 1.8), RED),
]

# mbCat: a cat's head in ink inside red viewfinder corners, like a detection box.
ICONS["mbCat"] = [
    stroke("M33,42 V33 H42 M66,33 H75 V42 M75,66 V75 H66 M42,75 H33 V66", RED, 2.6, "round"),
    stroke("M42,55 L43,40 L50.5,47 Q54,46 57.5,47 L65,40 L66,55 A12,11.5 0 0 1 42,55 z", INK, 3.2, "round"),
    fill(circle(49.5, 55, 1.8), INK),
    fill(circle(58.5, 55, 1.8), INK),
    stroke("M52.5,60.5 L54,61.8 L55.5,60.5", MUTED, 1.6, "round", 0.6),
]

# mbAir: overlapping channel humps like its Wi-Fi chart; this phone's network in red.
ICONS["mbAir"] = [
    stroke("M31,73 H77", INK, 2.2, "round"),
    stroke("M31,73 L37,47 L53,47 L59,73", MUTED, 3.2, "round", 0.55),
    stroke("M44,73 L50,35 L66,35 L72,73", INK, 3.2, "round"),
    stroke("M59,73 L63,57 L73,57 L77,73", RED, 3.2, "round"),
]

# mbClock: a dial timer, the time left as a red wedge from twelve o'clock, with hour ticks.
def _ticks(r0, r1, which):
    import math
    out = []
    for i in which:
        a = 2 * math.pi * i / 12
        out.append(f"M{54 + r0 * math.sin(a):.2f},{54 - r0 * math.cos(a):.2f} "
                   f"L{54 + r1 * math.sin(a):.2f},{54 - r1 * math.cos(a):.2f}")
    return " ".join(out)

ICONS["mbClock"] = [
    stroke(circle(54, 54, 24), MUTED, 1.2, mono_alpha=0.5),
    fill("M54,54 V30 A24,24 0 0 1 74.78,66 z", RED),
    stroke(_ticks(26.5, 31.5, [0, 3, 6, 9]), INK, 2.4, "round"),
    stroke(_ticks(28.5, 31.5, [1, 2, 4, 5, 7, 8, 10, 11]), INK, 1.4, "round", 0.6),
    fill(circle(54, 54, 3), INK),
]

# mbHome: a house drawn in two strokes, with a red door.
ICONS["mbHome"] = [
    stroke("M32,53 L54,33 L76,53", INK, 3.6, "round"),
    stroke("M38,48 V74 H70 V48", INK, 3.6, "round"),
    fill(rrect(50, 59, 8, 15, 1.2), RED),
]

# mbCapture: from when it was a Newton-style notepad, handwriting on ruled lines, the pen's last dot in red.
ICONS["mbCapture"] = [
    stroke("M32,48 H76", MUTED, 1.3, mono_alpha=0.5),
    stroke("M32,62 H76", MUTED, 1.3, mono_alpha=0.5),
    stroke("M32,76 H76", MUTED, 1.3, mono_alpha=0.5),
    stroke("M34,44 C36,36 39,35 40,41 C41,46 43,46 45,40 C47,35 50,35 51,41 C52,46 55,46 57,40", INK, 3.0, "round"),
    stroke("M34,58 C37,53 40,53 42,57 C44,60 47,60 49,55 C50,52 52,52 53,55", INK, 3.0, "round"),
    fill(circle(62, 39, 2.6), RED),
]

# mbCal: a week at a glance, seven ruled columns, a few booked blocks, and a red now-line.
ICONS["mbCal"] = (
    [stroke("M30,38 H79", INK, 2.0)]
    + [stroke(f"M{30 + 7 * i},40 V76", MUTED, 1.0, mono_alpha=0.5) for i in range(1, 7)]
    + [
        fill(rect(31, 44, 5, 9), INK),
        fill(rect(38, 60, 5, 8), INK),
        fill(rect(45, 47, 5, 12), INK),
        fill(rect(52, 42, 5, 6), INK),
        fill(rect(59, 52, 5, 14), INK),
        fill(rect(66, 44, 5, 7), INK),
        fill(rect(73, 58, 5, 10), MUTED, mono_alpha=0.5),
        stroke("M50.5,56 H58.5", RED, 2.2),
        fill(circle(50.5, 56, 1.8), RED),
    ]
)

# mbDrawer: an open drawer with cards of text standing in it, the newest one red.
ICONS["mbDrawer"] = [
    fill(rrect(40, 30, 24, 26, 2), MUTED, mono_alpha=0.45),
    stroke("M45,37 H59 M45,42 H56", PAPER, 1.6, mono_alpha=0.0),
    fill(rrect(46, 36, 24, 20, 2), RED),
    stroke("M51,42 H65 M51,47 H62", PAPER, 1.8, "round", mono_alpha=0.0),
    stroke("M30,56 V78 H78 V56", INK, 3.4),
    stroke("M30,56 H78", INK, 1.4, mono_alpha=0.6),
    stroke("M47,67 H61", INK, 3.4, "round"),
]

# mbGopher: a gopher menu, three items each with its folder mark, the one you're on in red.
ICONS["mbGopher"] = [
    s for y, color in ((41, INK), (54, RED), (67, INK)) for s in (
        fill(f"M34,{y - 4.5} L41,{y} L34,{y + 4.5} z", color, mono_alpha=1.0 if color == RED else 0.6),
        stroke(f"M47,{y} H{76 if y != 67 else 66}", color, 3.6, "round", 1.0 if color == RED else 0.6),
    )
]

# mbSand: a dune of sand with a bead of mercury on it and grains still falling, one red.
ICONS["mbSand"] = [
    fill("M28,76 C38,58 48,50 56,52 C64,54 70,64 80,76 Z", INK, mono_alpha=0.55),
    fill(circle(65, 50, 6.5), MUTED, mono_alpha=0.9),
    fill(circle(63, 48, 2), PAPER, mono_alpha=0.0),
    fill(circle(48, 30, 2.2), INK, mono_alpha=0.8),
    fill(circle(44, 39, 2.2), INK, mono_alpha=0.8),
    fill(circle(52, 40, 2.2), RED),
]

# mbForecast: a dashed line of what was said and an inked line of what happened, parting at a red dot.
ICONS["mbForecast"] = [
    stroke("M32,66 L41,57 M45,53 L50,48 M54,45.5 L61,41.5 M65,39 L74,33", MUTED, 2.8, "round", 0.55),
    stroke("M32,70 L42,58 L51,51 L59,56 L74,61", INK, 3.6, "round"),
    stroke("M74,40 V53", RED, 1.8, "round", 0.8),
    fill(circle(74, 61, 3.4), RED),
]

# mbYule: a red flame with a paper heart over two crossed logs.
ICONS["mbYule"] = [
    fill("M55,27 C58,37 69,43 69,54.5 A15,14.5 0 0 1 39,54.5 C39,48 43,45 45,39 C47,42 48.5,43.5 50,45 C54,40 55,34 55,27 z", RED),
    fill("M55,46 C56,51 61,53 61,58.5 A7,7 0 0 1 47,58.5 C47,54 53,52 55,46 z", PAPER, mono_alpha=0.0),
    stroke("M36,78 L72,69", INK, 6.5, "round"),
    stroke("M36,69 L72,78", INK, 6.5, "round", 0.75),
]

# mbPulp: a fat little paperback seen face on, a ringed red planet on its cover and its page edges showing.
ICONS["mbPulp"] = [
    stroke("M39,32 H66 V74 H39 z", INK, 3.4, "round"),
    stroke("M70.5,36 V78.5 H43", MUTED, 2.2, "round", 0.55),
    fill(circle(52.5, 48, 7), RED),
    stroke("M42.5,52.5 C47,53.5 58,48.5 62.5,43.5", INK, 2.0, "round"),
    stroke("M45,64 H60 M48,68.5 H57", INK, 2.0, "round", 0.8),
]

# mbCam: a camera's eye on a shelf, with a red heart and waves going out to whoever is watching.
ICONS["mbCam"] = [
    stroke(circle(50, 52, 15), INK, 3.4),
    stroke(circle(50, 52, 8.5), MUTED, 1.8, mono_alpha=0.55),
    fill(circle(50, 52, 4.4), RED),
    stroke("M69,41.5 A21.7,21.7 0 0 1 69,62.5", INK, 3.0, "round", 0.8),
    stroke("M75,36.5 A29.5,29.5 0 0 1 75,67.5", INK, 3.0, "round", 0.5),
    stroke("M34,74 H70", INK, 3.4, "round"),
]

# mbRace: a bend in a road seen from above, and the red line a pen-car has drawn through it.
ICONS["mbRace"] = [
    stroke("M33,76 V58 A25,25 0 0 1 58,33 H76", INK, 3.0, "round"),
    stroke("M53,76 V62 A9,9 0 0 1 62,53 H76", INK, 3.0, "round"),
    stroke("M43,77 C43,56 47,45 62,43", RED, 3.2, "round"),
    fill("M73,42.5 L62,37.8 L62.6,48 z", RED),
]

# mbPeople: one person in full ink, one fading behind, and a red line to write on.
ICONS["mbPeople"] = [
    stroke(circle(65, 43, 6.5), MUTED, 2.6, "round", 0.5),
    stroke("M66,56 C73,56 78,60 78,67", MUTED, 2.6, "round", 0.5),
    fill(circle(47, 42, 8.5), INK),
    fill("M31,68 C31,58 38,54.5 47,54.5 C56,54.5 63,58 63,68 z", INK),
    stroke("M31,76 H77", RED, 3.0, "round"),
]

def vd_path(s, mono):
    a = [f'android:pathData="{s["d"]}"']
    if "fill" in s:
        a.append(f'android:fillColor="{"#000000" if mono else s["fill"]}"')
        if mono and s["mono_alpha"] < 1:
            a.append(f'android:fillAlpha="{s["mono_alpha"]}"')
    else:
        a += [f'android:strokeColor="{"#000000" if mono else s["stroke"]}"',
              f'android:strokeWidth="{s["width"]}"',
              f'android:strokeLineCap="{s["cap"]}"',
              'android:strokeLineJoin="round"']
        if mono and s["mono_alpha"] < 1:
            a.append(f'android:strokeAlpha="{s["mono_alpha"]}"')
    return "    <path\n        " + "\n        ".join(a) + " />"

def vector(shapes, mono):
    body = "\n".join(vd_path(s, mono) for s in shapes)
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="108dp"\n    android:height="108dp"\n'
            '    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
            f"{body}\n</vector>\n")

def svg(shapes, bg=PAPER, mask="squircle"):
    parts = []
    for s in shapes:
        if "fill" in s:
            parts.append(f'<path d="{s["d"]}" fill="{s["fill"]}" fill-opacity="{s.get("opacity", 1)}"/>')
        else:
            parts.append(f'<path d="{s["d"]}" fill="none" stroke="{s["stroke"]}" stroke-opacity="{s.get("opacity", 1)}" stroke-width="{s["width"]}" '
                         f'stroke-linecap="{s["cap"]}" stroke-linejoin="round"/>')
    clip = ('<circle cx="54" cy="54" r="36"/>' if mask == "circle"
            else '<rect x="18" y="18" width="72" height="72" rx="20"/>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="432" height="432">'
            f'<clipPath id="m">{clip}</clipPath><g clip-path="url(#m)">'
            f'<rect x="0" y="0" width="108" height="108" fill="{bg}"/>{"".join(parts)}</g></svg>')

ADAPTIVE = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
'''

COLOR = f'''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">{PAPER}</color>
</resources>
'''

if __name__ == "__main__":
    repo, preview = sys.argv[1], sys.argv[2]
    archived = "--archived" in sys.argv[3:]
    os.makedirs(preview, exist_ok=True)
    for app, shapes in ICONS.items():
        if app in ARCHIVED and not archived:
            continue
        res = os.path.join(repo, "archive" if app in ARCHIVED else "", app, "app/src/main/res")
        for sub in ("drawable", "mipmap-anydpi-v26", "values"):
            os.makedirs(os.path.join(res, sub), exist_ok=True)
        open(os.path.join(res, "drawable/ic_launcher_foreground.xml"), "w").write(vector(shapes, False))
        open(os.path.join(res, "drawable/ic_launcher_monochrome.xml"), "w").write(vector(shapes, True))
        open(os.path.join(res, "mipmap-anydpi-v26/ic_launcher.xml"), "w").write(ADAPTIVE)
        open(os.path.join(res, "values/ic_launcher_background.xml"), "w").write(COLOR)
        open(os.path.join(preview, f"{app}.svg"), "w").write(svg(shapes))
        open(os.path.join(preview, f"{app}_circle.svg"), "w").write(svg(shapes, mask="circle"))
        mono = [dict(s, opacity=s["mono_alpha"], **({"fill": "#1F3A5F"} if "fill" in s else {"stroke": "#1F3A5F"})) for s in shapes]
        open(os.path.join(preview, f"{app}_themed.svg"), "w").write(svg(mono, bg="#D6E3FF", mask="circle"))
    print("ok")
