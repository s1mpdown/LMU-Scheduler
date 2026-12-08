//go:build windows

package main

// The tray panel — a compact (400×720), fixed-size window styled after
// the Android app. It is an ordinary Win32 window: walk creates it as
// WS_OVERLAPPEDWINDOW with no WS_EX_TOPMOST, we strip the maximise /
// resize styles to keep it compact, and we never set any topmost or
// overlay behaviour. It takes focus like any normal window, goes
// behind other windows when they take focus, and closing it just
// hides it back to the tray (RTSS config-window manners).

import (
	"fmt"
	"os/exec"
	"sort"
	"strings"
	"time"

	"github.com/lxn/walk"
	"github.com/lxn/win"
)

// ---- palette (Android res/values/colors.xml) --------------------------------

var (
	colBg       = walk.RGB(0x0B, 0x0E, 0x14)
	colSurface  = walk.RGB(0x15, 0x1A, 0x24)
	colSurface2 = walk.RGB(0x1E, 0x26, 0x35)
	colText     = walk.RGB(0xF2, 0xF5, 0xF9)
	colMuted    = walk.RGB(0x9A, 0xA7, 0xB8)
	colBadgeInk = walk.RGB(0x14, 0x18, 0x1F)
	colBronze   = walk.RGB(0xD0, 0x8A, 0x4E)
	colSilver   = walk.RGB(0xC7, 0xCE, 0xDA)
	colGold     = walk.RGB(0xFF, 0xC9, 0x3C)
	colSpecial  = walk.RGB(0xBF, 0x5A, 0xF2)
	colRainbow1 = walk.RGB(0xFF, 0x3B, 0x30)
	colRainbow2 = walk.RGB(0xFF, 0xCC, 0x00)
	colRainbow3 = walk.RGB(0xBF, 0x5A, 0xF2)
	colDRTop    = walk.RGB(0x8E, 0x99, 0xAC)
	colDRBottom = walk.RGB(0xD7, 0xDE, 0xE9)
	colSRTop    = walk.RGB(0xC9, 0x92, 0x2A)
	colSRBottom = walk.RGB(0xF2, 0xC1, 0x4E)
)

func tierColor(tier string) walk.Color {
	switch tier {
	case "Bronze":
		return colBronze
	case "Silver":
		return colSilver
	case "Gold":
		return colGold
	default:
		return colSpecial
	}
}

// ---- shared fonts & brushes (created once at startup) -----------------------

var (
	brushBg       *walk.SolidColorBrush
	brushSurface  *walk.SolidColorBrush
	brushSurface2 *walk.SolidColorBrush
	brushRainbow  *walk.GradientBrush
	brushBadgeDR  *walk.GradientBrush
	brushBadgeSR  *walk.GradientBrush

	fontTitle   *walk.Font
	fontName    *walk.Font
	fontBadge   *walk.Font
	fontTab     *walk.Font
	fontTabBold *walk.Font
	fontSeries  *walk.Font
	fontTrack   *walk.Font
	fontNext    *walk.Font
	fontSmall   *walk.Font
	fontBtn     *walk.Font
)

func mustFont(size int, style walk.FontStyle) *walk.Font {
	f, _ := walk.NewFont("Segoe UI", size, style)
	return f
}

