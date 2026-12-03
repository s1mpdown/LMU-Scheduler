package main

import (
	"image"
	"image/color"
	"testing"
)

func TestLayoutKeyOf(t *testing.T) {
	cases := map[string]string{
		"Silverstone (WEC)": "silverstone",
		"Silverstone 2025":  "silverstone",
		"Fuji Wec 2023":     "fuji",
		"Interlagos 2024":   "interlagos",
		"Paul Ricard 2025":  "paul_ricard",
		"Portimao Wec 2023": "portimao",
		"Road Atlanta 2026": "road_atlanta",
		"Sebring":           "sebring",
		"Imola":             "imola",
	}
	for in, want := range cases {
		if got := layoutKeyOf(in); got != want {
			t.Errorf("layoutKeyOf(%q) = %q, want %q", in, got, want)
		}
	}
}

// TestComposeSplitImage renders the split from synthetic sources and
// checks the three regions: car on the left, dark panel on the
// right, white slash on the boundary, layout art visible right of
// the slash. The synthetic layout is a code-test fixture only.
// (Real layout art ships since v1.4 for Silverstone and Daytona —
// see TestLayoutRegistration in tracker_test.go.)
func TestComposeSplitImage(t *testing.T) {
	car := image.NewRGBA(image.Rect(0, 0, 200, 100))
	red := color.RGBA{0xC0, 0x20, 0x20, 0xFF}
	for y := 0; y < 100; y++ {
		for x := 0; x < 200; x++ {
			car.Set(x, y, red)
		}
	}
	layout := image.NewRGBA(image.Rect(0, 0, 100, 100))
	white := color.RGBA{0xFF, 0xFF, 0xFF, 0xFF}
	for i := 0; i < 100; i++ { // a square outline
		layout.Set(i, 0, white)
		layout.Set(i, 99, white)
		layout.Set(0, i, white)
		layout.Set(99, i, white)
	}

	const w, h = 400, 200
	out := composeSplitImage(car, layout, w, h)
	if out.Bounds().Dx() != w || out.Bounds().Dy() != h {
		t.Fatalf("size = %v, want %dx%d", out.Bounds(), w, h)
	}
	near := func(c color.Color, r, g, b uint32) bool {
		cr, cg, cb, _ := c.RGBA()
		return absDiff(cr, r) < 3000 && absDiff(cg, g) < 3000 && absDiff(cb, b) < 3000
	}
	// Left edge: car colour.
	if !near(out.At(4, 100), 0xC0*0x101, 0x20*0x101, 0x20*0x101) {
		t.Errorf("left pixel = %v, want car red", out.At(4, 100))
	}
	// Far right: panel colour (outside the layout's box).
	if !near(out.At(396, 100), 0x0D*0x101, 0x11*0x101, 0x17*0x101) {
		t.Errorf("right pixel = %v, want panel colour", out.At(396, 100))
	}
	// Mid-height boundary (x ≈ 0.51·w = 204): white slash core.
	if !near(out.At(204, 100), 0xFFFF, 0xFFFF, 0xFFFF) {
		t.Errorf("slash pixel = %v, want white", out.At(204, 100))
	}
	// The layout's white outline must appear right of the slash.
	found := false
	for y := 0; y < h && !found; y++ {
		for x := 220; x < w; x++ {
			if near(out.At(x, y), 0xFFFF, 0xFFFF, 0xFFFF) {
				found = true
				break
			}
		}
	}
	if !found {
		t.Error("no layout pixels found right of the slash")
	}
	// Tracks with no bundled layout still miss, so their cards fall
	// back to the full photo. (Silverstone/Daytona resolve since
	// v1.4 — tracker_test.go.)
	for _, tr := range []string{"Sebring", "Fuji Wec 2023", "Paul Ricard 2025"} {
		if img := layoutImage(tr); img != nil {
			t.Errorf("layoutImage(%q) = non-nil, want nil (no layout bundled)", tr)
		}
	}
}

func absDiff(a, b uint32) uint32 {
	if a > b {
		return a - b
	}
	return b - a
}
