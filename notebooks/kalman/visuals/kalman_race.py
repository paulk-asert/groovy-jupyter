# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.

# Draws the kart race GIF (needs Pillow; Menlo font on macOS, else a default font):
# python3 kalman_race.py kalman-data.json kalman_race.gif

import json, math, sys
from PIL import Image, ImageDraw, ImageFont

d = json.load(open(sys.argv[1]))['kart']
out = sys.argv[2]

W, H = 600, 400
SS = 2                      # draw at 2x, then shrink, for smooth edges
FPS_GAME = 3                # frames per second of the lap
FRAME_MS = 80
ZOOM = 2.6                  # screen pixels per track pixel in the chase view
ROAD_W = 16                 # track pixels

BG = (18, 22, 38)
ROAD = (46, 54, 82)
KERB = (60, 70, 104)
GRID = (27, 32, 52)
TEXT = (225, 230, 240)
DIM = (140, 150, 175)
BLIP = (158, 202, 225)
KART = (255, 214, 64)
LIN = (240, 120, 30)
UNS = (165, 150, 255)
WARN = (255, 255, 255)

lap, circuit, blips, lin, uns = d['lap'], d['circuit'], d['blips'], d['linear'], d['unscented']
turns = d['turns']
end_t = circuit[-1]['t']

def font(size, bold=False):
    try:
        return ImageFont.truetype('/System/Library/Fonts/Menlo.ttc', int(size * SS), index=1 if bold else 0)
    except Exception:
        return ImageFont.load_default()

F_TITLE, F_HUD, F_SMALL = font(18, True), font(13, True), font(10.5)

def at(track, t):
    """position along a once-a-second track at time t, straight between estimates"""
    i = min(int(t), len(track) - 2)
    f = t - i
    a, b = track[i], track[i + 1]
    return a['x'] + (b['x'] - a['x']) * f, a['y'] + (b['y'] - a['y']) * f

def truth_at(t):
    i = min(int(round(t * 10)), len(lap) - 1)
    return lap[i]['x'], lap[i]['y']

def running_rms(track, t):
    n = int(t) + 1
    return math.sqrt(sum((track[i]['x'] - circuit[i]['x']) ** 2 + (track[i]['y'] - circuit[i]['y']) ** 2 for i in range(n)) / n)

def blend(c, a, bg=BG):
    return tuple(int(bg[k] + (c[k] - bg[k]) * a) for k in range(3))

# minimap geometry
xs, ys = [p['x'] for p in lap], [p['y'] for p in lap]
mx0, mx1, my0, my1 = min(xs), max(xs), min(ys), max(ys)
MW, MH = 120, 96
MX, MY = W - MW - 14, H - MH - 14
ms = min((MW - 16) / (mx1 - mx0), (MH - 16) / (my1 - my0))
def mxy(x, y):
    return ((MX + 8 + (x - mx0) * ms + (MW - 16 - (mx1 - mx0) * ms) / 2) * SS,
            (MY + 8 + (my1 - y) * ms + (MH - 16 - (my1 - my0) * ms) / 2) * SS)