func initTheme() {
	brushBg, _ = walk.NewSolidColorBrush(colBg)
	brushSurface, _ = walk.NewSolidColorBrush(colSurface)
	brushSurface2, _ = walk.NewSolidColorBrush(colSurface2)
	brushRainbow, _ = walk.NewHorizontalGradientBrush([]walk.GradientStop{
		{Offset: 0, Color: colRainbow1},
		{Offset: 0.5, Color: colRainbow2},
		{Offset: 1, Color: colRainbow3},
	})
	brushBadgeDR, _ = walk.NewVerticalGradientBrush([]walk.GradientStop{
		{Offset: 0, Color: colDRTop},
		{Offset: 1, Color: colDRBottom},
	})
	brushBadgeSR, _ = walk.NewVerticalGradientBrush([]walk.GradientStop{
		{Offset: 0, Color: colSRTop},
		{Offset: 1, Color: colSRBottom},
	})

	// v1.2: one-step type bump across the panel, mirroring Android
	// v1.5's +1sp pass. (The desktop-pinned card's fonts stay as they
	// are — it draws into fixed rectangles sized for them.)
	fontTitle = mustFont(16, walk.FontBold)
	fontName = mustFont(14, walk.FontBold)
	fontBadge = mustFont(10, walk.FontBold)
	fontTab = mustFont(11, 0)
	fontTabBold = mustFont(11, walk.FontBold)
	fontSeries = mustFont(14, walk.FontBold)
	fontTrack = mustFont(11, 0)
	fontNext = mustFont(12, walk.FontBold)
	fontSmall = mustFont(10, 0)
	fontBtn = mustFont(10, walk.FontBold)
}

// ---- small builders -----------------------------------------------------------

// mg builds walk.Margins from left/top/right/bottom values.
func mg(l, t, r, b int) walk.Margins {
	return walk.Margins{HNear: l, VNear: t, HFar: r, VFar: b}
}

func vbox(margins walk.Margins, spacing int) *walk.BoxLayout {
	l := walk.NewVBoxLayout()
	l.SetMargins(margins)
	l.SetSpacing(spacing)
	return l
}

func hbox(margins walk.Margins, spacing int) *walk.BoxLayout {
	l := walk.NewHBoxLayout()
	l.SetMargins(margins)
	l.SetSpacing(spacing)
	return l
}

func label(parent walk.Container, text string, font *walk.Font, color walk.Color) *walk.Label {
	l, _ := walk.NewLabel(parent)
	l.SetText(text)
	if font != nil {
		l.SetFont(font)
	}
	l.SetTextColor(color)
	return l
}

// chipButton: a label styled as the app's chip buttons (EDIT / UPDATE /
// REFRESH), hand-sized with a proper click target.
func chipButton(parent walk.Container, text string, onClick func()) *walk.Label {
	l := label(parent, text, fontBtn, colText)
	l.SetBackground(brushSurface2)
	l.SetTextAlignment(walk.AlignCenter)
	l.SetCursor(walk.CursorHand())
	l.SetMinMaxSize(walk.Size{Width: 76, Height: 30}, walk.Size{Width: 76, Height: 30})
	l.MouseUp().Attach(func(x, y int, button walk.MouseButton) {
		if button == walk.LeftButton {
			onClick()
		}
	})
	return l
}

func rainbowStrip(parent walk.Container) *walk.Composite {
	s, _ := walk.NewComposite(parent)
	s.SetBackground(brushRainbow)
	s.SetMinMaxSize(walk.Size{Width: 0, Height: 3}, walk.Size{Width: 9999, Height: 3})
	return s
}

// ---- the panel -----------------------------------------------------------------

const (
	panelW = 400
	panelH = 720
	cardW  = panelW - 32 // root layout side margins
	photoH = 150

	// Height of the Special card's tracker strip (v1.4).
	trackerStripH = 120
)

type cardHead struct {
	race Race
	next *walk.Label

	// The Special card's tracker strip (v1.4): refreshed once a
	// second from updateCardTimes; the bitmap is owned here and
	// disposed on swap/rebuild.
	trackerView *walk.ImageView
	hasTracker  bool
	trackerBmp  *walk.Bitmap
	stripW      int
	stripH      int
}

