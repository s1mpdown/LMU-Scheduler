package main

// The Special Event tracker (Windows v1.4) — a direct port of the
// Android app's util/Tracker.kt + util/TrackerRender.kt; keep the
// two in step.
//
// An outline is the JETT Garage trackmap centreline for a circuit
// (see tracklayout.go for provenance), normalised at asset prep by
// assets-img/make_layouts.py into "unit space": x in [0,1], y in
// [0, boundsH/boundsW], y already flipped to screen orientation
// (north up). Distances in this space are proportional to real
// metres, so arc-length math is honest. Bundled as
// assets/outlines/<key>.json: {"points": [[x,y],…], "lap_ms": …}.
//
// The tracker is AMBIENT: a marker lapping the outline at Ari's
// real pace (Silverstone: one lap per 2:01 of wall clock), its
// position a pure function of the clock — no live telemetry exists
// or is fetched; the fetcher and the no-profile doctrine are
// untouched.

import (
	"embed"
	"encoding/json"
	"image"
	"image/color"
	"math"
	"sync"
)

//go:embed assets/outlines
var outlinesFS embed.FS

// defaultLapMs: ambient lap duration for outlines whose asset
// names none (Ari's 2:01 is baked into Silverstone's asset).
const defaultLapMs = 120_000

// trackerWindowFraction: lap fraction visible across a frame's
// width — the "| ∆ |" zoom. The full circuit is never in frame.
const trackerWindowFraction = 0.12

var (
	trackerBg     = color.RGBA{0x0D, 0x11, 0x17, 0xFF}
	trackerLine   = color.RGBA{0xE9, 0xEE, 0xF5, 0xFF}
	trackerMarker = color.RGBA{0xBF, 0x5A, 0xF2, 0xFF} // Special purple
	trackerWhite  = color.RGBA{0xFF, 0xFF, 0xFF, 0xFF}
)

// Outline is a closed-loop centreline in unit space with its
// cumulative arc lengths precomputed.
type Outline struct {
	Key   string
	LapMs int64
	Pts   [][2]float64
	cum   []float64 // size len(Pts)+1
	Total float64   // total loop length, unit space
}

type outlineJSON struct {
	LapMs  int64        `json:"lap_ms"`
	Points [][2]float64 `json:"points"`
}

var (
	outlineMu    sync.Mutex
	outlineCache = map[string]*Outline{}
)

// loadOutline returns the bundled outline for a track name, or nil
// when none exists (the tracker surfaces then don't appear).
func loadOutline(track string) *Outline {
	key := layoutKeyOf(track)
	if key == "" {
		return nil
	}
	outlineMu.Lock()
	defer outlineMu.Unlock()
	if o, ok := outlineCache[key]; ok {
		return o
	}
	var parsed *Outline
	if data, err := outlinesFS.ReadFile("assets/outlines/" + key + ".json"); err == nil {
		var raw outlineJSON
		if json.Unmarshal(data, &raw) == nil && len(raw.Points) >= 10 {
			lap := raw.LapMs
			if lap <= 0 {
				lap = defaultLapMs
			}
			o := &Outline{Key: key, LapMs: lap, Pts: raw.Points}
			o.cum = make([]float64, len(o.Pts)+1)
			for i, p := range o.Pts {
				q := o.Pts[(i+1)%len(o.Pts)]
				o.cum[i+1] = o.cum[i] + math.Hypot(q[0]-p[0], q[1]-p[1])
			}
			o.Total = o.cum[len(o.Pts)]
			if o.Total > 0 {
				parsed = o
			}
		}
	}
	outlineCache[key] = parsed
	return parsed
}

// Sample returns the point and true heading (outline tangent,
// screen orientation) at arc-length fraction f of the loop.
func (o *Outline) Sample(f float64) (x, y, heading float64) {
	n := len(o.Pts)
	if n == 0 || o.Total <= 0 {
		return 0, 0, 0
	}
	t := math.Mod(f, 1.0)
	if t < 0 {
		t += 1.0
	}
	target := t * o.Total
	for i := 0; i < n; i++ {
		if o.cum[i+1] >= target {
			seg := o.cum[i+1] - o.cum[i]
			u := 0.0
			if seg > 0 {
				u = (target - o.cum[i]) / seg
			}
			a := o.Pts[i]
			b := o.Pts[(i+1)%n]
			dx, dy := b[0]-a[0], b[1]-a[1]
			return a[0] + dx*u, a[1] + dy*u, math.Atan2(dy, dx)
		}
	}
	p := o.Pts[0]
	return p[0], p[1], 0
}

