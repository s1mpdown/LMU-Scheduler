#!/usr/bin/env python3
"""Render track-layout art + tracker outline data from the JETT Garage
trackmap outlines (v1.8).

Source of truth: ~/workspace/lmu-builder-repo/<track>_outline.json —
GPS-derived centrelines captured by the Garage's outline learner from
Ari's own laps (Silverstone), and the Daytona centreline he traced.
These are rendered AS-IS: no outline is ever redrawn, smoothed into a
different shape, or invented here. Tracks without a Garage outline
get nothing — their cards keep the full car photo.

Outputs per track:
  assets-img/layouts/<key>.png            master layout art
  assets-img/outlines/<key>.json          master tracker data
  android/app/src/main/res/drawable-nodpi/layout_<key>.png
  android/app/src/main/assets/outlines/<key>.json
  windows/assets/layouts/<key>.png
  windows/assets/outlines/<key>.json

Layout PNG: light line (#E9EEF5) on transparency, north-up (the
Garage's own render convention: screen y = maxY - world y), closed
loop, 6% padding, longest side 960 px, supersampled 3x for
anti-aliasing.

Tracker JSON: points normalised into "unit space" — x in [0,1],
y in [0, boundsH/boundsW] with y already flipped to screen
orientation (down = south), so Euclidean distances in this space are
proportional to real metres and both clients share identical math.
`lap_ms` is Ari's real-time lap for the ambient tracker loop
(Silverstone 2:01 = 121000, his call); tracks without one fall back
to the clients' default.
"""
import json
import math
import os
import sys

from PIL import Image, ImageDraw

GARAGE = os.path.expanduser("~/workspace/lmu-builder-repo")
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

TRACKS = {
    "silverstone": {"lap_ms": 121000},
    "daytona": {},
}

LINE = (233, 238, 245, 255)  # #E9EEF5
LONG_SIDE = 960
PAD_FRAC = 0.06
SS = 3  # supersample factor


def load_points(key):
    with open(os.path.join(GARAGE, f"{key}_outline.json")) as f:
        raw = json.load(f)
    pts = [(float(p[0]), float(p[1])) for p in raw]
    if len(pts) < 10:
        raise ValueError(f"{key}: only {len(pts)} points")
    return pts


def render_layout(pts, path):
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    minx, maxx, miny, maxy = min(xs), max(xs), min(ys), max(ys)
    bw, bh = maxx - minx, maxy - miny
    scale = LONG_SIDE / max(bw, bh)
    w = max(2, round(bw * scale))
    h = max(2, round(bh * scale))
    pad = round(LONG_SIDE * PAD_FRAC)
    W, H = (w + 2 * pad) * SS, (h + 2 * pad) * SS
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    sp = [((x - minx) * scale * SS + pad * SS,
           (maxy - y) * scale * SS + pad * SS) for x, y in pts]
    width = max(2, round(LONG_SIDE * 0.011)) * SS
    d.line(sp + [sp[0]], fill=LINE, width=width, joint="curve")
    # Round caps on the closing joint.
    r = width / 2
    d.ellipse([sp[0][0] - r, sp[0][1] - r, sp[0][0] + r, sp[0][1] + r], fill=LINE)
    img = img.resize((W // SS, H // SS), Image.LANCZOS)
    img.save(path)
    return img.size


def outline_json(pts, meta):
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    minx, maxx, miny, maxy = min(xs), max(xs), min(ys), max(ys)
    bw, bh = maxx - minx, maxy - miny
    norm = [[round((x - minx) / bw, 5), round((maxy - y) / bw, 5)] for x, y in pts]
    out = {"points": norm}
    if "lap_ms" in meta:
        out["lap_ms"] = meta["lap_ms"]
    # Total lap length in unit space (informational; clients recompute).
    total = 0.0
    for i in range(len(norm)):
        a, b = norm[i], norm[(i + 1) % len(norm)]
        total += math.hypot(b[0] - a[0], b[1] - a[1])
    out["lap_units"] = round(total, 4)
    return out


def main():
    outs = {
        "layout_master": os.path.join(ROOT, "assets-img", "layouts"),
        "outline_master": os.path.join(ROOT, "assets-img", "outlines"),
        "layout_android": os.path.join(
            ROOT, "android/app/src/main/res/drawable-nodpi"),
        "outline_android": os.path.join(
            ROOT, "android/app/src/main/assets/outlines"),
        "layout_windows": os.path.join(ROOT, "windows/assets/layouts"),
        "outline_windows": os.path.join(ROOT, "windows/assets/outlines"),
    }
    for d in outs.values():
        os.makedirs(d, exist_ok=True)
    for key, meta in TRACKS.items():
        pts = load_points(key)
        size = render_layout(pts, os.path.join(outs["layout_master"], f"{key}.png"))
        render_layout(pts, os.path.join(outs["layout_android"], f"layout_{key}.png"))
        render_layout(pts, os.path.join(outs["layout_windows"], f"{key}.png"))
        data = outline_json(pts, meta)
        for d in (outs["outline_master"], outs["outline_android"],
                  outs["outline_windows"]):
            with open(os.path.join(d, f"{key}.json"), "w") as f:
                json.dump(data, f, separators=(",", ":"))
        print(f"{key}: {len(pts)} pts, layout {size[0]}x{size[1]}, "
              f"lap_units={data['lap_units']}")


if __name__ == "__main__":
    sys.exit(main())