func (a *App) buildPanel() error {
	mw, err := walk.NewMainWindow()
	if err != nil {
		return err
	}
	a.mw = mw
	mw.SetTitle("LMU Race Schedule")
	mw.SetBackground(brushBg)
	if icon, err := walk.NewIconFromImage(appIconImage()); err == nil {
		_ = mw.SetIcon(icon)
	}
	mw.SetSize(walk.Size{Width: panelW, Height: panelH})
	mw.SetMinMaxSize(walk.Size{Width: panelW, Height: panelH},
		walk.Size{Width: panelW, Height: panelH})

	// Fixed-size compact window: no maximise box, no resize frame.
	// (Style surgery only REMOVES capabilities — the window stays a
	// normal z-order window; nothing here adds topmost behaviour.)
	hwnd := mw.Handle()
	style := uint32(win.GetWindowLong(hwnd, win.GWL_STYLE))
	style &^= win.WS_MAXIMIZEBOX | win.WS_THICKFRAME
	win.SetWindowLong(hwnd, win.GWL_STYLE, int32(style))

	// Centre on the primary screen for the first open.
	sw := int(win.GetSystemMetrics(win.SM_CXSCREEN))
	sh := int(win.GetSystemMetrics(win.SM_CYSCREEN))
	mw.SetBounds(walk.Rectangle{
		X: (sw - panelW) / 2, Y: (sh - panelH) / 2,
		Width: panelW, Height: panelH,
	})

	root := vbox(mg(16, 16, 16, 16), 10)
	mw.SetLayout(root)

	// Header: title + rainbow strip.
	header, _ := walk.NewComposite(mw)
	header.SetLayout(vbox(walk.Margins{}, 8))
	label(header, "LMU RACE SCHEDULE", fontTitle, colText)
	rainbowStrip(header)

	// Profile strip: name + DR/SR badges + EDIT.
	profileBar, _ := walk.NewComposite(mw)
	profileBar.SetBackground(brushSurface)
	profileBar.SetLayout(hbox(mg(14, 10, 14, 10), 8))
	a.nameLabel = label(profileBar, a.profile.Name, fontName, colText)
	a.drBadge = badgeLabel(profileBar, a.profile.DRDisplay(), brushBadgeDR)
	a.srBadge = badgeLabel(profileBar, a.profile.SRDisplay(), brushBadgeSR)
	spacer, _ := walk.NewComposite(profileBar)
	profileBar.Layout().(*walk.BoxLayout).SetStretchFactor(spacer, 1)
	chipButton(profileBar, "EDIT", a.showEditDialog)

	// Tabs.
	tabRow, _ := walk.NewComposite(mw)
	tabRow.SetLayout(hbox(walk.Margins{}, 4))
	for i, tier := range tiers {
		t := label(tabRow, strings.ToUpper(tier), fontTab, colMuted)
		t.SetTextAlignment(walk.AlignCenter)
		t.SetCursor(walk.CursorHand())
		t.SetMinMaxSize(walk.Size{Width: 0, Height: 34}, walk.Size{Width: 9999, Height: 34})
		tabRow.Layout().(*walk.BoxLayout).SetStretchFactor(t, 1)
		idx := i
		t.MouseUp().Attach(func(x, y int, button walk.MouseButton) {
			if button == walk.LeftButton {
				a.switchTab(idx)
			}
		})
		a.tabLabels = append(a.tabLabels, t)
	}

	// Status row: "Schedule as of …" + UPDATE + REFRESH.
	statusRow, _ := walk.NewComposite(mw)
	statusRow.SetLayout(hbox(walk.Margins{}, 8))
	a.updatedLabel = label(statusRow, "", fontSmall, colMuted)
	statusRow.Layout().(*walk.BoxLayout).SetStretchFactor(a.updatedLabel, 1)
	chipButton(statusRow, "UPDATE", a.checkUpdatesInteractive)
	chipButton(statusRow, "REFRESH", func() { a.refreshAsync(true) })

	// Cards scroll area.
	sv, _ := walk.NewScrollView(mw)
	sv.SetScrollbars(false, true)
	sv.SetLayout(vbox(walk.Margins{}, 0))
	a.cardsHost, _ = walk.NewComposite(sv)
	a.cardsHost.SetLayout(vbox(mg(0, 2, 0, 2), 14))

	// Close = tuck back into the tray (Quit lives on the tray menu).
	mw.Closing().Attach(func(canceled *bool, reason walk.CloseReason) {
		if !a.quitting {
			*canceled = true
			mw.Hide()
		}
	})

	a.styleTabs()
	a.rebuildCards()
	a.updateUpdatedLabel()
	return nil
}