// ---- tracker lifecycle ---------------------------------------------------------

type trackerState int

const (
	trackerCountdown trackerState = iota
	trackerLive
	trackerFinished
)

// trackerAnchor: the start the tracker anchors to — the seed's
// featured start when the event names one (the running Ari is
// entered in); otherwise the live start, else the next, else the
// last.
func trackerAnchor(r Race, nowMs int64) (int64, bool) {
	if r.FeaturedStartMs != 0 {
		return r.FeaturedStartMs, true
	}
	if s, ok := r.LiveStart(nowMs); ok {
		return s, true
	}
	if s, ok := r.NextStart(nowMs); ok {
		return s, true
	}
	return r.LastStart()
}

// trackerStateOf resolves the anchor and the lifecycle state for a
// race at nowMs; ok=false when the race has no starts at all.
func trackerStateOf(r Race, nowMs int64) (trackerState, int64, bool) {
	anchor, ok := trackerAnchor(r, nowMs)
	if !ok {
		return trackerCountdown, 0, false
	}
	switch {
	case nowMs < anchor:
		return trackerCountdown, anchor, true
	case nowMs < r.endOf(anchor):
		return trackerLive, anchor, true
	default:
		return trackerFinished, anchor, true
	}
}

// lapPhase: the lap fraction in [0,1) as a pure function of the
// wall clock. Laps align to the anchor — phase 0 at lights-out and
// every lapMs after (and continuous before the start, so the
// countdown state's marker is mid-lap, never reset). A finished
// event parks: phase 0, marker at the start/finish point.
func lapPhase(anchorMs, lapMs, nowMs int64, st trackerState) float64 {
	if st == trackerFinished || lapMs <= 0 {
		return 0
	}
	m := (nowMs - anchorMs) % lapMs
	if m < 0 {
		m += lapMs
	}
	return float64(m) / float64(lapMs)
}

// trackerPhase is lapPhase resolved through a race + outline.
func trackerPhase(r Race, o *Outline, nowMs int64) float64 {
	st, anchor, ok := trackerStateOf(r, nowMs)
	if !ok {
		return 0
	}
	return lapPhase(anchor, o.LapMs, nowMs, st)
}

// specialTrackerRace: the first Special (seed order) that can be
// tracked — bundled outline + an anchor start — or nil.
func specialTrackerRace(s *Schedule, nowMs int64) *Race {
	if s == nil {
		return nil
	}
	for i := range s.Specials {
		r := &s.Specials[i]
		if loadOutline(r.Track) == nil {
			continue
		}
		if _, ok := trackerAnchor(*r, nowMs); ok {
			return r
		}
	}
	return nil
}

// ---- frame rendering -----------------------------------------------------------

// renderTrackerImage draws one tracker frame: the zoomed
// follow-window with the ∆ marker pinned at the centre. With
// scrim=true the bottom-weighted readability gradient is baked in
// (the pinned card paints its text directly over the frame).
func renderTrackerImage(o *Outline, phase float64, w, h int, scrim bool) *image.RGBA {
	dst := image.NewRGBA(image.Rect(0, 0, w, h))
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			dst.SetRGBA(x, y, trackerBg)
		}
	}
	if o == nil || o.Total <= 0 || w <= 0 || h <= 0 {
		return dst
	}
	cx, cy, heading := o.Sample(phase)
	winW := trackerWindowFraction * o.Total
	scale := float64(w) / winW
	toPx := func(p [2]float64) (float64, float64) {
		return (p[0]-cx)*scale + float64(w)/2, (p[1]-cy)*scale + float64(h)/2
	}

	// The loop, as a thick polyline: a soft glow pass under an
	// opaque core pass.
	glowR := float64(h) * 0.055 / 2
	coreR := float64(h) * 0.026 / 2
	n := len(o.Pts)
	for pass := 0; pass < 2; pass++ {
		r := glowR
		if pass == 1 {
			r = coreR
		}
		for i := 0; i < n; i++ {
			ax, ay := toPx(o.Pts[i])
			bx, by := toPx(o.Pts[(i+1)%n])
			stampSegment(dst, ax, ay, bx, by, r, trackerLine, pass == 0)
		}
	}

	// The ∆ marker: a heading triangle pinned at the centre.
	mcx, mcy := float64(w)/2, float64(h)/2
	length := float64(h) * 0.17
	wid := float64(h) * 0.11
	dx, dy := math.Cos(heading), math.Sin(heading)
	tip := [2]float64{mcx + dx*length*0.62, mcy + dy*length*0.62}
	back := [2]float64{mcx - dx*length*0.38, mcy - dy*length*0.38}
	c1 := [2]float64{back[0] - dy*wid/2, back[1] + dx*wid/2}
	c2 := [2]float64{back[0] + dy*wid/2, back[1] - dx*wid/2}
	fillTriangle(dst, tip, c1, c2, trackerMarker)
	edgeR := math.Max(1.2, float64(h)*0.008/2+0.8)
	stampSegment(dst, tip[0], tip[1], c1[0], c1[1], edgeR, trackerWhite, false)
	stampSegment(dst, c1[0], c1[1], c2[0], c2[1], edgeR, trackerWhite, false)
	stampSegment(dst, c2[0], c2[1], tip[0], tip[1], edgeR, trackerWhite, false)

	if scrim {
		applyScrim(dst)
	}
	return dst
}

