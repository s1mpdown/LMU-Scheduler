//go:build !windows

package main

import "os/exec"

// hideWindow is a no-op off Windows (tests / cross-compile checks).
func hideWindow(cmd *exec.Cmd) {}
