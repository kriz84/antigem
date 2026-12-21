package main

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"golang.org/x/sys/unix"
)

// Read host storage once for the catalog. Only folders accepted by render are offered.
type setupStorage struct {
	Routers      []string  `json:"routers,omitempty"`
	HasIPv6Ports bool      `json:"hasIpv6Ports"`
	Online       []cpuCore `json:"online"`
	Free         int64     `json:"free"`
	Filesystem   string    `json:"filesystem"`
	Available    []string  `json:"available"`
}

func availableFolders() []string {
	result := []string{}
	for _, folder := range folders {
		if available(folder) {
			result = append(result, folder)
		}
	}
	return result
}

func setupInfo() error {
	var disk unix.Statfs_t
	if os.Geteuid() != 0 || !privateDir(base) || !privateDir(base+"/Containers") {
		return invalid
	}
	if err := unix.Statfs(base+"/Containers", &disk); err != nil {
		return err
	}
	fs := map[int64]string{0xf2f52010: "f2fs", 0xef53: "ext4", 0x9123683e: "btrfs"}[int64(disk.Type)]
	return json.NewEncoder(os.Stdout).Encode(setupStorage{
		Routers: routerNames(), HasIPv6Ports: ipv6PortFilters(),
		Free: int64(disk.Bavail) * int64(disk.Bsize), Filesystem: fs, Available: availableFolders(), Online: onlineCores(),
	})
}

var stageName = regexp.MustCompile(`^\.ubuntu\.[a-zA-Z0-9]{6}$`)

func installRequest(stage, raw string) (request, error) {
	var r request
	if !stageName.MatchString(stage) || len(raw) > 16384 || json.Unmarshal([]byte(raw), &r) != nil ||
		r.Action != "install" || !nameRE.MatchString(r.Name) || !profileRE.MatchString(r.Profile) || r.PID != 0 ||
		(r.Settings.Network == "none" && (r.Settings.DNS != "" || r.Settings.NatIP != "" || len(r.Settings.Forwards) != 0 || len(r.Settings.Upstreams) != 0)) {
		return request{}, invalid
	}
	return r, nil
}

// ubuntu.sh has already unmounted the private rootfs. The guest is not visible
// to the engine until both the initial settings and the workspace agree.
func publish(stage, raw string) error {
	r, err := installRequest(stage, raw)
	if err != nil || os.Geteuid() != 0 {
		return invalid
	}
	const parent = base + "/Containers"
	dir := base + "/" + stage
	dest := parent + "/" + r.Name
	for _, p := range []string{filepath.Dir(base), base, parent, dir} {
		if !privateDir(p) {
			return invalid
		}
	}
	marker, err := read(base + "/.antigem-engine")
	if err != nil || strings.TrimSpace(marker) != "antigem-v1" {
		return invalid
	}
	profile, err := read(dir + "/.antigem-system")
	if err != nil || profile != r.Profile+"\n" {
		return changed
	}
	projects, err := read(dir + "/.antigem-projects")
	if err != nil {
		return err
	}
	cfg, err := read(dir + "/container.config")
	if err != nil {
		return err
	}
	g := guest{request: r, dir: dest, raw: cfg}
	if err = g.parseAt(projects, dir); err != nil {
		return err
	}
	if g.customNAT || g.state.Settings.Network != "nat" || g.state.Settings.NatIP != "" || len(g.state.Settings.Forwards) != 0 ||
		len(g.state.Settings.Upstreams) != 0 ||
		g.fields["enable_hw_access"] != "0" || g.fields["selinux_permissive"] != "0" {
		return invalid
	}
	if g.state.Image != 0 {
		fi, err := regular(dir + "/rootfs.img")
		if err != nil || fi.Size() <= 0 {
			return invalid
		}
	}
	g.probe()
	if !g.state.CanNetwork || r.Settings.Network == "nat" && !r.Settings.DisableIPv6 && !g.state.HasIPv6 {
		return unsupported
	}
	content, err := g.render()
	if err != nil {
		return err
	}
	if err = os.WriteFile(dir+"/container.config", []byte(content), 0600); err != nil {
		return err
	}

	// Serialize reservations with edits and restores, then publish without
	// replacing even an empty directory that appeared during the download.
	lock, err := os.Open(parent)
	if err != nil {
		return err
	}
	defer lock.Close()
	if unix.Flock(int(lock.Fd()), unix.LOCK_EX|unix.LOCK_NB) != nil {
		return busy
	}
	if !lockedPath(lock, parent) {
		return changed
	}
	if err = r.Settings.checkRouter(); err != nil {
		return err
	}
	if err = checkReservations(r.Name, r.Settings.NatIP, r.Settings.Forwards); err != nil {
		return err
	}
	if err = r.Settings.checkSources(); err != nil {
		return err
	}
	return unix.Renameat2(unix.AT_FDCWD, dir, unix.AT_FDCWD, dest, unix.RENAME_NOREPLACE)
}

func installExit(err error) int {
	switch {
	case err == nil:
		return 0
	case errors.Is(err, busy):
		return 48
	case errors.Is(err, addressTaken):
		return 54
	case errors.Is(err, portTaken):
		return 55
	case errors.Is(err, mountError):
		return 57
	case errors.Is(err, gatewayInvalid):
		return 60
	case errors.Is(err, routerInUse):
		return 62
	case errors.Is(err, networkUnknown):
		return 56
	case errors.Is(err, ipv6PortsUnavailable):
		return 59
	case errors.Is(err, unix.EEXIST):
		return 46
	case errors.Is(err, unix.ENOSPC):
		return 51
	default:
		return 45
	}
}
