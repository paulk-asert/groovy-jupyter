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

# Draws the turnip confidence circles: python3 kalman_confidence.py kalman-data.json kalman_confidence.svg

import json, math, sys

d = json.load(open(sys.argv[1]))['turnip']
out = sys.argv[2]

C = {'Truth': '#555555', 'Sightings': '#9ecae1', 'Linear filter': '#d95f02', 'Smoothed': '#1b9e77'}
K95 = math.sqrt(5.991)  # 95% of a 2D normal lies within this many standard deviations

W = 760
ML, MR = 52, 16
x0, x1, y0, y1 = -12, 520, -20, 150
S = (W - ML - MR) / (x1 - x0)
PH = (y1 - y0) * S          # panel plot height
TOP = 34                    # title room per panel
GAP = 26
LEG = 40
H = int(LEG + 2 * (TOP + PH + 30) + GAP)

def panel(oy, title, subtitle, track, colour):
    sx = lambda x: ML + (x - x0) * S
    sy = lambda y: oy + TOP + (y1 - y) * S
    o = []
    o.append(f'<text x="{ML}" y="{oy + 16}" class="t">{title}</text>')
    o.append(f'<text x="{ML}" y="{oy + 29}" class="s">{subtitle}</text>')
    # axes
    base = oy + TOP + PH
    o.append(f'<line x1="{ML}" y1="{base}" x2="{W - MR}" y2="{base}" class="ax"/>')
    o.append(f'<line x1="{ML}" y1="{oy + TOP}" x2="{ML}" y2="{base}" class="ax"/>')
    for gx in range(0, 501, 100):
        o.append(f'<line x1="{sx(gx):.1f}" y1="{base}" x2="{sx(gx):.1f}" y2="{base + 4}" class="ax"/>')
        o.append(f'<text x="{sx(gx):.1f}" y="{base + 16}" class="k" text-anchor="middle">{gx}</text>')
    for gy in range(0, 151, 50):
        o.append(f'<line x1="{ML - 4}" y1="{sy(gy):.1f}" x2="{ML}" y2="{sy(gy):.1f}" class="ax"/>')
        o.append(f'<text x="{ML - 7}" y="{sy(gy) + 3.5:.1f}" class="k" text-anchor="end">{gy}</text>')
    o.append(f'<text x="{W - MR}" y="{base + 28}" class="k" text-anchor="end">pixels</text>')
    # sightings
    for p in d['seen']:
        o.append(f'<circle cx="{sx(p["x"]):.1f}" cy="{sy(p["y"]):.1f}" r="2.6" fill="{C["Sightings"]}" fill-opacity="0.9"/>')
    # truth
    pts = ' '.join(f'{sx(p["x"]):.1f},{sy(p["y"]):.1f}' for p in d['truth'])
    o.append(f'<polyline points="{pts}" fill="none" stroke="{C["Truth"]}" stroke-width="1.6" stroke-dasharray="5 4"/>')
    # confidence circles, every half second
    for e in track[::5]:
        rx = K95 * math.sqrt(e['cxx']) * S
        ry = K95 * math.sqrt(e['cyy']) * S
        ang = -math.degrees(0.5 * math.atan2(2 * e['cxy'], e['cxx'] - e['cyy']))
        o.append(f'<ellipse cx="{sx(e["x"]):.1f}" cy="{sy(e["y"]):.1f}" rx="{rx:.2f}" ry="{ry:.2f}" '
                 f'transform="rotate({ang:.1f} {sx(e["x"]):.1f} {sy(e["y"]):.1f})" '
                 f'fill="{colour}" fill-opacity="0.14" stroke="{colour}" stroke-width="1.2"/>')
    # track
    pts = ' '.join(f'{sx(e["x"]):.1f},{sy(e["y"]):.1f}' for e in track)
    o.append(f'<polyline points="{pts}" fill="none" stroke="{colour}" stroke-width="2.2" stroke-linejoin="round"/>')
    return o

body = []
# legend
lx = ML
def leg(label, swatch, w):
    global lx
    body.append(swatch(lx))
    body.append(f'<text x="{lx + 22}" y="{20}" class="k">{label}</text>')
    lx += w
leg('Sightings', lambda x: f'<circle cx="{x + 8}" cy="16" r="3.5" fill="{C["Sightings"]}"/>', 92)
leg('Truth', lambda x: f'<line x1="{x}" y1="16" x2="{x + 16}" y2="16" stroke="{C["Truth"]}" stroke-width="1.6" stroke-dasharray="5 3"/>', 70)
leg('Linear filter', lambda x: f'<line x1="{x}" y1="16" x2="{x + 16}" y2="16" stroke="{C["Linear filter"]}" stroke-width="2.4"/>', 106)
leg('Smoothed', lambda x: f'<line x1="{x}" y1="16" x2="{x + 16}" y2="16" stroke="{C["Smoothed"]}" stroke-width="2.4"/>', 92)
leg('95% sure the turnip is inside (every half second)',
    lambda x: f'<circle cx="{x + 8}" cy="16" r="7" fill="#888" fill-opacity="0.15" stroke="#888" stroke-width="1.2"/>', 0)

body += panel(LEG, 'Live: what the filter is sure of as the turnip flies',
              'Each sighting shrinks the circle, from about 49 pixels across at the start to 10 at the end',
              d['filtered'], C['Linear filter'])
body += panel(LEG + TOP + PH + 30 + GAP, 'Replay: what the smoother is sure of, knowing every sighting',
              'Tightest in mid-flight, about 5 pixels across, where there are sightings on both sides',
              d['smoothed'], C['Smoothed'])

svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" font-family="Helvetica, Arial, sans-serif">
<!--
  Licensed to the Apache Software Foundation (ASF) under one or more contributor license agreements.
  See the NOTICE file distributed with this work for additional information regarding copyright ownership.
  The ASF licenses this file to you under the Apache License, Version 2.0 (the "License"); you may not use
  this file except in compliance with the License. You may obtain a copy of the License at
  http://www.apache.org/licenses/LICENSE-2.0
  Unless required by applicable law or agreed to in writing, software distributed under the License is
  distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and limitations under the License.
-->
<style>.t{{font-size:13px;font-weight:bold;fill:#222}}.s{{font-size:11px;fill:#555}}.k{{font-size:10.5px;fill:#444}}.ax{{stroke:#888;stroke-width:1}}</style>
<rect width="100%" height="100%" fill="#fff"/>
{chr(10).join(body)}
</svg>
'''
open(out, 'w').write(svg)
print(W, H)