func badgeLabel(parent walk.Container, text string, bg walk.Brush) *walk.Label {
	l := label(parent, text, fontBadge, colBadgeInk)
	l.SetBackground(bg)
	l.SetTextAlignment(walk.AlignCenter)
	l.SetMinMaxSize(walk.Size{Width: 58, Height: 22}, walk.Size{Width: 58, Height: 22})
	return l
}

func (a *App) updateHeader() {
	a.nameLabel.SetText(a.profile.Name)
	a.drBadge.SetText(a.profile.DRDisplay())
	a.srBadge.SetText(a.profile.SRDisplay())
}

func (a *App) switchTab(i int) {
	if i == a.currentTab {
		return
	}
	a.currentTab = i
	a.styleTabs()
	a.rebuildCards()
}

func (a *App) styleTabs() {
	for i, t := range a.tabLabels {
		if i == a.currentTab {
			t.SetBackground(brushSurface2)
			t.SetTextColor(tierColor(tiers[i]))
			t.SetFont(fontTabBold)
		} else {
			t.SetBackground(brushBg)
			t.SetTextColor(colMuted)
			t.SetFont(fontTab)
		}
	}
}

// sortedTabRaces: the current tab's races sorted by nearest enterable
// start ascending (races with none go last) — Android v1.3 behaviour.
func (a *App) sortedTabRaces(nowMs int64) []Race {
	races := a.sched.RacesForTier(tiers[a.currentTab])
	head := func(r Race) int64 {
		if h, ok := r.EnterableStart(nowMs); ok {
			return h
		}
		return int64(^uint64(0) >> 1) // MaxInt64
	}
	sort.SliceStable(races, func(i, j int) bool {
		return head(races[i]) < head(races[j])
	})
	return races
}

func (a *App) signature(nowMs int64) string {
	var b strings.Builder
	fmt.Fprintf(&b, "%d|", a.currentTab)
	for _, r := range a.sortedTabRaces(nowMs) {
		h, ok := r.EnterableStart(nowMs)
		if !ok {
			h = -1
		}
		fmt.Fprintf(&b, "%s=%d;", r.Series, h)
	}
	return b.String()
}

func (a *App) rebuildCards() {
	for _, ch := range a.cardHeads {
		if ch.trackerBmp != nil {
			ch.trackerBmp.Dispose()
		}
	}
	children := a.cardsHost.Children()
	for i := children.Len() - 1; i >= 0; i-- {
		children.At(i).Dispose()
	}
	a.cardHeads = nil

	now := time.Now().UnixMilli()
	dpiScale := a.mw.DPI() / 96
	if dpiScale < 1 {
		dpiScale = 1
	}
	avoid := ""
	for _, race := range a.sortedTabRaces(now) {
		ph := photoForRace(race, avoid)
		avoid = ph.file
		a.buildCard(race, ph.file, dpiScale)
	}
	a.shownSig = a.signature(now)
	a.updateCardTimes(now)
}

