//go:build windows

package main

// Desktop-pinned mode ("the Rainmeter thingy").
//
// The same compact looping card as the phone widget — Bronze → Silver
// → Gold slides with a background photo + baked-in scrim, a pinned
// clock, and a per-second countdown to the nearest enterable start —
// rendered as a DESKTOP-LAYER window:
//
//   - The window is reparented into the WorkerW window that Windows
//     creates behind the desktop icons (spawned via the classic
//     Progman 0x052C message — the technique Rainmeter-style tools
//     use). As a child of WorkerW it sits at the very bottom of the
//     z-order: it is visible only when the desktop itself is visible
//     and can NEVER appear above any application window.
//   - It is the structural opposite of an overlay: no WS_EX_TOPMOST
//     (explicitly cleared below for good measure), no hooks, no
//     injection, no interaction with any game or other app. It just
//     paints the public schedule on the wallpaper layer.
//   - Explorer restarts destroy WorkerW (and this window with it);
//     a watchdog in the per-second tick recreates it.
//
// Input: the card is an ordinary child window, so it receives normal
// mouse messages — a click advances the loop, and dragging moves it
// (position persists across restarts). If a future Windows build
// routes desktop clicks differently, the card degrades to
// display-only; nothing else changes.
//
// v1.4: when a Special event can be tracked (bundled outline +
// anchor — the Silverstone 6H), the loop gains a SPECIAL slide
// carrying the tracker: the zoomed "| ∆ |" follow-window, animated
// SMOOTHLY — this window owns its pixels, so a ~10 fps invalidation
// loop (App.pinAnimLoop) runs while the slide is up and the race is
// not finished, each repaint recomputing the marker from the wall
// clock. Same lifecycle as the phone widget: it drives from the
// countdown through the race window and parks at the finish.

import (
	"strings"
	"time"
	"unsafe"

	"github.com/lxn/walk"
	"github.com/lxn/win"
	"golang.org/x/sys/windows"
)

const (
	pinW = 520
	pinH = 250
)

var pinTiers = []string{"Bronze", "Silver", "Gold"}

// pinSlides: the pinned loop — the three tiers, plus the Special
// slide while a Special event can be tracked.
func pinSlides(a *App) []string {
	slides := []string{"Bronze", "Silver", "Gold"}
	if specialTrackerRace(a.sched, nowMillis()) != nil {
		slides = append(slides, tierSpecial)
	}
	return slides
}

var (
	fontPinClock  *walk.Font
	fontPinSmall  *walk.Font
	fontPinSeries *walk.Font
	fontPinTrack  *walk.Font
	fontPinCount  *walk.Font
	fontPinChip   *walk.Font

	pinSegBrushes []*walk.SolidColorBrush
)

func initPinTheme() {
	fontPinClock = mustFont(22, walk.FontBold)
	fontPinSmall = mustFont(9, 0)
	fontPinSeries = mustFont(14, walk.FontBold)
	fontPinTrack = mustFont(10, 0)
	fontPinCount = mustFont(13, walk.FontBold)
	fontPinChip = mustFont(9, walk.FontBold)
	for _, c := range []walk.Color{
		walk.RGB(0xFF, 0x3B, 0x30), walk.RGB(0xFF, 0x95, 0x00),
		walk.RGB(0xFF, 0xCC, 0x00), walk.RGB(0x34, 0xC7, 0x59),
		walk.RGB(0x0A, 0x84, 0xFF), walk.RGB(0xBF, 0x5A, 0xF2),
	} {
		b, _ := walk.NewSolidColorBrush(c)
		pinSegBrushes = append(pinSegBrushes, b)
	}
}

// ---- desktop-layer discovery ---------------------------------------------------

var (
	user32Lazy               = windows.NewLazySystemDLL("user32.dll")
	procEnumWindows          = user32Lazy.NewProc("EnumWindows")
	procIsWindow             = user32Lazy.NewProc("IsWindow")
	procSendMessageTimeoutW  = user32Lazy.NewProc("SendMessageTimeoutW")
	procFindWindowExW        = user32Lazy.NewProc("FindWindowExW")
)

