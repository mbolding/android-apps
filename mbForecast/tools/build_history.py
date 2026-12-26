#!/usr/bin/env python3
"""Build the history that ships inside mbForecast (app/src/main/assets/*.csv).

Reads two folders of files already downloaded from the Iowa Environmental Mesonet
(see NOTES.md for the addresses): forecast text (PFMBMX) and airport readings.
The rules here match Parse.kt. Change both together.

  python3 tools/build_history.py <pfm folder> <obs.csv> <output folder>
"""
import csv, glob, os, re, sys
from datetime import datetime, timedelta, date

H = timedelta(hours=1)
OFF = {'CDT': 5, 'CST': 6}

CLOUDS = {'CL': 2, 'FW': 15, 'SC': 37, 'B1': 60, 'B2': 78, 'OV': 94}
WET = {'Rain shwrs': 'r', 'Rain': 'r', 'Drizzle': 'r', 'Sprinkles': 'r', 'Tstms': 't', 'Snow': 's', 'Snowshwrs': 's',
       'Flurries': 's', 'Sleet': 'i', 'Frzg rain': 'i', 'Frzg drzl': 'i'}
COVER = {'CLR': 0, 'SKC': 0, 'FEW': 19, 'SCT': 44, 'BKN': 75, 'OVC': 100, 'VV': 100}

def falls(kinds):
    """One letter: thunderstorms, ice or a mix, snow, rain."""
    if 't' in kinds: return 't'
    if 'i' in kinds or {'s', 'r'} <= kinds: return 'i'
    return 's' if 's' in kinds else 'r' if 'r' in kinds else ''

def half(at):
    """1 to 12Z is the night ending that morning (0), 13 to 00Z the day (1)."""
    t = at - H
    return t.date(), 0 if t.hour < 12 else 1

def mean(c): return (2 * sum(c) + len(c)) // (2 * len(c))

def parse_forecast(prod):
    """One product -> (issued UTC, {date: [low, high, night %, day %]}) or None."""
    m = re.search(r'^Birmingham-Jefferson AL.*?(?=^\$\$|\Z)', prod, re.S | re.M)
    if not m: return None
    lines = [l.rstrip() for l in m.group(0).split('\n')]
    issued = None
    for l in lines[:6]:
        t = re.match(r'(\d{1,2})(\d\d) ([AP])M (C[DS]T) \w{3} (\w{3}) +(\d+) (\d{4})', l)
        if t:
            hh = int(t[1]) % 12 + (12 if t[3] == 'P' else 0)
            issued = datetime.strptime(f'{t[5]} {t[6]} {t[7]}', '%b %d %Y') + timedelta(hours=hh + OFF[t[4]], minutes=int(t[2]))
    if not issued: return None
    out, cols, last, first_date, first_local = {}, {}, None, None, None
    covers, likely, slight = {}, {}, {}
    def put(when, i, v):
        # A value at 12Z belongs to the night ending that morning, one at 00Z to the day just finished.
        if when.hour == 12: d = when.date()
        elif when.hour == 0: d = when.date() - timedelta(days=1); i += 1
        else: return
        out.setdefault(d, [None] * 4)[i] = v
    for l in lines:
        name = l[:12].strip().split('  ')[0]
        if l.startswith(('Clouds', 'Avg clouds')) or name in WET:
            for t in re.compile(r'\S+').finditer(l, 12):
                w = cols.get(t.end())
                if not w: continue
                if name in WET: (slight if t[0] in ('S', 'IS') else likely).setdefault(half(w), set()).add(WET[name])
                elif t[0] in CLOUDS: covers.setdefault(half(w), []).append(CLOUDS[t[0]])
        if l.startswith('Date') and first_date is None:
            t = re.search(r'(\d\d)/(\d\d)/(\d\d)', l)
            if t: first_date = datetime(2000 + int(t[3]), int(t[1]), int(t[2]))
        elif re.match(r'C[DS]T \dhrly', l) and first_local is None:
            first_local = (int(re.search(r'hrly +(\d\d)', l)[1]), OFF[l[:3]])
        elif re.match(r'UTC \dhrly', l):
            cols = {}
            for t in re.finditer(r'\d\d', l[10:]):
                h = int(t[0])
                if last is None:
                    if not first_date or not first_local: return None
                    last = first_date + timedelta(hours=sum(first_local))
                    if last.hour != h or abs(last - issued) > 6 * H: return None
                else:
                    last += H * ((h - last.hour) % 24 or 24)
                cols[10 + t.end()] = last
        elif re.match(r'(Min/Max|Max/Min|PoP 12hr)', l):
            i = 2 if l.startswith('PoP') else 0
            for t in re.finditer(r'-?\d+', l[8:]):
                w = cols.get(8 + t.end())
                if w: put(w, i, int(t[0]))
    def sky(k): return (str(mean(covers[k])) if k in covers else '') + falls(likely.get(k) or slight.get(k) or set())
    return issued, {d: v + [sky((d, 0)) or None, sky((d, 1)) or None] for d, v in out.items()}

