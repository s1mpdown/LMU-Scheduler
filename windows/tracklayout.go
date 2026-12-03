package main

// Track-layout art for the v1.3 split-photo cards — a direct port of
// the Android app's util/TrackLayout.kt; keep the two in step.
//
// A layout is the game's own track-presentation outline for a
// circuit, bundled as a light-line-on-transparent PNG named
// assets/layouts/<key>.png. A race whose track has a bundled layout
// gets the split card (composeSplitImage in photos.go); a track with
// none falls back to the full car photo — never a hand-drawn or
// third-party-redrawn outline.
//
// v1.3 ships the registry and the compositor with NO layout assets:
// no publicly published game-presentation outline could be verified
// (the game's track maps live inside the game installation; the
// rf2-ui-images CDN the game art is served from publishes scenic
// event card art only). Dropping a verified <key>.png into
// assets/layouts lights the split up with no other code change.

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
	return strings.Trim(t, "_")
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