func utf16Ptr(s string) *uint16 {
	p, _ := windows.UTF16PtrFromString(s)
	return p
}

func windowClassName(hwnd win.HWND) string {
	buf := make([]uint16, 256)
	n, err := win.GetClassName(hwnd, &buf[0], len(buf))
	if err != nil || n <= 0 {
		return ""
	}
	return windows.UTF16ToString(buf[:n])
}

func findWindowEx(parent win.HWND, class string) win.HWND {
	r, _, _ := procFindWindowExW.Call(uintptr(parent), 0,
		uintptr(unsafe.Pointer(utf16Ptr(class))), 0)
	return win.HWND(r)
}

func isWindow(hwnd win.HWND) bool {
	r, _, _ := procIsWindow.Call(uintptr(hwnd))
	return r != 0
}

// findDesktopLayer locates the WorkerW that hosts the wallpaper layer
// behind the desktop icons, asking Progman to create it first.
func findDesktopLayer() win.HWND {
	progman := win.FindWindow(utf16Ptr("Progman"), nil)
	if progman == 0 {
		return 0
	}
	// 0x052C: the documented-in-practice Progman message that makes
	// Explorer spawn a WorkerW behind the icon layer.
	var res uintptr
	procSendMessageTimeoutW.Call(uintptr(progman), 0x052C, 0, 0,
		0 /* SMTO_NORMAL */, 1000, uintptr(unsafe.Pointer(&res)))

	var defHost, fallback win.HWND
	cb := windows.NewCallback(func(hwnd win.HWND, _ uintptr) uintptr {
		if windowClassName(hwnd) == "WorkerW" {
			if findWindowEx(hwnd, "SHELLDLL_DefView") != 0 {
				defHost = hwnd
			} else if fallback == 0 {
				fallback = hwnd
			}
		}
		return 1 // continue
	})
	procEnumWindows.Call(cb, 0)

	if defHost != 0 {
		if next := win.GetWindow(defHost, win.GW_HWNDNEXT); next != 0 &&
			windowClassName(next) == "WorkerW" {
			return next
		}
	}
	if fallback != 0 {
		return fallback
	}
	return progman
}

// clientOriginScreen: screen coords of a window's client-area origin
// (for WorkerW/Progman this equals the virtual-screen origin).
func clientOriginScreen(hwnd win.HWND) (int, int) {
	pt := win.POINT{X: 0, Y: 0}
	win.ClientToScreen(hwnd, &pt)
	return int(pt.X), int(pt.Y)
}

func windowScreenRect(hwnd win.HWND) (x, y int, ok bool) {
	var r win.RECT
	if !win.GetWindowRect(hwnd, &r) {
		return 0, 0, false
	}
	return int(r.Left), int(r.Top), true
}

func cursorScreenPos() (int, int) {
	var pt win.POINT
	win.GetCursorPos(&pt)
	return int(pt.X), int(pt.Y)
}

// ---- the pinned card --------------------------------------------------------------

type pinnedCard struct {
	app  *App
	dlg  *walk.Dialog
	view *walk.CustomWidget
	hwnd win.HWND

	slide     int
	slides    []string
	slideSince time.Time
	race      *Race
	head      int64
	hasHead   bool
	photoFile string
	bmp       *walk.Bitmap

	// The Special slide's tracker (v1.4): the race being tracked
	// and its cached frame (re-rendered whenever the phase moves).
	specialRace   *Race
	specialAnchor int64
	trackBmp      *walk.Bitmap
	trackPhase    float64
	trackW        int
	trackH        int

	dragging   bool
	moved      bool
	dragStartX int
	dragStartY int
	winStartX  int
	winStartY  int
}

func (a *App) pinPosition() (int, int) {
	if a.settings.HasPinnedPos {
		return a.settings.PinnedX, a.settings.PinnedY
	}
	// Default: bottom-right of the primary screen, above the taskbar.
	sw := int(win.GetSystemMetrics(win.SM_CXSCREEN))
	sh := int(win.GetSystemMetrics(win.SM_CYSCREEN))
	return sw - pinW - 24, sh - pinH - 64
}