def pick_evening(products):
    """The last forecast issued from noon to 8 PM Standard Time each day."""
    best = {}
    for p in products:
        r = parse_forecast(p)
        if not r: continue
        loc = r[0] - 6 * H
        if 12 <= loc.hour < 20 and (loc.date() not in best or r[0] > best[loc.date()][0]):
            best[loc.date()] = r
    return best

def f(tenths): return tenths * 18 + 3200  # tenths of a degree C -> hundredths of a degree F

def observe(rows):
    """Airport readings -> {date: [low, high, night rain, day rain]}, over the forecast's own hours."""
    temps, hourly, mx, mn, skies, seen = {}, {}, {}, {}, {}, {}
    for t, metar in rows:
        body = metar.split(' RMK ')[0].split(' ')
        for w in body:
            if not re.fullmatch(r'[-+]?(TS|SH|FZ|RA|SN|DZ|PL|SG|GS|GR|IC|UP)+', w): continue
            k = seen.setdefault(half(t.replace(minute=0) + H), set())
            if 'TS' in w: k.add('t')
            if 'RA' in w or 'DZ' in w: k.add('i' if 'FZ' in w else 'r')
            if 'SN' in w or 'SG' in w: k.add('s')
            if 'PL' in w or 'IC' in w: k.add('i')
        rmk = metar.split(' RMK ', 1)[1] if ' RMK ' in metar else ''
        g = re.search(r'\bT([01])(\d{3})[01]\d{3}\b', rmk)
        if g: temps[t] = f((-1 if g[1] == '1' else 1) * int(g[2]))
        if t.minute != 53: continue  # the hourly report; a special one just after it starts the next hour's rain
        end = t.replace(minute=0) + H
        c = [COVER[g[0]] for g in (re.match('CLR|SKC|FEW|SCT|BKN|OVC|VV', w) for w in body) if g]
        if c: skies[end] = max(c)
        r = re.search(r'\bP(\d{4})\b', rmk)
        if 'PNO' not in rmk and 'AO2' in rmk: hourly[end] = int(r[1]) if r else 0
        if end.hour % 6 == 0:
            for k, d in (('1', mx), ('2', mn)):
                g = re.search(r' ' + k + r'([01])(\d{3})(?= |$)', rmk)
                if g: d[end] = f((-1 if g[1] == '1' else 1) * int(g[2]))
    out = {}
    if not temps: return out
    d, stop = min(temps).date(), max(temps)
    def extreme(a, b, groups, sign):
        ins = [v for t, v in temps.items() if a <= t <= b]
        hrs = {t.replace(minute=0) for t in temps if a <= t <= b and t.minute >= 50}
        if len(hrs) < (b - a) / H - 2: return None
        best = max(v * sign for v in ins)
        for e, v in groups.items():
            s = e - 6 * H
            if e <= a or s >= b: continue
            spill = [w * sign for t, w in temps.items() if s - H / 6 <= t <= e and not a <= t <= b]
            # A six-hour extreme that reaches outside the window counts only if the extra hours can't own it.
            if (s >= a and e <= b) or (spill and max(spill) < best): best = max(best, v * sign)
        return (best * sign + 50) // 100
    def rain(end):
        hs = [hourly.get(end - k * H) for k in range(12)]
        return None if None in hs else sum(hs)
    def sky(d, i):
        end = datetime(d.year, d.month, d.day) + (12 + 12 * i) * H
        c = [skies[end - k * H] for k in range(12) if end - k * H in skies]
        return str(mean(c)) + falls(seen.get((d, i), set())) if len(c) >= 10 else None
    while datetime(d.year, d.month, d.day) + 14 * H <= stop + H / 6:
        m = datetime(d.year, d.month, d.day)
        o = [extreme(m + H, m + 14 * H, mn, -1), None, rain(m + 12 * H), None, sky(d, 0), None]
        if m + 25 * H <= stop + H / 6:
            o[1] = extreme(m + 13 * H, m + 25 * H, mx, 1)
            o[3] = rain(m + 24 * H)
            o[5] = sky(d, 1)
        out[d] = o
        d += timedelta(days=1)
    return out

def s(v): return '' if v is None else str(v)

if __name__ == '__main__':
    pfm, obs, dest = sys.argv[1:]
    prods = [p for n in sorted(glob.glob(pfm + '/*.txt')) for p in open(n, errors='replace').read().split('\x01')]
    fc = pick_evening(prods)
    ob = observe([(datetime.strptime(r['valid'], '%Y-%m-%d %H:%M'), r['metar']) for r in csv.DictReader(open(obs))])
    os.makedirs(dest, exist_ok=True)
    with open(dest + '/forecasts.csv', 'w') as o:
        for d in sorted(fc):
            for t, v in sorted(fc[d][1].items()):
                if 1 <= (t - d).days <= 7: o.write(f"{d},{fc[d][0]:%Y-%m-%dT%H:%M},{t},{','.join(map(s, v))}\n")
    with open(dest + '/actuals.csv', 'w') as o:
        for d, v in sorted(ob.items()):
            if any(x is not None for x in v): o.write(f"{d},{','.join(map(s, v))}\n")
    print(len(prods), 'products,', len(fc), 'evenings,', len(ob), 'days')