func (a *App) buildCard(race Race, photoFile string, dpiScale int) {
	card, _ := walk.NewComposite(a.cardsHost)
	card.SetBackground(brushSurface)
	card.SetLayout(vbox(walk.Margins{}, 0))

	photoView, _ := walk.NewImageView(card)
	photoView.SetMode(walk.ImageViewModeStretch)
	photoView.SetMinMaxSize(walk.Size{Width: cardW, Height: photoH},
		walk.Size{Width: cardW, Height: photoH})
	// v1.3 split-photo when the track has a bundled layout;
	// otherwise the full car photo.
	bmp := splitPhotoBitmap(photoFile, race.Track, cardW*dpiScale, photoH*dpiScale)
	if bmp == nil {
		bmp = photoBitmap(photoFile, cardW*dpiScale, photoH*dpiScale, false)
	}
	if bmp != nil {
		_ = photoView.SetImage(bmp)
	}
	rainbowStrip(card)

	head := cardHead{race: race, next: nil} // next is wired below

	// v1.4: the Special Event tracker strip — only on a Special
	// card whose track has a bundled outline and which has an
	// anchor start to lap against (mirrors the Android app card).
	if race.Tier == tierSpecial {
		if loadOutline(race.Track) != nil {
			if _, ok := trackerAnchor(race, nowMillis()); ok {
				tv, _ := walk.NewImageView(card)
				tv.SetMode(walk.ImageViewModeStretch)
				tv.SetMinMaxSize(walk.Size{Width: cardW, Height: trackerStripH},
					walk.Size{Width: cardW, Height: trackerStripH})
				head.trackerView = tv
				head.hasTracker = true
				head.stripW = cardW * dpiScale
				head.stripH = trackerStripH * dpiScale
				if fb := trackerFrameBitmap(race, head.stripW, head.stripH, nowMillis()); fb != nil {
					_ = tv.SetImage(fb)
					head.trackerBmp = fb
				}
			}
		}
	}

	body, _ := walk.NewComposite(card)
	body.SetBackground(brushSurface)
	body.SetLayout(vbox(mg(14, 12, 14, 12), 0))

	row, _ := walk.NewComposite(body)
	row.SetBackground(brushSurface)
	row.SetLayout(hbox(walk.Margins{}, 8))
	chip := label(row, strings.ToUpper(race.Tier), fontBadge, colText)
	chip.SetBackground(brushSurface2)
	chip.SetTextAlignment(walk.AlignCenter)
	chip.SetMinMaxSize(walk.Size{Width: 64, Height: 20}, walk.Size{Width: 64, Height: 20})
	label(row, durationText(race.DurationMin), fontSmall, colMuted)
	if race.DLCRequired {
		dlc := label(row, "DLC", fontBadge, colGold)
		dlc.SetBackground(brushSurface2)
		dlc.SetTextAlignment(walk.AlignCenter)
		dlc.SetMinMaxSize(walk.Size{Width: 40, Height: 20}, walk.Size{Width: 40, Height: 20})
	}
	if race.URL != "" {
		open := label(row, "OPEN ↗", fontBadge, colText)
		open.SetBackground(brushSurface2)
		open.SetTextAlignment(walk.AlignCenter)
		open.SetCursor(walk.CursorHand())
		open.SetMinMaxSize(walk.Size{Width: 64, Height: 20}, walk.Size{Width: 64, Height: 20})
		open.SetToolTipText("Open this event on RaceControl")
		url := race.URL
		open.MouseUp().Attach(func(x, y int, button walk.MouseButton) {
			if button == walk.LeftButton {
				_ = exec.Command("rundll32", "url.dll,FileProtocolHandler", url).Start()
			}
		})
	}

	series := label(body, race.Series, fontSeries, colText)
	series.SetEllipsisMode(walk.EllipsisEnd)
	series.SetToolTipText(race.Series)
	label(body, race.Track, fontTrack, colMuted)
	next := label(body, "", fontNext, colText)

	upcoming := race.EnterableStarts(nowMillis())
	if len(upcoming) > 4 {
		upcoming = upcoming[:4]
	}
	slotsText := ""
	if len(upcoming) > 0 {
		lines := make([]string, len(upcoming))
		for i, s := range upcoming {
			lines[i] = "• " + dayTime(s)
		}
		slotsText = "UPCOMING · LOCAL TIME\n" + strings.Join(lines, "\n")
	}
	label(body, slotsText, fontSmall, colMuted)

	head.next = next
	a.cardHeads = append(a.cardHeads, head)
}