// stampSegment paints a thick line from (ax,ay) to (bx,by) by
// stamping filled discs along it. With blend=true the colour is
// alpha-blended at 60/255 (the glow pass); otherwise it overwrites.
func stampSegment(dst *image.RGBA, ax, ay, bx, by, r float64, col color.RGBA, blend bool) {
	steps := int(math.Hypot(bx-ax, by-ay)) + 1
	if steps < 1 {
		steps = 1
	}
	w, h := dst.Bounds().Dx(), dst.Bounds().Dy()
	for s := 0; s <= steps; s++ {
		t := float64(s) / float64(steps)
		x := ax + (bx-ax)*t
		y := ay + (by-ay)*t
		if x < -r-1 || y < -r-1 || x > float64(w)+r || y > float64(h)+r {
			continue
		}
		stampDisc(dst, x, y, r, col, blend)
	}
}

func stampDisc(dst *image.RGBA, cx, cy, r float64, col color.RGBA, blend bool) {
	w, h := dst.Bounds().Dx(), dst.Bounds().Dy()
	x0 := int(math.Floor(cx - r))
	x1 := int(math.Ceil(cx + r))
	y0 := int(math.Floor(cy - r))
	y1 := int(math.Ceil(cy + r))
	for y := y0; y <= y1; y++ {
		if y < 0 || y >= h {
			continue
		}
		for x := x0; x <= x1; x++ {
			if x < 0 || x >= w {
				continue
			}
			dx, dy := float64(x)-cx, float64(y)-cy
			if dx*dx+dy*dy > r*r {
				continue
			}
			if blend {
				// Glow: the line colour at ~24% over what's there.
				const a = 60.0 / 255.0
				dr, dg, db, _ := dst.At(x, y).RGBA()
				dst.SetRGBA(x, y, color.RGBA{
					uint8((float64(col.R)*a + float64(dr)/257*(1-a)) + 0.5),
					uint8((float64(col.G)*a + float64(dg)/257*(1-a)) + 0.5),
					uint8((float64(col.B)*a + float64(db)/257*(1-a)) + 0.5),
					0xFF,
				})
			} else {
				dst.SetRGBA(x, y, col)
			}
		}
	}
}

// fillTriangle fills the triangle (a,b,c) with col.
func fillTriangle(dst *image.RGBA, a, b, c [2]float64, col color.RGBA) {
	w, h := dst.Bounds().Dx(), dst.Bounds().Dy()
	minX := int(math.Floor(math.Min(a[0], math.Min(b[0], c[0]))))
	maxX := int(math.Ceil(math.Max(a[0], math.Max(b[0], c[0]))))
	minY := int(math.Floor(math.Min(a[1], math.Min(b[1], c[1]))))
	maxY := int(math.Ceil(math.Max(a[1], math.Max(b[1], c[1]))))
	sign := func(p, q, r [2]float64) float64 {
		return (p[0]-r[0])*(q[1]-r[1]) - (q[0]-r[0])*(p[1]-r[1])
	}
	for y := minY; y <= maxY; y++ {
		if y < 0 || y >= h {
			continue
		}
		for x := minX; x <= maxX; x++ {
			if x < 0 || x >= w {
				continue
			}
			p := [2]float64{float64(x), float64(y)}
			d1 := sign(p, a, b)
			d2 := sign(p, b, c)
			d3 := sign(p, c, a)
			neg := d1 < 0 || d2 < 0 || d3 < 0
			pos := d1 > 0 || d2 > 0 || d3 > 0
			if !(neg && pos) {
				dst.SetRGBA(x, y, col)
			}
		}
	}
}
