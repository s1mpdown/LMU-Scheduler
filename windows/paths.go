package main

import (
	"os"
	"path/filepath"
)

// exePath: absolute path of the currently-running executable.
func exePath() string {
	exe, err := os.Executable()
	if err != nil {
		return ""
	}
	abs, err := filepath.Abs(exe)
	if err != nil {
		return exe
	}
	return abs
}
