package main

// Photo selection — TITLE-FIRST, a direct port of the Android app's
// util/ClassImage.kt (Ari's rule, v1.1):
//
// 1. If the series title names a car/marque (McLaren, Porsche, Toyota…),
//    the photo MUST be that marque's car, preferring the class the
//    series runs. A named marque we actually have is never substituted —
//    the v1.0 regression was "Logitech McLaren G Challenge" wearing a
//    Toyota Hypercar (wrong marque AND wrong class).
// 2. Otherwise the photo comes from the pool of the class(es) the series
//    runs, rotating deterministically by series-name hash (Java
//    hashCode, so this app picks the same photo as the phone) — callers
//    pass the previous card's photo as avoid so neighbours never repeat.
//
// All photos are in-game renders from RaceControl's LiveryHub
// (v1.3, per the project owner's decision), composited onto a
// consistent studio backdrop and credited in assets-img/credits.json
// and the Android app's assets/IMAGE_CREDITS.txt.

import (
	"bytes"
	"embed"
	"image"
	"image/color"
	"image/jpeg"
	_ "image/png"
	"math"
	"strings"

	"golang.org/x/image/draw"
)

//go:embed assets/photos
var photosFS embed.FS

//go:embed assets/icon.png
var iconPNG []byte

const (
	classHypercar = "HYPERCAR"
	classLMGT3    = "LMGT3"
	classLMP2     = "LMP2"
	classLMP3     = "LMP3"
	classGTE      = "GTE"
)

type photo struct {
	file   string // base name under assets/photos, no extension
	marque string // "" = unbranded (Oreca LMP2s)
	class  string
}

func ph(file, marque, class string) photo { return photo{file, marque, class} }

var photoPool = []photo{
	// ---- Hypercar ----
	ph("hyp_toyota", "toyota", classHypercar),
	ph("hyp_ferrari", "ferrari", classHypercar),
	ph("hyp_peugeot", "peugeot", classHypercar),
	ph("hyp_cadillac", "cadillac", classHypercar),
	ph("hyp_alpine", "alpine", classHypercar),
	ph("hyp_bmw", "bmw", classHypercar),
	ph("hypercar", "porsche", classHypercar), // 963
	// ---- LMGT3 ----
	ph("lmgt3", "mercedes", classLMGT3), // AMG GT3
	ph("gt3_porsche", "porsche", classLMGT3),
	ph("gt3_ferrari", "ferrari", classLMGT3),
	ph("gt3_lexus", "lexus", classLMGT3),
	ph("gt3_mclaren", "mclaren", classLMGT3),
	ph("gt3_bmw", "bmw", classLMGT3),
	ph("gt3_lambo", "lamborghini", classLMGT3),
	ph("gt3_aston", "aston", classLMGT3),
	ph("gt3_ford", "ford", classLMGT3),
	ph("gt3_corvette", "corvette", classLMGT3),
	// ---- LMP2 (Oreca 07 is the only chassis) ----
	ph("lmp2", "", classLMP2),
	ph("lmp2_idec", "", classLMP2),
	ph("lmp2_united", "", classLMP2),
	// ---- LMP3 ----
	ph("lmp3", "duqueine", classLMP3),
	ph("lmp3_ligier", "ligier", classLMP3),
	ph("lmp3_ligier325", "ligier", classLMP3),
	ph("lmp3_ginetta", "ginetta", classLMP3),
	// ---- GTE ----
	ph("gte", "porsche", classGTE),
	ph("gte_ferrari", "ferrari", classGTE),
	ph("gte_aston", "aston", classGTE),
}

// gridPhoto: last-resort fallback — a multiclass grid shot.
var gridPhoto = ph("grid", "toyota", "GRID")