func (a *App) pinToDesktop() {
	if a.pin != nil {
		return
	}
	parent := findDesktopLayer()
	if parent == 0 {
		a.balloon("Desktop pin unavailable",
			"Couldn't find the desktop wallpaper layer on this Windows build.")
		return
	}
	dlg, err := walk.NewDialog(a.mw)
	if err != nil {
		return
	}
	pc := &pinnedCard{app: a, dlg: dlg, slide: 0, slideSince: time.Now()}
	dlg.SetTitle("LMU Race Schedule")
	dlg.SetBackground(brushBg)
	view, err := walk.NewCustomWidget(dlg, 0, pc.paint)
	if err != nil {
		dlg.Dispose()
		return
	}
	pc.view = view
	view.SetBounds(walk.Rectangle{X: 0, Y: 0, Width: pinW, Height: pinH})

	hwnd := dlg.Handle()
	pc.hwnd = hwnd

	// Restyle into a borderless child window BEFORE parenting. Note
	// what is NOT here: no WS_EX_TOPMOST, ever — and it is explicitly
	// cleared below. As a WorkerW child the card is pinned to the
	// bottom of the z-order by construction.
	style := uint32(win.GetWindowLong(hwnd, win.GWL_STYLE))
	style &^= win.WS_CAPTION | win.WS_SYSMENU | win.WS_THICKFRAME |
		win.WS_MINIMIZEBOX | win.WS_MAXIMIZEBOX | win.WS_POPUP | win.WS_BORDER
	style |= win.WS_CHILD | win.WS_CLIPSIBLINGS | win.WS_CLIPCHILDREN
	win.SetWindowLong(hwnd, win.GWL_STYLE, int32(style))
	ex := uint32(win.GetWindowLong(hwnd, win.GWL_EXSTYLE))
	ex &^= win.WS_EX_TOPMOST | win.WS_EX_APPWINDOW
	win.SetWindowLong(hwnd, win.GWL_EXSTYLE, int32(ex))

	win.SetParent(hwnd, parent)

	x, y := a.pinPosition()
	ox, oy := clientOriginScreen(parent)
	win.SetWindowPos(hwnd, 0, int32(x-ox), int32(y-oy), pinW, pinH,
		win.SWP_NOZORDER|win.SWP_NOACTIVATE)
	win.ShowWindow(hwnd, win.SW_SHOWNOACTIVATE)

	pc.wireInput()
	pc.refreshSlide()
	a.pin = pc
	a.settings.Pinned = true
	saveSettings(a.settings)
	a.refreshPinAction()
}

func (a *App) unpin() {
	if a.pin == nil {
		return
	}
	if a.pin.trackBmp != nil {
		a.pin.trackBmp.Dispose()
		a.pin.trackBmp = nil
	}
	a.pin.dlg.Dispose()
	a.pin = nil
	a.updatePinAnim()
	a.settings.Pinned = false
	saveSettings(a.settings)
	a.refreshPinAction()
}

// updatePinAnim maintains the flag the ~10 fps animation loop
// (main.go) watches: the fast loop runs only while the pinned card
// is showing the Special slide and the tracked race has not
// finished — the tracker is parked after the finish, so a static
// per-second repaint is all it needs.
func (a *App) updatePinAnim() {
	active := false
	if a.pin != nil && a.pin.specialRace != nil {
		if st, _, ok := trackerStateOf(*a.pin.specialRace, nowMillis()); ok && st != trackerFinished {
			active = true
		}
	}
	a.pinAnimFast.Store(active)
}

