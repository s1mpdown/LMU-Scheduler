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
// All photos are Wikimedia Commons, credited in assets-img/credits.json
// and the Android app's assets/IMAGE_CREDITS.txt.

import (
	"bytes"
	"embed"
	"image"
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
