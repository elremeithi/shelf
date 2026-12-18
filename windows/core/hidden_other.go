//go:build !windows

package core

func isHiddenFile(string) bool { return false }
func markHidden(string)        {}
func unmarkHidden(string)      {}