// updateCardTimes refreshes only the headline line of each visible
// card — called every second; the list itself is rebuilt only when a
// start boundary flips the order (see App.onTick). The Special
// card's tracker strip also re-renders here (once a second — the
// panel's stepped rate; the pinned card animates smoothly).
func (a *App) updateCardTimes(nowMs int64) {
	for i := range a.cardHeads {
		ch := &a.cardHeads[i]
		if head, ok := ch.race.EnterableStart(nowMs); ok {
			ch.next.SetText("Next · " + dayTime(head) + " · " + untilPrecise(head, nowMs))
			ch.next.SetTextColor(colText)
		} else if ch.race.Tier == tierSpecial {
			// Hand-seeded events aren't part of the daily slate.
			ch.next.SetText("No upcoming starts in current data")
			ch.next.SetTextColor(colMuted)
		} else {
			// Honest empty state: the public preview shows only
			// the next few races — never a bare "no data".
			ch.next.SetText(noMoreStartsText(nowMs))
			ch.next.SetTextColor(colMuted)
		}
		if ch.hasTracker && ch.trackerView != nil {
			if bmp := trackerFrameBitmap(ch.race, ch.stripW, ch.stripH, nowMs); bmp != nil {
				_ = ch.trackerView.SetImage(bmp)
				if ch.trackerBmp != nil {
					ch.trackerBmp.Dispose()
				}
				ch.trackerBmp = bmp
			}
		}
	}
}

func (a *App) updateUpdatedLabel() {
	if a.refreshing {
		a.updatedLabel.SetText("Refreshing…")
		return
	}
	if a.sched != nil && a.sched.GeneratedAtMs > 0 {
		text := "Public preview · next races only · " +
			dayTime(a.sched.GeneratedAtMs)
		if time.Since(time.UnixMilli(a.sched.GeneratedAtMs)) > 15*time.Minute {
			text += " · stale"
		}
		a.updatedLabel.SetText(text)
	} else {
		a.updatedLabel.SetText("Bundled sample · refresh for public preview")
	}
}

// ---- refresh -------------------------------------------------------------------

// refreshAsync fetches the public schedule once and, on success, swaps
// in the new data everywhere (panel + pinned card share the cache).
func (a *App) refreshAsync(manual bool) {
	if a.refreshing {
		return
	}
	a.refreshing = true
	a.mw.Synchronize(func() { a.updateUpdatedLabel() })
	go func() {
		jsonText, err := fetchScheduleJSON()
		a.mw.Synchronize(func() {
			a.refreshing = false
			if err == nil {
				saveFetchedSchedule(jsonText)
				a.sched = loadSchedule()
				a.rebuildCards()
				if a.pin != nil {
					a.pin.refreshSlide()
				}
			} else if manual {
				walk.MsgBox(a.mw, "Refresh failed",
					"Couldn't refresh the schedule — check your connection and try again.",
					walk.MsgBoxOK|walk.MsgBoxIconError)
			}
			a.updateUpdatedLabel()
		})
	}()
}

// ---- profile EDIT dialog ---------------------------------------------------------

var (
	profileTierValues = []string{"", "B", "S", "G", "P"}
	profileTierLabels = []string{"—", "B", "S", "G", "P"}
	profileNumValues  = []string{"", "1", "2", "3"}
	profileNumLabels  = []string{"—", "1", "2", "3"}
)

func indexOf(values []string, v string) int {
	for i, x := range values {
		if x == v {
			return i
		}
	}
	return 0
}

