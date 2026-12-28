// The launcher's single executable: it carries the launcher's jar, LWJGL and a small Java inside (payload.tar.zst, made by
// ../pack.sh), unpacks them once into the launcher's own folder and starts them. Nothing of a game is used to run it.
package main

import (
	"archive/tar"
	"bytes"
	_ "embed"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"time"

	"github.com/klauspost/compress/zstd"
)

//go:embed payload.tar.zst
var payload []byte

//go:embed payload.id
var payloadID string

func main() {
	if err := run(); err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		alert("The launcher cannot start: " + err.Error())
		os.Exit(1)
	}
}

// ownFolder is Model.ownFolder: no game writes there.
func ownFolder() (string, error) {
	home, err := os.UserHomeDir()
	if err != nil {
		return "", err
	}
	switch runtime.GOOS {
	case "windows":
		if d := os.Getenv("LOCALAPPDATA"); d != "" {
			return filepath.Join(d, "pzopt-launcher"), nil
		}
		return filepath.Join(home, "AppData", "Local", "pzopt-launcher"), nil
	case "darwin":
		return filepath.Join(home, "Library", "Application Support", "pzopt-launcher"), nil
	}
	if d := os.Getenv("XDG_DATA_HOME"); strings.HasPrefix(d, "/") {
		return filepath.Join(d, "pzopt-launcher"), nil
	}
	return filepath.Join(home, ".local", "share", "pzopt-launcher"), nil
}

func run() error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	if real, err := filepath.EvalSymlinks(exe); err == nil {
		exe = real
	}
	if len(os.Args) == 4 && os.Args[1] == "--make-shortcut" { // Shortcuts.kt, on Windows
		at, err := makeShortcut(exe, os.Args[2], os.Args[3])
		if err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		fmt.Println(at)
		return nil
	}
	own, err := ownFolder()
	if err != nil {
		return err
	}
	versions := filepath.Join(own, "app")
	id := strings.TrimSpace(payloadID)
	app := filepath.Join(versions, id)
	if _, err := os.Stat(filepath.Join(app, "complete")); err != nil {
		if err := unpack(versions, app); err != nil {
			return fmt.Errorf("unpacking into %s: %w", versions, err)
		}
	}
	now := time.Now()
	_ = os.Chtimes(filepath.Join(app, "complete"), now, now)
	clean(versions, id)

	args := []string{"-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Dpzopt.launcher.exe=" + exe}
	if runtime.GOOS == "darwin" {
		args = append(args, "-XstartOnFirstThread") // GLFW needs the main thread on macOS
	}
	if runtime.GOOS == "windows" { // Java gets its arguments in the PC's code page: other letters in a path come as "?"
		os.Setenv("PZOPT_LAUNCHER_EXE", exe)
		os.Unsetenv("PZOPT_LAUNCHER_PLAY")
		if len(os.Args) == 3 && os.Args[1] == "--play" {
			os.Setenv("PZOPT_LAUNCHER_PLAY", os.Args[2])
		}
	}
	args = append(args, "-cp", filepath.Join(app, "lib", "*"), "pzopt.launcher.MainKt")
	return start(filepath.Join(app, "runtime", "bin", java), append(args, os.Args[1:]...))
}

// unpack writes the payload beside its place and renames it when complete.
func unpack(versions, app string) error {
	if err := os.MkdirAll(versions, 0o755); err != nil {
		return err
	}
	tmp, err := os.MkdirTemp(versions, ".new-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(tmp)
	z, err := zstd.NewReader(bytes.NewReader(payload))
	if err != nil {
		return err
	}
	defer z.Close()
	r := tar.NewReader(z)
	for {
		h, err := r.Next()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return err
		}
		if !filepath.IsLocal(h.Name) {
			return fmt.Errorf("bad name %q", h.Name)
		}
		to := filepath.Join(tmp, h.Name)
		switch h.Typeflag {
		case tar.TypeDir:
			err = os.MkdirAll(to, 0o755)
		case tar.TypeReg:
			if err = os.MkdirAll(filepath.Dir(to), 0o755); err == nil {
				err = write(to, r, os.FileMode(h.Mode&0o755))
			}
		default:
			err = fmt.Errorf("%s: a %c entry", h.Name, h.Typeflag)
		}
		if err != nil {
			return err
		}
	}
	if err := os.WriteFile(filepath.Join(tmp, "complete"), nil, 0o644); err != nil {
		return err
	}
	_ = os.Chmod(tmp, 0o755)
	if _, err := os.Stat(app); err == nil { // a copy that lost its "complete"
		_ = os.RemoveAll(app)
	}
	if err := os.Rename(tmp, app); err != nil {
		if _, e := os.Stat(filepath.Join(app, "complete")); e == nil {
			return nil // another start was faster
		}
		return err
	}
	return nil
}

func write(to string, r io.Reader, mode os.FileMode) error {
	f, err := os.OpenFile(to, os.O_CREATE|os.O_WRONLY|os.O_EXCL, mode)
	if err != nil {
		return err
	}
	if _, err = io.Copy(f, r); err != nil {
		f.Close()
		return err
	}
	return f.Close()
}

// clean removes versions not started for a week: one that is still open keeps its files.
func clean(versions, id string) {
	list, _ := os.ReadDir(versions)
	for _, e := range list {
		if e.Name() == id || !e.IsDir() {
			continue
		}
		at := filepath.Join(versions, e.Name(), "complete")
		if strings.HasPrefix(e.Name(), ".new-") {
			at = filepath.Join(versions, e.Name())
		}
		if s, err := os.Stat(at); err != nil || time.Since(s.ModTime()) > 7*24*time.Hour {
			_ = os.RemoveAll(filepath.Join(versions, e.Name()))
		}
	}
}
