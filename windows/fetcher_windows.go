//go:build windows

package main

import (
	"os/exec"
	"syscall"
)

// hideWindow keeps the headless Edge render from flashing a console
// window over the desktop.
func hideWindow(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
}
