//go:build !linux

package handler

// freeDiskBytes is not checked off Linux (the server ships as a Linux
// container); uploads are then always allowed by the disk check.
func freeDiskBytes(string) (uint64, bool) { return 0, false }
