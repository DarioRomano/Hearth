package hearth

import (
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
)

// Folders on the NAS outside Hearth's own data: where backups go, and any
// other folder the owner names on the admin page.
//
// The Synology package has one shared folder of its own, "hearth" (the
// data-share entry in synology/conf/resource): DSM makes it, lets the
// package's user write there, and keeps it when Hearth is uninstalled. The
// start script passes its path on as HEARTH_SHARE.

// sharedFolder is HEARTH_SHARE: "" except in the Synology package.
func sharedFolder() string { return strings.TrimSpace(os.Getenv("HEARTH_SHARE")) }

// folderProblem says in plain words why Hearth can't read (or, with write,
// write to) a folder, and what to do about it; "" when it can.
func folderProblem(dir string, write bool) string {
	if !filepath.IsAbs(dir) {
		return "The folder needs its full path, like /volume1/backups/hearth, not \"" + dir + "\"."
	}
	info, err := os.Stat(dir)
	switch {
	case errors.Is(err, fs.ErrNotExist):
		return "There is no folder " + dir + "."
	case errors.Is(err, fs.ErrPermission):
		return notAllowed("open", dir, write)
	case err != nil:
		return "The folder " + dir + " can't be opened (" + reason(err) + ")."
	case !info.IsDir():
		return dir + " is a file, not a folder."
	}
	if _, err := os.ReadDir(dir); errors.Is(err, fs.ErrPermission) {
		return notAllowed("read", dir, write)
	} else if err != nil {
		return "The folder " + dir + " can't be read (" + reason(err) + ")."
	}
	if !write {
		return ""
	}
	// Permission bits don't tell on a NAS (DSM uses access lists): try it.
	f, err := os.CreateTemp(dir, ".hearth-test-*")
	if errors.Is(err, fs.ErrPermission) {
		return notAllowed("write to", dir, write)
	} else if err != nil {
		return "Hearth can't write to " + dir + " (" + reason(err) + ")."
	}
	f.Close()
	_ = os.Remove(f.Name())
	return ""
}

func notAllowed(what, dir string, write bool) string {
	s := "Hearth isn't allowed to " + what + " " + dir + ". "
	if sharedFolder() == "" {
		return s + "Give the user Hearth runs as access to it."
	}
	access := "Read only"
	if write {
		access = "Read/Write"
	}
	return s + "In DSM, open Control Panel, Shared Folder, edit that folder, and under Permissions choose System internal user and give hearth " + access + "."
}

// reason is an error without the path in front ("no space left on device").
func reason(err error) string {
	var p *fs.PathError
	if errors.As(err, &p) {
		return p.Err.Error()
	}
	var l *os.LinkError
	if errors.As(err, &l) {
		return l.Err.Error()
	}
	return err.Error()
}

// inside reports whether dir is parent, or somewhere in it, links followed.
func inside(dir, parent string) bool {
	real := func(p string) string {
		if r, err := filepath.EvalSymlinks(p); err == nil {
			p = r
		}
		if a, err := filepath.Abs(p); err == nil {
			p = a
		}
		return p
	}
	rel, err := filepath.Rel(real(parent), real(dir))
	return err == nil && rel != ".." && !strings.HasPrefix(rel, ".."+string(filepath.Separator))
}