// trackerBitmap renders (and caches) the Special slide's tracker
// frame at the pinned card's render size. The cache key is the lap
// phase at ~0.1 s resolution: at the animation loop's 10 fps the
// frame re-renders every call, and the per-second tick reuses it
// when nothing has moved.
func (pc *pinnedCard) trackerBitmap() *walk.Bitmap {
	if pc.specialRace == nil {
		return nil
	}
	o := loadOutline(pc.specialRace.Track)
	if o == nil {
		return nil
	}
	scale := pc.app.mw.DPI() / 96
	if scale < 1 {
		scale = 1
	}
	w, h := pinW*scale, pinH*scale
	phase := trackerPhase(*pc.specialRace, o, nowMillis())
	if pc.trackBmp != nil && pc.trackW == w && pc.trackH == h &&
		phase-pc.trackPhase < 0.001 && pc.trackPhase-phase < 0.001 {
		return pc.trackBmp
	}
	img := renderTrackerImage(o, phase, w, h, true)
	bmp, err := walk.NewBitmapFromImage(img)
	if err != nil {
		return pc.trackBmp
	}
	if pc.trackBmp != nil {
		pc.trackBmp.Dispose()
	}
	pc.trackBmp, pc.trackPhase, pc.trackW, pc.trackH = bmp, phase, w, h
	return bmp
}

func (a *App) togglePin() {
	if a.pin != nil {
		a.unpin()
	} else {
		a.pinToDesktop()
	}
}

// pinTick runs every second: watchdog for Explorer restarts, slide
// rotation (~9 s per slide), and the per-second countdown repaint.
func (a *App) pinTick(now time.Time) {
	if !a.settings.Pinned {
		return
	}
	if a.pin == nil {
		if now.After(a.pinRetryAt) {
			a.pinRetryAt = now.Add(10 * time.Second)
			a.pinToDesktop()
		}
		return
	}
	pc := a.pin
	if !isWindow(pc.hwnd) {
		// Explorer restarted and took our child window with it.
		// The HWND is already dead; drop the reference and let the
		// retry path recreate the card against the new desktop layer.
		a.pin = nil
		a.pinRetryAt = now.Add(2 * time.Second)
		return
	}
	if now.Sub(pc.slideSince) >= 9*time.Second {
		pc.slide = (pc.slide + 1) % len(pinSlides(a))
		pc.slideSince = now
		pc.refreshSlide()
	}
	a.updatePinAnim()
	pc.view.Invalidate()
}

// refreshSlide picks the slide's race (the tier's nearest enterable
// start) and its photo, honouring the title-first photo law and the
// neighbour-avoidance rule against the previous slide's photo. The
// Special slide instead resolves the tracked event and its anchor;
// its background is the tracker frame, drawn in paint.
func (pc *pinnedCard) refreshSlide() {
	pc.slides = pinSlides(pc.app)
	if pc.slide >= len(pc.slides) {
		pc.slide = 0
	}
	tier := pc.slides[pc.slide]
	now := nowMillis()

	if tier == tierSpecial {
		r := specialTrackerRace(pc.app.sched, now)
		pc.race = r
		pc.specialRace = r
		pc.hasHead = false
		if r != nil {
			pc.specialAnchor, _ = trackerAnchor(*r, now)
			pc.head = pc.specialAnchor
			pc.hasHead = true
		}
		pc.app.updatePinAnim()
		if pc.view != nil {
			pc.view.Invalidate()
		}
		return
	}
	pc.specialRace = nil

	races := pc.app.sched.RacesForTier(tier)
	var best *Race
	var bestHead int64
	for i := range races {
		if h, ok := races[i].EnterableStart(now); ok && (best == nil || h < bestHead) {
			r := races[i]
			best = &r
			bestHead = h
		}
	}
	pc.race = best
	pc.head = bestHead
	pc.hasHead = best != nil

	file := gridPhoto.file
	if best != nil {
		file = photoForRace(*best, pc.photoFile).file
	}
	pc.photoFile = file
	scale := pc.app.mw.DPI() / 96
	if scale < 1 {
		scale = 1
	}
	pc.bmp = photoBitmap(file, pinW*scale, pinH*scale, true)
	if pc.view != nil {
		pc.view.Invalidate()
	}
}

func (pc *pinnedCard) advance() {
	pc.slide = (pc.slide + 1) % len(pinSlides(pc.app))
	pc.slideSince = time.Now()
	pc.refreshSlide()
}