frames = []
steps = int(end_t * FPS_GAME)
cam = None
for s in range(steps + 1):
    t = s / FPS_GAME
    kx, ky = truth_at(t)
    cam = (kx, ky) if cam is None else (cam[0] + (kx - cam[0]) * 0.5, cam[1] + (ky - cam[1]) * 0.5)
    cx, cy = cam
    def sxy(x, y):
        return ((W / 2 + (x - cx) * ZOOM) * SS, (H / 2 + 20 - (y - cy) * ZOOM) * SS)

    im = Image.new('RGB', (W * SS, H * SS), BG)
    dr = ImageDraw.Draw(im)
    # world grid, so the ground moves past
    step = 100000
    gx = math.floor((cx - W / 2 / ZOOM) / step) * step
    while gx < cx + W / 2 / ZOOM:
        x, _ = sxy(gx, 0)
        dr.line([(x, 0), (x, H * SS)], fill=GRID, width=SS)
        gx += step
    gy = math.floor((cy - H / 2 / ZOOM) / step) * step
    while gy < cy + H / 2 / ZOOM + step:
        _, y = sxy(0, gy)
        dr.line([(0, y), (W * SS, y)], fill=GRID, width=SS)
        gy += step
    # road: kerb then tarmac, stamped as discs so the curves stay smooth
    near = [p for p in lap if abs(p['x'] - cx) < W / ZOOM and abs(p['y'] - cy) < H / ZOOM]
    for colour, half in ((KERB, ROAD_W / 2 + 1.2), (ROAD, ROAD_W / 2)):
        r = half * ZOOM * SS
        for p in near:
            x, y = sxy(p['x'], p['y'])
            dr.ellipse([x - r, y - r, x + r, y + r], fill=colour)
    def dot(x, y, r, colour, outline=None):
        px, py = sxy(x, y)
        dr.ellipse([px - r * SS, py - r * SS, px + r * SS, py + r * SS], fill=colour,
                   outline=outline, width=2 * SS if outline else 0)
    # sightings flash up once a second, then fade over 4 seconds
    for b in blips:
        age = t - b['t']
        if 0 <= age < 4:
            dot(b['x'], b['y'], 6 if age < 0.3 else 4, blend(BLIP, 1 - age / 4, ROAD))
    # trails: the last 6 seconds of each filter's estimates
    for track, colour in ((lin, LIN), (uns, UNS)):
        pts = [(track[i]['x'], track[i]['y']) for i in range(max(0, int(t) - 6), int(t) + 1)] + [at(track, t)]
        for k in range(len(pts) - 1):
            dr.line([sxy(*pts[k]), sxy(*pts[k + 1])], fill=blend(colour, (k + 1) / len(pts), ROAD), width=4 * SS)
    dot(*at(lin, t), 8, LIN, outline=BG)
    dot(*at(uns, t), 8, UNS, outline=BG)
    dot(kx, ky, 7, KART, outline=BG)

    # minimap
    dr.rounded_rectangle([MX * SS, MY * SS, (MX + MW) * SS, (MY + MH) * SS], radius=8 * SS, fill=(12, 15, 28), outline=KERB, width=SS)
    dr.line([mxy(p['x'], p['y']) for p in lap], fill=KERB, width=3 * SS)
    for (x, y), colour in ((at(lin, t), LIN), (at(uns, t), UNS), ((kx, ky), KART)):
        px, py = mxy(x, y)
        dr.ellipse([px - 3 * SS, py - 3 * SS, px + 3 * SS, py + 3 * SS], fill=colour)

    # heads-up display
    dr.rectangle([0, 0, W * SS, 70 * SS], fill=(12, 15, 28))
    dr.text((22 * SS, 12 * SS), 'MOLE KARTS', font=F_TITLE, fill=TEXT)
    turning = any(tr['from'] < t <= tr['to'] for tr in turns)
    dr.text(((W - 250) * SS, 15 * SS), f'LAP  {int(t) // 60}:{int(t) % 60:02d}', font=F_HUD, fill=TEXT)
    dr.text(((W - 120) * SS, 15 * SS), 'TURNING' if turning else 'STRAIGHT', font=F_HUD, fill=WARN if turning else DIM)
    lx = 22
    for label, colour in (('yellow kart', KART), ('sightings', BLIP),
                          (f'linear filter {running_rms(lin, t):4.1f} px', LIN),
                          (f'unscented {running_rms(uns, t):4.1f} px', UNS)):
        y = 50
        dr.ellipse([lx * SS, (y - 5) * SS, (lx + 10) * SS, (y + 5) * SS], fill=colour)
        dr.text(((lx + 16) * SS, (y - 8) * SS), label, font=F_SMALL, fill=TEXT)
        lx += 16 + int(dr.textlength(label, font=F_SMALL) / SS) + 16
    frames.append(im)

small = [f.resize((W, H), Image.LANCZOS) for f in frames]
keys = [TEXT, DIM, BLIP, KART, LIN, UNS, WARN, KERB, ROAD]
cols = {BG, ROAD, KERB, GRID, (12, 15, 28)}
for base in (BG, ROAD, (12, 15, 28)):
    for c in keys:
        for a in (0.12, 0.25, 0.4, 0.55, 0.7, 0.85, 1.0):
            cols.add(blend(c, a, base))
cols = sorted(cols)[:256]
pal = Image.new('P', (1, 1))
flat = [v for c in cols for v in c]
pal.putpalette(flat + flat[:3] * (256 - len(cols)))
palette = pal
print(len(cols), 'palette colours')
q = [f.quantize(palette=palette, dither=Image.Dither.NONE) for f in small]
durations = [FRAME_MS] * len(q)
durations[-1] = 3000
q[0].save(out, save_all=True, append_images=q[1:], duration=durations, loop=0, optimize=True, disposal=1)
small[-1].save(out.replace('.gif', '-last.png'))
small[len(small) // 3].save(out.replace('.gif', '-mid.png'))
print(len(q), 'frames')
