//go:build windows

package main

// Autostart registration + self-update housekeeping.
//
// Autostart uses the per-user Run key (HKCU\...\CurrentVersion\Run) —
// no admin rights, no installer. It is (re)asserted on every launch so
// it self-heals when the .exe is moved or replaced by an update (the
// value always points at the currently-running file). This is the same
// mechanism RTSS and most tray utilities use.

import (
	"os"
	"path/filepath"

	"golang.org/x/sys/windows/registry"
)

const runKeyPath = `Software\Microsoft\Windows\CurrentVersion\Run`
const runValueName = "LMU Scheduler"

func registerAutostart() {
	exe := exePath()
	if exe == "" {
		return
	}
	key, _, err := registry.CreateKey(registry.CURRENT_USER, runKeyPath,
		registry.SET_VALUE|registry.QUERY_VALUE)
	if err != nil {
		return
	}
	defer key.Close()
	_ = key.SetStringValue(runValueName, `"`+exe+`"`)
}

// cleanupOldVersions removes "*.exe.old" files left behind by the
// self-update rename dance (see updater.go).
func cleanupOldVersions() {
	exe := exePath()
	if exe == "" {
		return
	}
	dir := filepath.Dir(exe)
	matches, _ := filepath.Glob(filepath.Join(dir, "LMU-Scheduler-Windows-v*.exe.old"))
	for _, m := range matches {
		_ = os.Remove(m)
	}
}