// wireInput: click = advance the loop; drag = move the card (the new
// position is persisted). Ordinary child-window mouse messages.
func (pc *pinnedCard) wireInput() {
	pc.view.MouseDown().Attach(func(x, y int, button walk.MouseButton) {
		if button != walk.LeftButton {
			return
		}
		pc.dragging = true
		pc.moved = false
		pc.dragStartX, pc.dragStartY = cursorScreenPos()
		pc.winStartX, pc.winStartY, _ = windowScreenRect(pc.hwnd)
		win.SetCapture(pc.view.Handle())
	})
	pc.view.MouseMove().Attach(func(x, y int, button walk.MouseButton) {
		if !pc.dragging {
			return
		}
		sx, sy := cursorScreenPos()
		dx, dy := sx-pc.dragStartX, sy-pc.dragStartY
		if dx*dx+dy*dy > 16 {
			pc.moved = true
		}
		if pc.moved {
			parent := win.GetParent(pc.hwnd)
			ox, oy := clientOriginScreen(parent)
			win.SetWindowPos(pc.hwnd, 0,
				int32(pc.winStartX+dx-ox), int32(pc.winStartY+dy-oy), 0, 0,
				win.SWP_NOSIZE|win.SWP_NOZORDER|win.SWP_NOACTIVATE)
		}
	})
	pc.view.MouseUp().Attach(func(x, y int, button walk.MouseButton) {
		if button != walk.LeftButton || !pc.dragging {
			return
		}
		pc.dragging = false
		win.ReleaseCapture()
		if pc.moved {
			if sx, sy, ok := windowScreenRect(pc.hwnd); ok {
				pc.app.settings.PinnedX = sx
				pc.app.settings.PinnedY = sy
				pc.app.settings.HasPinnedPos = true
				saveSettings(pc.app.settings)
			}
		} else {
			pc.advance()
		}
	})
}

