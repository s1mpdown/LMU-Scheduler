package main

import "testing"

// The minimise-to-tray restore decision (see panel.go): a panel
// hidden while iconic must be un-minimised before it is shown, or
// it comes back still minimised and the ticker hides it again;
// a panel hidden in its normal state takes the plain Show().
func TestPanelRestoreFor(t *testing.T) {
	if got := panelRestoreFor(true); got != panelRestoreUnminimise {
		t.Errorf("iconic window: got restore path %d, want panelRestoreUnminimise", got)
	}
	if got := panelRestoreFor(false); got != panelRestoreShow {
		t.Errorf("normal window: got restore path %d, want panelRestoreShow", got)
	}
}