// marqueKeywords: title keywords → canonical marque id (ordered as the
// Android list; first match wins).
var marqueKeywords = []struct {
	id   string
	keys []string
}{
	{"mclaren", []string{"mclaren"}},
	{"mercedes", []string{"mercedes", "amg"}},
	{"lamborghini", []string{"lamborghini", "huracan", "huracán"}},
	{"corvette", []string{"corvette", "chevrolet"}},
	{"aston", []string{"aston"}},
	{"peugeot", []string{"peugeot"}},
	{"cadillac", []string{"cadillac"}},
	{"alpine", []string{"alpine"}},
	{"ginetta", []string{"ginetta"}},
	{"ligier", []string{"ligier"}},
	{"duqueine", []string{"duqueine"}},
	{"porsche", []string{"porsche"}},
	{"ferrari", []string{"ferrari"}},
	{"lexus", []string{"lexus"}},
	{"toyota", []string{"toyota"}},
	{"ford", []string{"ford", "mustang"}},
	{"bmw", []string{"bmw"}},
	{"audi", []string{"audi"}}, // named in some titles; no photo in pool → class pool
}

func marqueOf(text string) string {
	t := strings.ToLower(text)
	for _, m := range marqueKeywords {
		for _, k := range m.keys {
			if strings.Contains(t, k) {
				return m.id
			}
		}
	}
	return ""
}

// classesOf: classes the series runs, inferred from its title.
func classesOf(text, tier string) []string {
	t := strings.ToLower(text)
	switch {
	case strings.Contains(t, "lmp3"):
		return []string{classLMP3}
	case strings.Contains(t, "lmp2"):
		return []string{classLMP2}
	case strings.Contains(t, "lmgt3") || strings.Contains(t, "gt3"):
		return []string{classLMGT3}
	case strings.Contains(t, "gte"):
		return []string{classGTE}
	case strings.Contains(t, "hypercar") || strings.Contains(t, "wec-xperience"):
		return []string{classHypercar}
	case strings.Contains(t, "elms"):
		return []string{classLMP2, classLMP3, classLMGT3}
	case strings.Contains(t, "prototype"):
		return []string{classLMP2, classLMP3}
	case tier == tierSpecial:
		return []string{classHypercar, classLMGT3}
	default:
		return nil
	}
}

func pickPhoto(text, tier, avoidFile string) photo {
	classes := classesOf(text, tier)
	marque := marqueOf(text)
	if marque != "" {
		mine := []photo{}
		for _, p := range photoPool {
			if p.marque == marque {
				mine = append(mine, p)
			}
		}
		if len(mine) > 0 {
			// STRICT: a named marque we have is always the photo.
			// Prefer its car in the class the series runs.
			inClass := []photo{}
			for _, p := range mine {
				for _, c := range classes {
					if p.class == c {
						inClass = append(inClass, p)
					}
				}
			}
			if len(inClass) > 0 {
				return choosePhoto(inClass, text, avoidFile)
			}
			return choosePhoto(mine, text, avoidFile)
		}
		// Marque named but not photographed (e.g. Audi) → class pool.
	}
	pool := photoPool
	if len(classes) > 0 {
		pool = []photo{}
		for _, p := range photoPool {
			for _, c := range classes {
				if p.class == c {
					pool = append(pool, p)
				}
			}
		}
		if len(pool) == 0 {
			pool = photoPool
		}
	}
	return choosePhoto(pool, text, avoidFile)
}

// choosePhoto: deterministic rotation by title hash; never returns the
// avoided photo when the pool offers an alternative.
func choosePhoto(pool []photo, key, avoidFile string) photo {
	if len(pool) == 0 {
		return gridPhoto
	}
	idx := floorMod(javaHashCode(key), len(pool))
	if len(pool) > 1 && pool[idx].file == avoidFile {
		idx = (idx + 1) % len(pool)
	}
	return pool[idx]
}

// photoForRace: the card/widget photo for a race. Pass the previous
// card's photo file as avoid so neighbours never repeat an image.
func photoForRace(r Race, avoidFile string) photo {
	return pickPhoto(r.Series, r.Tier, avoidFile)
}

// ---- image composition ---------------------------------------------------------

