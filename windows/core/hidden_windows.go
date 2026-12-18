//go:build windows

package core

import "golang.org/x/sys/windows"

// isHiddenFile reports files Windows marks hidden or system; they are not synced.
func isHiddenFile(p string) bool {
	u, err := windows.UTF16PtrFromString(p)
	if err != nil {
		return false
	}
	a, err := windows.GetFileAttributes(u)
	return err == nil && a&(windows.FILE_ATTRIBUTE_HIDDEN|windows.FILE_ATTRIBUTE_SYSTEM) != 0
}

func setHidden(p string, on bool) {
	u, err := windows.UTF16PtrFromString(p)
	if err != nil {
		return
	}
	a, err := windows.GetFileAttributes(u)
	if err != nil {
		return
	}
	if on {
		a |= windows.FILE_ATTRIBUTE_HIDDEN
	} else {
		a &^= windows.FILE_ATTRIBUTE_HIDDEN
	}
	windows.SetFileAttributes(u, a)
}

// Unfinished downloads are hidden from Explorer.
func markHidden(p string)   { setHidden(p, true) }
func unmarkHidden(p string) { setHidden(p, false) }
