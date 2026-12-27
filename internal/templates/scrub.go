package templates

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// ErrInvalidScrubPath is returned when a caller passes an unsafe scrub path.
var ErrInvalidScrubPath = errors.New("invalid scrub path")

// ScrubResult summarizes entries removed during rootfs sanitization.
type ScrubResult struct {
	RemovedEntries int      `json:"removed_entries"`
	Paths          []string `json:"paths"`
}

func validateRelScrubPath(raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", fmt.Errorf("%w: empty path", ErrInvalidScrubPath)
	}
	trimmed = strings.TrimPrefix(trimmed, "/")
	if trimmed == "" || strings.ContainsRune(trimmed, 0) || strings.Contains(trimmed, "\\") {
		return "", fmt.Errorf("%w: %q", ErrInvalidScrubPath, raw)
	}
	clean := filepath.Clean(trimmed)
	if clean == "." || clean == ".." || strings.HasPrefix(clean, "../") || strings.Contains(clean, "/../") || filepath.IsAbs(clean) {
		return "", fmt.Errorf("%w: traversal rejected for %q", ErrInvalidScrubPath, raw)
	}
	return clean, nil
}

func removeDirChildren(dir string) (int, error) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return 0, nil
		}
		return 0, err
	}
	removed := 0
	for _, entry := range entries {
		target := filepath.Join(dir, entry.Name())
		if err := os.RemoveAll(target); err != nil {
			return removed, err
		}
		removed++
	}
	return removed, nil
}

func removeMatching(dir string, prefix string) (int, error) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return 0, nil
		}
		return 0, err
	}
	removed := 0
	for _, entry := range entries {
		if strings.HasPrefix(entry.Name(), prefix) {
			if err := os.RemoveAll(filepath.Join(dir, entry.Name())); err != nil {
				return removed, err
			}
			removed++
		}
	}
	return removed, nil
}

// ScrubRootfs deterministically removes transient files, shell histories, SSH host keys,
// apt caches, and all user workspace content under /home/* from a staged rootfs copy.
// It operates strictly inside diffDir and never touches the source sandbox or live host.
func ScrubRootfs(diffDir string, extraScrubPaths []string) (ScrubResult, error) {
	absRoot, err := filepath.Abs(diffDir)
	if err != nil {
		return ScrubResult{}, fmt.Errorf("resolve diffDir: %w", err)
	}

	res := ScrubResult{Paths: []string{}}
	dirClearTargets := []string{
		"tmp",
		"var/tmp",
		"var/cache/apt/archives",
		"home",
	}
	for _, rel := range dirClearTargets {
		n, err := removeDirChildren(filepath.Join(absRoot, rel))
		if err != nil {
			return res, fmt.Errorf("scrub %s: %w", rel, err)
		}
		if n > 0 {
			res.RemovedEntries += n
			res.Paths = append(res.Paths, "/"+rel+"/*")
		}
	}

	// Explicitly remove root shell histories.
	for _, rel := range []string{"root/.bash_history", "root/.zsh_history"} {
		target := filepath.Join(absRoot, rel)
		if _, err := os.Lstat(target); err == nil {
			if err := os.RemoveAll(target); err != nil {
				return res, fmt.Errorf("scrub %s: %w", rel, err)
			}
			res.RemovedEntries++
			res.Paths = append(res.Paths, "/"+rel)
		}
	}

	// Remove generated SSH host keys so cloned templates regenerate unique identities.
	if n, err := removeMatching(filepath.Join(absRoot, "etc/ssh"), "ssh_host_"); err != nil {
		return res, fmt.Errorf("scrub etc/ssh/ssh_host_*: %w", err)
	} else if n > 0 {
		res.RemovedEntries += n
		res.Paths = append(res.Paths, "/etc/ssh/ssh_host_*")
	}

	// Apply caller-supplied relative scrub paths after strict traversal checks.
	for _, raw := range extraScrubPaths {
		rel, err := validateRelScrubPath(raw)
		if err != nil {
			return res, err
		}
		target := filepath.Join(absRoot, rel)
		// Double-check containment after clean join.
		if !strings.HasPrefix(target, absRoot+string(os.PathSeparator)) {
			return res, fmt.Errorf("%w: %q escapes rootfs", ErrInvalidScrubPath, raw)
		}
		if _, err := os.Lstat(target); err == nil {
			if err := os.RemoveAll(target); err != nil {
				return res, fmt.Errorf("scrub extra %s: %w", rel, err)
			}
			res.RemovedEntries++
			res.Paths = append(res.Paths, "/"+rel)
		}
	}

	return res, nil
}