func composePhoto(file string, w, h int, scrim bool) image.Image {
	f, err := photosFS.Open("assets/photos/" + file + ".jpg")
	if err != nil {
		return nil
	}
	defer f.Close()
	src, err := jpeg.Decode(f)
	if err != nil {
		return nil
	}
	// Centre-crop to the target aspect, then scale.
	sb := src.Bounds()
	sw, sh := sb.Dx(), sb.Dy()
	targetAspect := float64(w) / float64(h)
	srcAspect := float64(sw) / float64(sh)
	var crop image.Rectangle
	if srcAspect > targetAspect {
		cw := int(float64(sh) * targetAspect)
		x0 := sb.Min.X + (sw-cw)/2
		crop = image.Rect(x0, sb.Min.Y, x0+cw, sb.Min.Y+sh)
	} else {
		ch := int(float64(sw) / targetAspect)
		y0 := sb.Min.Y + (sh-ch)/2
		crop = image.Rect(sb.Min.X, y0, sb.Min.X+sw, y0+ch)
	}
	dst := image.NewRGBA(image.Rect(0, 0, w, h))
	draw.CatmullRom.Scale(dst, dst.Bounds(), src, crop, draw.Src, nil)
	if scrim {
		applyScrim(dst)
	}
	return dst
}

// applyScrim darkens the image with a bottom-weighted gradient:
// alpha ≈ 0.08 at the top rising to ≈ 0.88 at the bottom.
func applyScrim(img *image.RGBA) {
	b := img.Bounds()
	w, h := b.Dx(), b.Dy()
	for y := 0; y < h; y++ {
		t := float64(y) / float64(max(1, h-1))
		a := 0.08 + 0.80*math.Pow(t, 1.4)
		keep := 1 - a
		for x := 0; x < w; x++ {
			i := img.PixOffset(b.Min.X+x, b.Min.Y+y)
			img.Pix[i+0] = uint8(float64(img.Pix[i+0]) * keep)
			img.Pix[i+1] = uint8(float64(img.Pix[i+1]) * keep)
			img.Pix[i+2] = uint8(float64(img.Pix[i+2]) * keep)
		}
	}
}

// appIconImage decodes the suit-A logo and scales it to 256×256 for
// the tray/window icon.
func appIconImage() image.Image {
	img, _, err := image.Decode(bytes.NewReader(iconPNG))
	if err != nil {
		return nil
	}
	dst := image.NewRGBA(image.Rect(0, 0, 256, 256))
	draw.CatmullRom.Scale(dst, dst.Bounds(), img, img.Bounds(), draw.Src, nil)
	return dst
}

// blankImage is a 1×1 transparent image used as a defensive fallback.
func blankImage() image.Image {
	return image.NewRGBA(image.Rect(0, 0, 1, 1))
}

// ---- split-photo composition (v1.3) -------------------------------------------
//
// ONE photo area cut by a bold "/" diagonal: the LiveryHub car render
// on the left, the race's track layout (light line on a dark panel)
// on the right. Mirrors the Android app's util/SplitPhoto.kt — keep
// the geometry in step. Cards whose track has no bundled layout never
// call this (see tracklayout.go); they keep the full car photo.

var (
	splitPanelColour = image.NewUniform(color.RGBA{0x0D, 0x11, 0x17, 0xFF})
	splitEdgeColour  = color.RGBA{0x05, 0x07, 0x0A, 0xFF}
	splitSlashColour = color.RGBA{0xFF, 0xFF, 0xFF, 0xFF}
)

const (
	splitTopX     = 0.62 // boundary x at the top edge, fraction of width
	splitBotX     = 0.40 // boundary x at the bottom edge
	splitCarCtrX  = 0.36 // car photo centre, fraction of width
	splitEdgeHalf = 0.010
	splitCoreHalf = 0.0055
)

// splitBoundaryX is the x of the "/" boundary at row y of h.
func splitBoundaryX(y, h, w int) float64 {
	t := 0.0
	if h > 1 {
		t = float64(y) / float64(h-1)
	}
	return (splitTopX + (splitBotX-splitTopX)*t) * float64(w)
}

// composeSplitPhoto loads the car photo and the track's layout and
// composes the split. Returns nil when either is unavailable.
func composeSplitPhoto(file, track string, w, h int) image.Image {
	layout := layoutImage(track)
	if layout == nil {
		return nil
	}
	f, err := photosFS.Open("assets/photos/" + file + ".jpg")
	if err != nil {
		return nil
	}
	defer f.Close()
	src, err := jpeg.Decode(f)
	if err != nil {
		return nil
	}
	return composeSplitImage(src, layout, w, h)
}

