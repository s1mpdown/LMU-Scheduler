//go:build windows

package main

// Conversion of composed photos to walk bitmaps, cached for the life
// of the process (the pool is small and the sizes are fixed).

import (
	"fmt"
	"sync"

	"github.com/lxn/walk"
)

var (
	bitmapCacheMu sync.Mutex
	bitmapCache   = map[string]*walk.Bitmap{}
)

// photoBitmap returns the photo centre-cropped and scaled to exactly
// w×h pixels. With scrim=true a dark gradient is baked in (light at the
// top, near-opaque at the bottom) so white text stays readable over
// the photo — the pinned card paints its text directly over this.
func photoBitmap(file string, w, h int, scrim bool) *walk.Bitmap {
	key := fmt.Sprintf("%s|%dx%d|%v", file, w, h, scrim)
	bitmapCacheMu.Lock()
	defer bitmapCacheMu.Unlock()
	if b, ok := bitmapCache[key]; ok {
		return b
	}
	img := composePhoto(file, w, h, scrim)
	if img == nil {
		return nil
	}
	bmp, err := walk.NewBitmapFromImage(img)
	if err != nil {
		return nil
	}
	bitmapCache[key] = bmp
	return bmp
}

// splitPhotoBitmap returns the v1.3 split-photo bitmap (car | "/" |
// track layout) at exactly w×h, or nil when the race's track has no
// bundled layout — the caller then falls back to photoBitmap.
func splitPhotoBitmap(file, track string, w, h int) *walk.Bitmap {
	key := fmt.Sprintf("split|%s|%s|%dx%d", file, track, w, h)
	bitmapCacheMu.Lock()
	defer bitmapCacheMu.Unlock()
	if b, ok := bitmapCache[key]; ok {
		return b
	}
	img := composeSplitPhoto(file, track, w, h)
	if img == nil {
		return nil
	}
	bmp, err := walk.NewBitmapFromImage(img)
	if err != nil {
		return nil
	}
	bitmapCache[key] = bmp
	return bmp
}

// trackerFrameBitmap renders one Special-tracker frame for a race
// at the given moment's wall-clock phase (the panel strip; frames
// are NOT cached — the phase moves every second — and the caller
// owns and disposes the returned bitmap). Nil when the race's
// track has no bundled outline.
func trackerFrameBitmap(r Race, w, h int, nowMs int64) *walk.Bitmap {
	o := loadOutline(r.Track)
	if o == nil {
		return nil
	}
	img := renderTrackerImage(o, trackerPhase(r, o, nowMs), w, h, false)
	bmp, err := walk.NewBitmapFromImage(img)
	if err != nil {
		return nil
	}
	return bmp
}