// paint draws one slide: photo+scrim background, rainbow strip, the
// pinned clock, tier chip + loop dots, and the race block with its
// countdown (recomputed from the clock on every repaint, so the
// per-second tick is just an Invalidate).
func (pc *pinnedCard) paint(canvas *walk.Canvas, bounds walk.Rectangle) error {
	if pc.specialRace != nil {
		// The Special slide's background IS the tracker frame.
		if tb := pc.trackerBitmap(); tb != nil {
			_ = canvas.DrawImageStretched(tb, bounds)
		} else {
			_ = canvas.FillRectangle(brushBg, bounds)
		}
	} else if pc.bmp != nil {
		_ = canvas.DrawImageStretched(pc.bmp, bounds)
	} else {
		_ = canvas.FillRectangle(brushBg, bounds)
	}

	// Rainbow strip across the top.
	if len(pinSegBrushes) > 0 {
		segW := bounds.Width / len(pinSegBrushes)
		for i, b := range pinSegBrushes {
			_ = canvas.FillRectangle(b, walk.Rectangle{
				X: i * segW, Y: 0, Width: segW + 1, Height: 3,
			})
		}
	}

	now := time.Now()
	single := walk.TextLeft | walk.TextVCenter | walk.TextSingleLine

	// Pinned clock (never rotates with the slides).
	_ = canvas.DrawText(clockHM(now), fontPinClock, colText,
		walk.Rectangle{X: 18, Y: 12, Width: 220, Height: 36}, single)
	_ = canvas.DrawText("LOCAL TIME · "+now.Format("Mon 2 Jan"),
		fontPinSmall, colMuted,
		walk.Rectangle{X: 20, Y: 50, Width: 220, Height: 16}, single)

	// Tier chip + loop position dots, top-right.
	slides := pc.slides
	if len(slides) == 0 {
		slides = pinTiers
	}
	tier := slides[pc.slide%len(slides)]
	chipX := pinW - 116
	_ = canvas.FillRectangle(brushSurface2,
		walk.Rectangle{X: chipX, Y: 14, Width: 98, Height: 24})
	_ = canvas.DrawText(strings.ToUpper(tier), fontPinChip, tierColor(tier),
		walk.Rectangle{X: chipX, Y: 14, Width: 98, Height: 24},
		walk.TextCenter|walk.TextVCenter|walk.TextSingleLine)
	dots := ""
	for i := range slides {
		if i == pc.slide {
			dots += "● "
		} else {
			dots += "○ "
		}
	}
	_ = canvas.DrawText(strings.TrimSpace(dots), fontPinSmall, colText,
		walk.Rectangle{X: chipX, Y: 44, Width: 98, Height: 16},
		walk.TextCenter|walk.TextSingleLine)

	// Race block.
	if pc.specialRace != nil {
		r := pc.specialRace
		_ = canvas.DrawText(r.Series, fontPinSeries, colText,
			walk.Rectangle{X: 18, Y: 136, Width: pinW - 36, Height: 26}, single)
		_ = canvas.DrawText(r.Track, fontPinTrack, colMuted,
			walk.Rectangle{X: 18, Y: 164, Width: pinW - 36, Height: 20}, single)
		nowMs := now.UnixMilli()
		end := r.endOf(pc.specialAnchor)
		if st, _, ok := trackerStateOf(*r, nowMs); ok {
			switch st {
			case trackerLive:
				_ = canvas.DrawText("Ends "+dayTime(end), fontPinTrack, colText,
					walk.Rectangle{X: 18, Y: 194, Width: pinW - 36, Height: 20}, single)
				_ = canvas.DrawText(untilPrecise(end, nowMs), fontPinCount, colText,
					walk.Rectangle{X: 18, Y: 214, Width: pinW - 36, Height: 26}, single)
			case trackerFinished:
				_ = canvas.DrawText("Started "+dayTime(pc.specialAnchor), fontPinTrack, colText,
					walk.Rectangle{X: 18, Y: 194, Width: pinW - 36, Height: 20}, single)
				_ = canvas.DrawText("Finished", fontPinCount, colText,
					walk.Rectangle{X: 18, Y: 214, Width: pinW - 36, Height: 26}, single)
			default: // countdown
				_ = canvas.DrawText("Starts "+dayTime(pc.specialAnchor), fontPinTrack, colText,
					walk.Rectangle{X: 18, Y: 194, Width: pinW - 36, Height: 20}, single)
				_ = canvas.DrawText(untilPrecise(pc.specialAnchor, nowMs), fontPinCount, colText,
					walk.Rectangle{X: 18, Y: 214, Width: pinW - 36, Height: 26}, single)
			}
		}
	} else if pc.race != nil {
		_ = canvas.DrawText(pc.race.Series, fontPinSeries, colText,
			walk.Rectangle{X: 18, Y: 136, Width: pinW - 36, Height: 26}, single)
		_ = canvas.DrawText(pc.race.Track, fontPinTrack, colMuted,
			walk.Rectangle{X: 18, Y: 164, Width: pinW - 36, Height: 20}, single)
		if pc.hasHead {
			_ = canvas.DrawText("Starts "+dayTime(pc.head), fontPinTrack, colText,
				walk.Rectangle{X: 18, Y: 194, Width: pinW - 36, Height: 20}, single)
			_ = canvas.DrawText(untilPrecise(pc.head, now.UnixMilli()),
				fontPinCount, colText,
				walk.Rectangle{X: 18, Y: 214, Width: pinW - 36, Height: 26}, single)
		}
	} else {
		// Honest empty state (v1.1): this tier's published starts
		// have run out for the current UTC day — say so, and when
		// the new slate lands.
		_ = canvas.DrawText("No more starts in today's schedule",
			fontPinSeries, colText,
			walk.Rectangle{X: 18, Y: 150, Width: pinW - 36, Height: 26}, single)
		_ = canvas.DrawText("New slate at "+nextSlateLocalTime(now.UnixMilli()),
			fontPinTrack, colMuted,
			walk.Rectangle{X: 18, Y: 180, Width: pinW - 36, Height: 20}, single)
	}
	return nil
}
