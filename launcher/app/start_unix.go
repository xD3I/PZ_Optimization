//go:build !windows

package main

import (
	"errors"
	"os"
	"os/exec"
	"runtime"
	"syscall"
)

const java = "java"

// start becomes the launcher: one process, whatever watches it.
func start(program string, args []string) error {
	return syscall.Exec(program, append([]string{program}, args...), os.Environ())
}

func makeShortcut(exe, name, worktree string) (string, error) {
	return "", errors.New("only Windows shortcuts are made here")
}

// alert shows a message for somebody who started this without a terminal.
func alert(text string) {
	if s, err := os.Stderr.Stat(); err == nil && s.Mode()&os.ModeCharDevice != 0 {
		return
	}
	if runtime.GOOS == "darwin" {
		_ = exec.Command("osascript", "-e", "on run a", "-e", `display alert "PZ Optimization" message (item 1 of a)`, "-e", "end run", text).Run()
		return
	}
	for _, c := range [][]string{
		{"kdialog", "--title", "PZ Optimization", "--error", text},
		{"zenity", "--error", "--no-markup", "--title=PZ Optimization", "--text=" + text},
		{"notify-send", "PZ Optimization", text},
	} {
		if _, err := exec.LookPath(c[0]); err == nil {
			_ = exec.Command(c[0], c[1:]...).Run()
			return
		}
	}
}
