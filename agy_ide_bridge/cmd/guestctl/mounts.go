package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"
)

var (
	mountError  = errors.New("mount")
	storageCard = regexp.MustCompile(`^/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}/`)
)

// The caller cannot supply a raw engine bind specification. The writable
// projects mapping and built-in read-only presets have their own parsers.
type folderMount struct {
	Source   string `json:"source"`
	Target   string `json:"target"`
	ReadOnly bool   `json:"readOnly"`
	Owner    *int   `json:"owner,omitempty"`
}

func cleanFolder(p string) bool {
	if !utf8.ValidString(p) || !filepath.IsAbs(p) || filepath.Clean(p) != p || strings.ContainsAny(p, ":,\\") {
		return false
	}
	for _, c := range p {
		if unicode.IsControl(c) || unicode.Is(unicode.Cf, c) || c == '\u2028' || c == '\u2029' {
			return false
		}
	}
	for _, part := range strings.Split(p, "/") {
		if strings.TrimSpace(part) != part {
			return false
		}
	}
	return true
}

func validSource(p string) bool {
	if !cleanFolder(p) {
		return false
	}
	rel, ok := strings.CutPrefix(p, android+"/")
	if !ok {
		prefix := storageCard.FindString(p)
		if prefix == "" {
			return false
		}
		rel = p[len(prefix):]
	}
	// Private application data is not a storage-picker destination.
	low := strings.ToLower(rel)
	return low != "" && (low != "android" && !strings.HasPrefix(low, "android/") ||
		low == "android/media" || strings.HasPrefix(low, "android/media/"))
}

func validTarget(p string) bool {
	return cleanFolder(p) && (strings.HasPrefix(p, "/mnt/") || strings.HasPrefix(p, "/media/") || strings.HasPrefix(p, "/srv/"))
}

func (m folderMount) valid(isolated bool) bool {
	return validSource(m.Source) && validTarget(m.Target) &&
		(m.Owner == nil || isolated && *m.Owner >= 0 && *m.Owner <= 65535)
}

func (m folderMount) spec() string {
	access := ":rw"
	if m.ReadOnly {
		access = ":ro"
	}
	if m.Owner != nil {
		access += fmt.Sprintf(":owner=%d", *m.Owner)
	}
	return m.Source + ":" + m.Target + access
}

// On each start the engine rewrites :rw as the default (no flag), uses
// :owner for :owner=0, and sorts entries by destination.
func parseMount(entry string, isolated bool) (folderMount, error) {
	parts := strings.Split(entry, ":")
	if len(parts) < 2 || len(parts) > 4 {
		return folderMount{}, mountError
	}
	m := folderMount{Source: parts[0], Target: parts[1]}
	fields := parts[2:]
	if len(fields) > 0 && (fields[0] == "ro" || fields[0] == "rw") {
		m.ReadOnly = fields[0] == "ro"
		fields = fields[1:]
	}
	if len(fields) > 0 {
		if len(fields) != 1 {
			return folderMount{}, mountError
		}
		uid := 0
		if fields[0] != "owner" {
			n, err := strconv.Atoi(strings.TrimPrefix(fields[0], "owner="))
			if err != nil || "owner="+strconv.Itoa(n) != fields[0] {
				return folderMount{}, mountError
			}
			uid = n
		}
		m.Owner = &uid
	}
	if !m.valid(isolated) {
		return folderMount{}, mountError
	}
	return m, nil
}

func overlaps(a, b string) bool {
	return a == b || strings.HasPrefix(a, b+"/") || strings.HasPrefix(b, a+"/")
}

func (m folderMount) overlaps(other folderMount) bool {
	return overlaps(strings.ToLower(m.Source), strings.ToLower(other.Source)) || overlaps(m.Target, other.Target)
}

func (o options) validMounts(isolated bool) bool {
	if len(o.Mounts) > 16 {
		return false
	}
	size := 0
	for i, m := range o.Mounts {
		if !m.valid(isolated) || slices.ContainsFunc(o.Mounts[:i], m.overlaps) {
			return false
		}
		size += len(m.spec()) + 1
		for _, id := range o.Shares {
			parts := strings.Split(bind(id), ":")
			if m.overlaps(folderMount{Source: parts[0], Target: parts[1]}) {
				return false
			}
		}
	}
	// Leave room in the config line for mandatory projects and presets.
	return size <= 1400
}

func (m folderMount) available() bool {
	return validSource(m.Source) && canonicalDir(m.Source)
}

func canonicalDir(path string) bool {
	resolved, e := filepath.EvalSymlinks(path)
	fi, err := os.Lstat(path)
	return e == nil && resolved == path && err == nil && fi.IsDir()
}

func sameMount(a, b folderMount) bool {
	return a.Source == b.Source && a.Target == b.Target && a.ReadOnly == b.ReadOnly &&
		(a.Owner == b.Owner || a.Owner != nil && b.Owner != nil && *a.Owner == *b.Owner)
}

// Inspect and removal must remain possible when a card has been unplugged.
func (g *guest) validateMounts() error {
	next := g.Settings
	if len(g.state.Settings.Mounts) > 0 && next.Mounts == nil {
		return invalid
	}
	if !next.validMounts(g.state.Isolated) {
		return mountError
	}
	for _, m := range next.Mounts {
		if !m.available() {
			return mountError
		}
		if slices.ContainsFunc(g.state.Settings.Mounts, func(old folderMount) bool { return sameMount(old, m) }) {
			continue
		}
		if m.Owner != nil && !g.state.CanMapOwner {
			return mountError
		}
		if !m.ReadOnly && g.Confirm != g.Name {
			return invalid
		}
	}
	return nil
}

// Validate even when networking is disabled. Read the source and user mapping
// from the locked guest directory, never from launch arguments.
func checkStartMounts(name, dir, raw string) error {
	profile, err := read(dir + "/.antigem-system")
	if err != nil {
		if _, e := os.Lstat(dir + "/.antigem-system"); !os.IsNotExist(e) || name != "ubuntu-2404" {
			return mountError
		}
		profile = "ubuntu-24.04\n"
	}
	profile = strings.TrimSuffix(profile, "\n")
	share, err := read(dir + "/.antigem-projects")
	g := guest{request: request{Name: name, Profile: profile}, dir: dir, raw: raw}
	if err != nil || !profileRE.MatchString(profile) || g.parse(share) != nil {
		return mountError
	}
	return g.state.Settings.checkSources()
}

func (o options) checkSources() error {
	for _, m := range o.Mounts {
		if !m.available() {
			return mountError
		}
	}
	return nil
}
