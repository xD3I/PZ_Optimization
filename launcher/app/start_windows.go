package main

import (
	"errors"
	"os"
	"os/exec"
	"syscall"
	"unsafe"
)

const java = "javaw.exe"

// start starts the launcher and ends, so an update can replace this file; with arguments (tests) it waits for it.
func start(program string, args []string) error {
	c := exec.Command(program, args...)
	c.Stdout, c.Stderr = os.Stdout, os.Stderr
	if len(os.Args) == 1 {
		return c.Start()
	}
	err := c.Run()
	var e *exec.ExitError
	if errors.As(err, &e) {
		os.Exit(e.ExitCode())
	}
	return err
}

func alert(text string) {
	t, _ := syscall.UTF16PtrFromString(text)
	title, _ := syscall.UTF16PtrFromString("PZ Optimization")
	_, _, _ = syscall.NewLazyDLL("user32.dll").NewProc("MessageBoxW").Call(0, uintptr(unsafe.Pointer(t)), uintptr(unsafe.Pointer(title)), 0x10)
}
