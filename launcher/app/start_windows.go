package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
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

// object is a COM object: a pointer to the table of its methods.
type object struct{ methods *[21]uintptr }

// call calls one of them; the directive keeps what the arguments point at in its place meanwhile.
//
//go:uintptrescapes
func (o *object) call(method int, args ...uintptr) error {
	r, _, _ := syscall.SyscallN(o.methods[method], append([]uintptr{uintptr(unsafe.Pointer(o))}, args...)...)
	if int32(r) < 0 {
		return fmt.Errorf("Windows error %#x", uint32(r))
	}
	return nil
}

// makeShortcut puts a .lnk on the desktop that starts exe with --play worktree, and says where it is. Through the shell's own
// object, not PowerShell: that is forbidden on some PCs, and its way of making one loses letters that are not in the code page.
func makeShortcut(exe, name, worktree string) (string, error) {
	if strings.ContainsAny(worktree, "\"") || strings.ContainsAny(name, `\/:*?"<>|`) {
		return "", errors.New("not a name Windows knows")
	}
	runtime.LockOSThread()
	ole, shell := syscall.NewLazyDLL("ole32.dll"), syscall.NewLazyDLL("shell32.dll")
	ole.NewProc("CoInitializeEx").Call(0, 2)
	desktop := syscall.GUID{Data1: 0xB4BFCC3A, Data2: 0xDB2C, Data3: 0x424C, Data4: [8]byte{0xB0, 0x29, 0x7F, 0xE9, 0x9A, 0x87, 0xC6, 0x41}}
	var folder *uint16
	if r, _, _ := shell.NewProc("SHGetKnownFolderPath").Call(uintptr(unsafe.Pointer(&desktop)), 0x8000, 0, uintptr(unsafe.Pointer(&folder))); int32(r) < 0 || folder == nil {
		return "", fmt.Errorf("Windows does not say where the desktop is (%#x)", uint32(r))
	}
	dir := syscall.UTF16ToString(unsafe.Slice(folder, 32768)[:length(folder)])

	class := syscall.GUID{Data1: 0x00021401, Data4: [8]byte{0xC0, 0, 0, 0, 0, 0, 0, 0x46}}
	shellLink := syscall.GUID{Data1: 0x000214F9, Data4: [8]byte{0xC0, 0, 0, 0, 0, 0, 0, 0x46}}
	persistFile := syscall.GUID{Data1: 0x0000010B, Data4: [8]byte{0xC0, 0, 0, 0, 0, 0, 0, 0x46}}
	var link, file *object
	if r, _, _ := ole.NewProc("CoCreateInstance").Call(uintptr(unsafe.Pointer(&class)), 0, 1, uintptr(unsafe.Pointer(&shellLink)), uintptr(unsafe.Pointer(&link))); int32(r) < 0 || link == nil {
		return "", fmt.Errorf("Windows cannot make shortcuts (%#x)", uint32(r))
	}
	// IShellLinkW: 20 SetPath, 11 SetArguments, 9 SetWorkingDirectory, 7 SetDescription
	for _, s := range []struct {
		method int
		text   string
	}{{20, exe}, {11, `--play "` + worktree + `"`}, {9, worktree}, {7, name}} {
		t, err := syscall.UTF16PtrFromString(s.text)
		if err != nil {
			return "", err
		}
		if err := link.call(s.method, uintptr(unsafe.Pointer(t))); err != nil {
			return "", err
		}
	}
	if err := link.call(0, uintptr(unsafe.Pointer(&persistFile)), uintptr(unsafe.Pointer(&file))); err != nil {
		return "", err
	}
	at := filepath.Join(dir, name+".lnk")
	for i := 2; ; i++ { // a name that is taken is another worktree's
		if _, err := os.Lstat(at); err != nil {
			break
		}
		at = filepath.Join(dir, fmt.Sprintf("%s (%d).lnk", name, i))
	}
	t, err := syscall.UTF16PtrFromString(at)
	if err != nil {
		return "", err
	}
	return at, file.call(6, uintptr(unsafe.Pointer(t)), 1) // IPersistFile.Save
}

func length(p *uint16) int {
	n := 0
	for *(*uint16)(unsafe.Add(unsafe.Pointer(p), 2*n)) != 0 {
		n++
	}
	return n
}
