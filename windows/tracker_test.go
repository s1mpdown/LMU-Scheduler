package main

import (
	"math"
	"os"
	"testing"
	"time"
)

// TestLayoutRegistration: since v1.4 the split-photo layouts ship
// for the two tracks with JETT Garage outline data — Silverstone
// (GPS-derived from Ari's laps) and Daytona — rendered by
// assets-img/make_layouts.py. Both must resolve through the same
// registry the cards use; the outline data behind the tracker must
// load alongside.
func TestLayoutRegistration(t *testing.T) {
	for _, tr := range []string{"Silverstone (WEC)", "Silverstone 2025", "Daytona", "Daytona International Speedway"} {
		img := layoutImage(tr)
		if img == nil {
			t.Errorf("layoutImage(%q) = nil, want the bundled layout", tr)
			continue
		}
		b := img.Bounds()
		if b.Dx() < 100 || b.Dy() < 100 {
			t.Errorf("layoutImage(%q) bounds = %v, suspiciously small", tr, b)
		}
	}
	if o := loadOutline("Silverstone (WEC)"); o == nil {
		t.Error("loadOutline(Silverstone) = nil, want the tracker outline")
	}
	if o := loadOutline("Daytona"); o == nil {
		t.Error("loadOutline(Daytona) = nil, want the tracker outline")
	}
	if o := loadOutline("Sebring"); o != nil {
		t.Error("loadOutline(Sebring) = non-nil, want nil (no outline captured yet)")
	}
}

// TestOutlineSample checks the arc-length machinery against the
// real Silverstone outline: total length, wrap-around, endpoints
// and heading sanity.
func TestOutlineSample(t *testing.T) {
	o := loadOutline("Silverstone (WEC)")
	if o == nil {
		t.Fatal("silverstone outline missing")
	}
	if o.LapMs != 121_000 {
		t.Errorf("LapMs = %d, want 121000 (Ari's 2:01)", o.LapMs)
	}
	// Asset-prep measured the loop at 5.6893 unit lengths.
	if math.Abs(o.Total-5.6893) > 0.01 {
		t.Errorf("Total = %.4f, want ≈5.6893", o.Total)
	}
	x0, y0, _ := o.Sample(0)
	if x0 != o.Pts[0][0] || y0 != o.Pts[0][1] {
		t.Errorf("Sample(0) = (%v,%v), want first point %v", x0, y0, o.Pts[0])
	}
	// Wrap: phase 1.0 is phase 0.0.
	x1, y1, _ := o.Sample(1.0)
	if math.Abs(x1-x0) > 1e-9 || math.Abs(y1-y0) > 1e-9 {
		t.Errorf("Sample(1) = (%v,%v), want wrap to Sample(0)", x1, y1)
	}
	// Half a lap away the marker must be somewhere else, on the loop,
	// with a finite heading.
	xh, yh, hh := o.Sample(0.5)
	if math.IsNaN(hh) || math.IsInf(hh, 0) {
		t.Errorf("heading at 0.5 = %v", hh)
	}
	if math.Hypot(xh-x0, yh-y0) < 0.05 {
		t.Errorf("Sample(0.5) = (%v,%v) barely moved from Sample(0)", xh, yh)
	}
	// Every sample lies within the outline's bounds.
	for f := 0.0; f < 1.0; f += 0.037 {
		x, y, _ := o.Sample(f)
		if x < -0.001 || x > 1.001 || y < -0.001 || y > 1.7 {
			t.Fatalf("Sample(%v) = (%v,%v) outside the outline bounds", f, x, y)
		}
	}
	// Daytona names no lap time in its asset → the default applies.
	d := loadOutline("Daytona")
	if d == nil {
		t.Fatal("daytona outline missing")
	}
	if d.LapMs != defaultLapMs {
		t.Errorf("Daytona LapMs = %d, want default %d", d.LapMs, defaultLapMs)
	}
}

// TestLapPhaseMath pins the wall-clock lap math: laps align to the
// anchor, phase wraps in both directions, and a finished event
// parks at 0.
func TestLapPhaseMath(t *testing.T) {
	const anchor = int64(1_700_000_000_000)
	const lap = int64(121_000)
	cases := []struct {
		now  int64
		st   trackerState
		want float64
	}{
		{anchor, trackerCountdown, 0},
		{anchor + lap/2, trackerLive, 0.5},
		{anchor - lap/2, trackerCountdown, 0.5}, // continuous before the start
		{anchor + lap, trackerLive, 0},
		{anchor + 3*lap + lap/4, trackerLive, 0.25},
		{anchor + lap/3, trackerFinished, 0}, // parked, whatever the clock says
	}
	for _, c := range cases {
		if got := lapPhase(anchor, lap, c.now, c.st); math.Abs(got-c.want) > 1e-9 {
			t.Errorf("lapPhase(now=%d, st=%d) = %v, want %v", c.now, c.st, got, c.want)
		}
	}
}

