//go:build windows

package main

// LMU Scheduler — Windows tray companion to the Android app.
//
// Form factor (Ari's spec): RTSS manners. The process lives in the
// system tray, autostarts hidden, and only ever shows two things:
//   - the compact panel (a normal, non-topmost window) on tray click
//   - optionally, the desktop-pinned card on the wallpaper layer
//     (bottom of the z-order — see pinned.go)
//
// Data posture: the public RaceControl schedule pages only, fetched
// politely (on open when stale >3 h, ~6 h background cadence, a
// refresh just after each UTC midnight when the new day's slate
// publishes, manual refresh). Profile badges are self-set locally.
// No login, no tokens, no profile/rating fetching — ever.

import (
	"runtime"
	"time"

	"github.com/lxn/walk"
	"github.com/lxn/win"
	"golang.org/x/sys/windows"
)

type App struct {
	mw       *walk.MainWindow
	ni       *walk.NotifyIcon
	sched    *Schedule
	profile  Profile
	settings Settings

	// panel widgets
	nameLabel    *walk.Label
	drBadge      *walk.Label
	srBadge      *walk.Label
	updatedLabel *walk.Label
	tabLabels    []*walk.Label
	cardsHost    *walk.Composite
	cardHeads    []cardHead
	currentTab   int
	shownSig     string
	refreshing   bool
	quitting     bool

	// desktop-pinned card
	pin        *pinnedCard
	pinAction  *walk.Action
	pinRetryAt time.Time
}

func main() {
	runtime.LockOSThread()
	setDPIAwareness()

	// Single instance: a second launch just exits (the tray icon of
	// the first instance is the app).
	name, _ := windows.UTF16PtrFromString("LMU-Scheduler-Windows-SingleInstance")
	mutex, err := windows.CreateMutex(nil, false, name)
	if err == windows.ERROR_ALREADY_EXISTS {
		return
	}
	_ = mutex // held for the life of the process

	a := &App{}
	if err := a.build(); err != nil {
		win.MessageBox(0,
			utf16Ptr("LMU Scheduler failed to start:\n"+err.Error()),
			utf16Ptr("LMU Race Schedule"), win.MB_OK|win.MB_ICONERROR)
		return
	}
	a.mw.Run()
}

// setDPIAwareness asks for per-monitor DPI awareness (so the panel is
// crisp on Ari's 1440p screens) before any window exists.
func setDPIAwareness() {
	user32 := windows.NewLazySystemDLL("user32.dll")
	if proc := user32.NewProc("SetProcessDpiAwarenessContext"); proc.Find() == nil {
		ctx := int64(-4) // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2
		proc.Call(uintptr(ctx))
		return
	}
	if proc := user32.NewProc("SetProcessDPIAware"); proc.Find() == nil {
		proc.Call()
	}
}

func (a *App) build() error {
	initTheme()
	initPinTheme()
	a.sched = loadSchedule()
	a.profile = loadProfile()
	a.settings = loadSettings()
	if err := a.buildPanel(); err != nil {
		return err
	}
	if err := a.buildTray(); err != nil {
		return err
	}
	registerAutostart()
	cleanupOldVersions()
	if a.settings.Pinned {
		a.pinToDesktop()
	}
	if a.sched.GeneratedAtMs == 0 ||
		time.Since(time.UnixMilli(a.sched.GeneratedAtMs)) > 3*time.Hour {
		a.refreshAsync(false)
	}
	go a.tickerLoop()
	go a.refreshLoop()
	go a.boundaryLoop()
	return nil
}

// tickerLoop: the per-second heartbeat (countdowns, boundary flips,
// minimise-to-tray, pinned-card rotation + watchdog).
func (a *App) tickerLoop() {
	t := time.NewTicker(time.Second)
	defer t.Stop()
	for range t.C {
		a.mw.Synchronize(a.onTick)
	}
}

// refreshLoop: the polite ~6 h background schedule refresh.
func (a *App) refreshLoop() {
	t := time.NewTicker(6 * time.Hour)
	defer t.Stop()
	for range t.C {
		a.refreshAsync(false)
	}
}

// boundaryLoop: the source only ever publishes the CURRENT UTC day's
// slate, so the data runs dry every morning — the last starts are gone
// hours before the next slate exists. Sleep until just after each UTC
// midnight (00:05, once the new slate is live) and refresh, in
// addition to the ~6 h cadence. Windows v1.1 (Android v1.4 twin).
func (a *App) boundaryLoop() {
	for {
		time.Sleep(nextBoundaryDelay(time.Now()))
		a.refreshAsync(false)
	}
}

func (a *App) onTick() {
	now := time.Now()
	if a.mw.Visible() && win.IsIconic(a.mw.Handle()) {
		a.mw.Hide() // minimise tucks into the tray, RTSS-style
	}
	if a.mw.Visible() {
		nowMs := now.UnixMilli()
		if a.signature(nowMs) != a.shownSig {
			a.rebuildCards()
		} else {
			a.updateCardTimes(nowMs)
		}
	}
	a.pinTick(now)
}

// ---- tray -------------------------------------------------------------------------

func (a *App) buildTray() error {
	ni, err := walk.NewNotifyIcon(a.mw)
	if err != nil {
		return err
	}
	a.ni = ni
	if icon, err := walk.NewIconFromImage(appIconImage()); err == nil {
		_ = ni.SetIcon(icon)
	}
	_ = ni.SetToolTip("LMU Race Schedule")

	menu := ni.ContextMenu()
	addItem := func(text string, fn func()) *walk.Action {
		act := walk.NewAction()
		_ = act.SetText(text)
		act.Triggered().Attach(fn)
		_ = menu.Actions().Add(act)
		return act
	}
	addItem("Open", a.showPanel)
	a.pinAction = addItem("Pin to desktop", a.togglePin)
	a.refreshPinAction()
	_ = menu.Actions().Add(walk.NewSeparatorAction())
	addItem("Refresh schedule", func() { a.refreshAsync(true) })
	addItem("Check for updates", a.checkUpdatesInteractive)
	_ = menu.Actions().Add(walk.NewSeparatorAction())
	addItem("Quit", a.quit)

	// Single left-click opens the panel (the reliable tray gesture).
	ni.MouseDown().Attach(func(x, y int, button walk.MouseButton) {
		if button == walk.LeftButton {
			a.showPanel()
		}
	})
	return ni.SetVisible(true)
}

func (a *App) showPanel() {
	if a.sched.GeneratedAtMs == 0 ||
		time.Since(time.UnixMilli(a.sched.GeneratedAtMs)) > 3*time.Hour {
		a.refreshAsync(false)
	}
	a.mw.Show()
	_ = a.mw.Activate()
}

func (a *App) quit() {
	a.quitting = true
	if a.pin != nil {
		a.pin.dlg.Dispose()
		a.pin = nil
	}
	if a.ni != nil {
		_ = a.ni.SetVisible(false)
		a.ni.Dispose()
	}
	a.mw.Close()
}

func (a *App) balloon(title, msg string) {
	if a.ni != nil {
		_ = a.ni.ShowInfo(title, msg)
	}
}

func (a *App) refreshPinAction() {
	if a.pinAction != nil {
		_ = a.pinAction.SetChecked(a.pin != nil)
	}
}
