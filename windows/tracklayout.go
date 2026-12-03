package main

// Track-layout art for the split-photo cards — a direct port of
// the Android app's util/TrackLayout.kt; keep the two in step.
//
// A layout is a clean line rendering of a circuit, bundled as a
// light-line-on-transparent PNG named assets/layouts/<key>.png. A
// race whose track has a bundled layout gets the split card
// (composeSplitImage in photos.go); a track with none falls back
// to the full car photo — never an invented outline.
//
// v1.4: Silverstone and Daytona ship. Their source is the JETT
// Garage trackmap data (silverstone_outline.json /
// daytona_outline.json in the Garage repo): Silverstone's
// centreline is GPS-derived from Ari's own laps by the Garage's
// outline learner; Daytona's is the centreline he traced.
// assets-img/make_layouts.py renders the PNGs (and the tracker
// data in assets/outlines/) from those files unchanged in shape.
// Other tracks join as the Garage learner captures them.

import (
	"bytes"
	"embed"
	"image"
	"image/png"
	"regexp"
	"strings"
)

//go:embed assets/layouts
var layoutsFS embed.FS

var (
	reParens = regexp.MustCompile(`\(.*?\)`)
	reYear   = regexp.MustCompile(`\b(19|20)\d{2}\b`)
	reWec    = regexp.MustCompile(`\bwec\b`)
	reSep    = regexp.MustCompile(`[\s-]+`)
	reUnder  = regexp.MustCompile(`_+`)
)

// layoutKeyOf normalises a schedule track name to its layout key:
// "Silverstone (WEC)" → "silverstone", "Fuji Wec 2023" → "fuji",
// "Interlagos 2024" → "interlagos", "Paul Ricard 2025" →
// "paul_ricard".
func layoutKeyOf(track string) string {
	t := strings.ToLower(track)
	t = reParens.ReplaceAllString(t, " ")
	t = reYear.ReplaceAllString(t, " ")
	t = reWec.ReplaceAllString(t, " ")
	t = strings.TrimSpace(t)
	t = reSep.ReplaceAllString(t, "_")
	t = reUnder.ReplaceAllString(t, "_")
	key := strings.Trim(t, "_")
	// "Daytona International Speedway" and friends are the same
	// circuit the Garage outline covers.
	if strings.HasPrefix(key, "daytona") {
		return "daytona"
	}
	return key
}

// layoutImage decodes the bundled layout for a track, or returns nil
// when none is bundled (the card then uses the full car photo).
func layoutImage(track string) image.Image {
	key := layoutKeyOf(track)
	if key == "" {
		return nil
	}
	data, err := layoutsFS.ReadFile("assets/layouts/" + key + ".png")
	if err != nil {
		return nil
	}
	img, err := png.Decode(bytes.NewReader(data))
	if err != nil {
		return nil
	}
	return img
}