// TestTrackerLifecycle drives the featured Silverstone event
// through its states with a synthetic clock.
func TestTrackerLifecycle(t *testing.T) {
	featured := time.Date(2026, 12, 6, 7, 0, 0, 0, time.UTC).UnixMilli() // 16:00 JST
	r := Race{
		Series: "6 Hours of Silverstone", Track: "Silverstone (WEC)",
		Tier: tierSpecial, DurationMin: 360,
		StartsMs:        []int64{featured - 25 * 3600_000, featured, featured + 5 * 3600_000},
		FeaturedStartMs: featured,
	}
	end := r.endOf(featured)

	// Before: countdown, anchored to the FEATURED start (not the
	// earlier/later runnings of the same event).
	st, anchor, ok := trackerStateOf(r, featured-3600_000)
	if !ok || st != trackerCountdown || anchor != featured {
		t.Fatalf("before: state=%v anchor=%d ok=%v", st, anchor, ok)
	}
	// During: live. Phase one minute in = 60 s of the 121 s lap.
	st, _, _ = trackerStateOf(r, featured+60_000)
	if st != trackerLive {
		t.Fatalf("during: state=%v, want live", st)
	}
	o := loadOutline("Silverstone (WEC)")
	if got := trackerPhase(r, o, featured+60_500); math.Abs(got-0.5) > 1e-9 {
		t.Errorf("phase at +60.5s = %v, want 0.5", got)
	}
	// After the end: finished, parked at phase 0.
	st, _, _ = trackerStateOf(r, end+1000)
	if st != trackerFinished {
		t.Fatalf("after: state=%v, want finished", st)
	}
	if got := trackerPhase(r, o, end+1000); got != 0 {
		t.Errorf("phase after finish = %v, want 0 (parked)", got)
	}
	// No featured start → anchor falls back to the next start.
	r2 := Race{Series: "X", StartsMs: []int64{featured + 7200_000}}
	if a, ok := trackerAnchor(r2, featured); !ok || a != featured+7200_000 {
		t.Errorf("fallback anchor = %d,%v", a, ok)
	}
}

// TestFeaturedStartParsed: the bundled seed names the featured
// start and the parser must surface it.
func TestFeaturedStartParsed(t *testing.T) {
	main, err := os.ReadFile("assets/schedule.json")
	if err != nil {
		t.Fatal(err)
	}
	seed, err := os.ReadFile("assets/specials_seed.json")
	if err != nil {
		t.Fatal(err)
	}
	s, err := ParseSchedule(main, seed)
	if err != nil {
		t.Fatal(err)
	}
	if len(s.Specials) != 1 {
		t.Fatalf("specials = %d", len(s.Specials))
	}
	want := time.Date(2026, 12, 6, 7, 0, 0, 0, time.UTC).UnixMilli()
	if got := s.Specials[0].FeaturedStartMs; got != want {
		t.Errorf("FeaturedStartMs = %d, want %d (2026-12-06T07:00Z)", got, want)
	}
}

// TestRenderTrackerFrame renders a real frame and checks the
// composition: marker colour at the centre (the ∆ is pinned
// there), line pixels present, background at the corners.
func TestRenderTrackerFrame(t *testing.T) {
	o := loadOutline("Silverstone (WEC)")
	if o == nil {
		t.Fatal("silverstone outline missing")
	}
	const w, h = 512, 341
	img := renderTrackerImage(o, 0.31, w, h, false)
	if img.Bounds().Dx() != w || img.Bounds().Dy() != h {
		t.Fatalf("frame size = %v, want %dx%d", img.Bounds(), w, h)
	}
	r, g, b, _ := img.At(w/2, h/2).RGBA()
	if uint8(r>>8) != trackerMarker.R || uint8(g>>8) != trackerMarker.G || uint8(b>>8) != trackerMarker.B {
		t.Errorf("centre pixel = (%d,%d,%d), want the marker colour %v",
			r>>8, g>>8, b>>8, trackerMarker)
	}
	linePx := 0
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			pr, pg, pb, _ := img.At(x, y).RGBA()
			if uint8(pr>>8) == trackerLine.R && uint8(pg>>8) == trackerLine.G && uint8(pb>>8) == trackerLine.B {
				linePx++
			}
		}
	}
	if linePx < 200 {
		t.Errorf("only %d pure line pixels in frame, want the circuit line clearly present", linePx)
	}
}