// composeSplitImage is the pure composition (unit-testable without
// the embedded filesystems).
func composeSplitImage(car, layout image.Image, w, h int) *image.RGBA {
	dst := image.NewRGBA(image.Rect(0, 0, w, h))

	// 1. Car photo, cover-drawn, centre shifted into the left region.
	sb := car.Bounds()
	scale := math.Max(float64(w)/float64(sb.Dx()), float64(h)/float64(sb.Dy()))
	dw, dh := int(float64(sb.Dx())*scale+0.5), int(float64(sb.Dy())*scale+0.5)
	scaled := image.NewRGBA(image.Rect(0, 0, dw, dh))
	draw.CatmullRom.Scale(scaled, scaled.Bounds(), car, sb, draw.Src, nil)
	offX := int(splitCarCtrX*float64(w)) - dw/2
	offY := h/2 - dh/2
	draw.Draw(dst, image.Rect(offX, offY, offX+dw, offY+dh), scaled, image.Point{}, draw.Src)

	// 2. Right panel: every pixel right of the boundary.
	for y := 0; y < h; y++ {
		bx := int(splitBoundaryX(y, h, w) + 0.5)
		for x := bx; x < w; x++ {
			dst.Set(x, y, splitPanelColour)
		}
	}

	// 3. Layout, contained and padded in the wedge's box, clipped to
	// the wedge (never crossing the slash).
	lb := layout.Bounds()
	boxL := splitBotX*float64(w) + 0.06*float64(w)
	boxR := 0.97 * float64(w)
	boxT := 0.08 * float64(h)
	boxB := 0.92 * float64(h)
	lScale := math.Min((boxR-boxL)/float64(lb.Dx()), (boxB-boxT)/float64(lb.Dy()))
	lw, lh := int(float64(lb.Dx())*lScale+0.5), int(float64(lb.Dy())*lScale+0.5)
	if lw > 0 && lh > 0 {
		lScaled := image.NewRGBA(image.Rect(0, 0, lw, lh))
		draw.CatmullRom.Scale(lScaled, lScaled.Bounds(), layout, lb, draw.Src, nil)
		cx := (boxL+boxR)/2 + 0.03*float64(w)
		cy := (boxT + boxB) / 2
		lx0, ly0 := int(cx)-lw/2, int(cy)-lh/2
		for ly := 0; ly < lh; ly++ {
			y := ly0 + ly
			if y < 0 || y >= h {
				continue
			}
			bx := splitBoundaryX(y, h, w) + splitCoreHalf*float64(w)
			for lx := 0; lx < lw; lx++ {
				x := lx0 + lx
				if x < 0 || x >= w || float64(x) < bx {
					continue
				}
				// Alpha-over blend of the layout pixel.
				lr, lg, lbl, la := lScaled.At(lx, ly).RGBA()
				if la == 0 {
					continue
				}
				dr, dg, db, _ := dst.At(x, y).RGBA()
				a := float64(la) / 65535.0
				dst.Set(x, y, color.RGBA{
					uint8(((float64(lr) * a) + float64(dr)*(1-a)) / 257),
					uint8(((float64(lg) * a) + float64(dg)*(1-a)) / 257),
					uint8(((float64(lbl) * a) + float64(db)*(1-a)) / 257),
					0xFF,
				})
			}
		}
	}

	// 4. The bold "/" slash: dark edge under a white core.
	edgeHalf := splitEdgeHalf * float64(w)
	coreHalf := splitCoreHalf * float64(w)
	for y := 0; y < h; y++ {
		bx := splitBoundaryX(y, h, w)
		for x := int(bx - edgeHalf); x <= int(bx+edgeHalf); x++ {
			if x >= 0 && x < w {
				dst.Set(x, y, splitEdgeColour)
			}
		}
		for x := int(bx - coreHalf); x <= int(bx+coreHalf); x++ {
			if x >= 0 && x < w {
				dst.Set(x, y, splitSlashColour)
			}
		}
	}
	return dst
}
