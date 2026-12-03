package main

// Panel restore planning — pure logic, no Win32 (the calls live in
// main.go's showPanel, which carries the windows build tag).
//
// The bug this guards: the panel tucks into the tray on minimise by
// HIDING the window while it is still in the minimised (iconic)
// state. Hiding does not clear that state, and a plain Show()
// (walk issues SW_SHOWNA — "display in current state") would bring
// the window back still minimised, whereupon the next onTick sees
// visible+iconic and hides it again — the panel could never be
// reopened. So the restore path depends on the state the window
// was left in, and that decision is what lives here.

// panelRestore is how showPanel must bring the panel back.
type panelRestore int

const (
	// panelRestoreShow: the window is hidden in its normal state
	// (closed to the tray) — a plain Show() restores it.
	panelRestoreShow panelRestore = iota
	// panelRestoreUnminimise: the window is hidden AND still iconic
	// (tucked away by minimising) — it must first be restored out
	// of the iconic state (ShowWindow SW_RESTORE), then shown.
	panelRestoreUnminimise
)

// panelRestoreFor picks the restore path from whether the window
// is currently minimised (iconic).
func panelRestoreFor(iconic bool) panelRestore {
	if iconic {
		return panelRestoreUnminimise
	}
	return panelRestoreShow
}