func (a *App) showEditDialog() {
	dlg, err := walk.NewDialog(a.mw)
	if err != nil {
		return
	}
	defer dlg.Dispose()
	dlg.SetTitle("Your profile (self-set)")
	dlg.SetLayout(vbox(mg(16, 16, 16, 16), 10))
	dlg.SetSize(walk.Size{Width: 320, Height: 400})
	dlg.SetMinMaxSize(walk.Size{Width: 320, Height: 400}, walk.Size{Width: 320, Height: 400})

	label(dlg, "DISPLAY NAME", fontSmall, colMuted)
	nameEdit, _ := walk.NewLineEdit(dlg)
	nameEdit.SetText(a.profile.Name)
	nameEdit.SetFont(fontName)

	picker := func(caption string, labels []string, current int) *walk.ComboBox {
		label(dlg, caption, fontSmall, colMuted)
		cb, _ := walk.NewComboBox(dlg)
		_ = cb.SetModel(labels)
		_ = cb.SetCurrentIndex(current)
		cb.SetFont(fontTrack)
		return cb
	}
	drTier := picker("DR · tier", profileTierLabels, indexOf(profileTierValues, a.profile.DRTier))
	drNum := picker("DR · level", profileNumLabels, indexOf(profileNumValues, a.profile.DRNum))
	srTier := picker("SR · tier", profileTierLabels, indexOf(profileTierValues, a.profile.SRTier))
	srNum := picker("SR · level", profileNumLabels, indexOf(profileNumValues, a.profile.SRNum))

	btnRow, _ := walk.NewComposite(dlg)
	btnRow.SetLayout(hbox(walk.Margins{}, 8))
	sp, _ := walk.NewComposite(btnRow)
	btnRow.Layout().(*walk.BoxLayout).SetStretchFactor(sp, 1)
	cancelBtn, _ := walk.NewPushButton(btnRow)
	cancelBtn.SetText("Cancel")
	saveBtn, _ := walk.NewPushButton(btnRow)
	saveBtn.SetText("Save")
	_ = dlg.SetDefaultButton(saveBtn)
	_ = dlg.SetCancelButton(cancelBtn)
	saveBtn.Clicked().Attach(func() { dlg.Accept() })
	cancelBtn.Clicked().Attach(func() { dlg.Cancel() })

	if dlg.Run() == walk.DlgCmdOK {
		pick := func(cb *walk.ComboBox, values []string) string {
			i := cb.CurrentIndex()
			if i < 0 || i >= len(values) {
				return ""
			}
			return values[i]
		}
		name := strings.TrimSpace(nameEdit.Text())
		if name == "" {
			name = defaultProfile().Name
		}
		a.profile = Profile{
			Name:   name,
			DRTier: pick(drTier, profileTierValues),
			DRNum:  pick(drNum, profileNumValues),
			SRTier: pick(srTier, profileTierValues),
			SRNum:  pick(srNum, profileNumValues),
		}
		saveProfile(a.profile)
		a.updateHeader()
	}
}

// ---- update check UI --------------------------------------------------------------

func (a *App) checkUpdatesInteractive() {
	go func() {
		outcome, info := checkForUpdate()
		a.mw.Synchronize(func() {
			a.settings.LastUpdateCheckMs = time.Now().UnixMilli()
			saveSettings(a.settings)
			switch outcome {
			case checkFailed:
				walk.MsgBox(a.mw, "Update check",
					"Couldn't check for updates — check your connection and try again.",
					walk.MsgBoxOK|walk.MsgBoxIconError)
			case checkCurrent:
				walk.MsgBox(a.mw, "Update check",
					"You're on the latest version (Windows v"+appVersion+").",
					walk.MsgBoxOK|walk.MsgBoxIconInformation)
			case checkAvailable:
				if walk.MsgBox(a.mw, "Update available",
					fmt.Sprintf("LMU Scheduler (Windows) v%s is ready (you have v%s).\n\nDownload and install it now?",
						info.Version, appVersion),
					walk.MsgBoxYesNo|walk.MsgBoxIconQuestion) == walk.DlgCmdYes {
					a.applyUpdateInteractive(info)
				}
			}
		})
	}()
}

func (a *App) applyUpdateInteractive(info *updateInfo) {
	a.updatedLabel.SetText("Downloading update…")
	go func() {
		started, msg := applyUpdate(info)
		a.mw.Synchronize(func() {
			a.updateUpdatedLabel()
			if started {
				a.quit() // the new build has been launched
				return
			}
			walk.MsgBox(a.mw, "Update", msg, walk.MsgBoxOK|walk.MsgBoxIconInformation)
		})
	}()
}

// ---- helpers -----------------------------------------------------------------------

func nowMillis() int64 { return time.Now().UnixMilli() }
