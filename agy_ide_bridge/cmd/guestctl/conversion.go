package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"

	"golang.org/x/sys/unix"
)

// A stopped image is converted on a private copy. Publishing exchanges the
// complete directories, so even after power loss the config, owner marker and
// image always refer to the same type. Nothing under Containers is half shifted.
type conversion struct {
	Name, Profile, Source, OriginalDir, ConvertedDir, Checksum string
	Owner                                                      int
}

func (g *guest) slot() string { return base + "/.type-" + g.Name }

func lockedPath(lock *os.File, dir string) bool {
	a, e := lock.Stat()
	b, err := os.Lstat(dir)
	return e == nil && err == nil && b.IsDir() && os.SameFile(a, b)
}

func directoryID(dir string) string {
	info, err := os.Lstat(dir)
	if err != nil || !info.IsDir() {
		return ""
	}
	st := info.Sys().(*syscall.Stat_t)
	return fmt.Sprintf("%d:%d", st.Dev, st.Ino)
}

func (g *guest) canConvert(caps map[string]json.RawMessage) bool {
	if g.state.Resources.Custom || g.state.Image == 0 || g.owner < 10000 || g.owner > 65533 || g.state.TypeCopy != "" || g.customNAT {
		return false
	}
	for _, k := range []string{"requirements_met", "loop", "ext4", "user_ns", "idmapped_binds", "seccomp", "cgroup2", "mnt_ns"} {
		if string(caps[k]) != "1" {
			return false
		}
	}
	// No elevated engine options, custom init, hooks or unrecognized config
	// should become active as a side effect of changing the user namespace.
	for k, v := range g.fields {
		switch k {
		case "name", "hostname", "rootfs_path", "unprivileged", "net_mode", "static_nat_ip", "port_forwards", "upstream_interfaces",
			"uuid", "bind_mounts", "memory_limit", "dns_servers", "disable_ipv6",
			"cpuset_cpus", "allow_swap", "cpu_period", "cpu_quota", "pids_limit":
		case "run_at_boot", "enable_android_storage", "enable_hw_access", "enable_gpu_mode",
			"selinux_permissive", "force_cgroupv1", "enable_anland", "enable_virgl", "enable_x11",
			"enable_pulseaudio", "allow_sandboxing", "allow_vts", "volatile_mode", "foreground":
			if v != "0" {
				return false
			}
		default:
			return false
		}
	}
	return true
}

func (g *guest) inspectCopy() error {
	slot := g.slot()
	g.state.Revision = g.original
	if _, e := os.Lstat(slot); os.IsNotExist(e) {
		return nil
	}
	if !privateDir(slot) {
		return invalid
	}
	dir := slot + "/guest"
	raw, readErr := read(slot + "/record")
	if readErr != nil && !os.IsNotExist(readErr) {
		return damaged
	}
	key := g.original + directoryID(slot) + raw
	if marker, err := read(slot + "/storage"); err == nil {
		if !matchesStoragePair(marker, g.dir, dir) {
			return changed
		}
		key += marker
		g.state.StorageCopy = true
		g.state.CopyDirectory = directoryID(dir+"/rootfs") != "" && missing(dir+"/rootfs.img")
	} else if !os.IsNotExist(err) {
		return invalid
	} else if readErr != nil && (g.state.Router || g.state.Image == 0) && missing(dir+"/rootfs") {
		// Interrupted before writing the storage marker. No tree exists yet.
		g.state.StorageCopy = true
	}
	// A staging directory, including one left after rollback, cannot be booted
	// or used as a restore point. Only the exact recorded original qualifies.
	g.state.TypeCopy = "partial"
	if _, e := os.Lstat(dir); !os.IsNotExist(e) {
		if !privateDir(dir) {
			return invalid
		}
		key += directoryID(dir)
		for _, name := range []string{"/rootfs.img", backupName, "/container.config", "/.antigem-projects", "/.antigem-system"} {
			fi, e := regular(dir + name)
			if os.IsNotExist(e) {
				continue
			}
			if e != nil {
				return e
			}
			key += signature(fi)
			if name == backupName || name == "/rootfs.img" {
				g.state.CopySize += fi.Sys().(*syscall.Stat_t).Blocks * 512
			}
			if name == backupName {
				g.state.CopyBackup = true
			}
		}
	}
	var r conversion
	if readErr == nil {
		if json.Unmarshal([]byte(raw), &r) != nil {
			return damaged
		}
		if r.Name != g.Name || r.Profile != g.Profile || r.Owner != g.owner || r.Source != g.source {
			return changed
		}
		switch {
		case directoryID(g.dir) == r.ConvertedDir && directoryID(dir) == r.OriginalDir:
			g.state.TypeCopy = "previous"
			if config, e := read(dir + "/container.config"); e == nil {
				if fields, e := configFields(config); e == nil {
					g.state.PreviousForwards, _ = parseForwards(fields["port_forwards"])
					g.state.PreviousUpstreams, _ = parseUplinks(fields["upstream_interfaces"])
					for _, entry := range strings.Split(fields["bind_mounts"], ",") {
						if m, e := parseMount(entry, fields["unprivileged"] == "1"); e == nil && !m.ReadOnly {
							g.state.PreviousMounts = append(g.state.PreviousMounts, m)
						}
					}
				}
			}
		case directoryID(g.dir) == r.OriginalDir:
			// Original still live, before publication or after undo.
		default:
			return changed
		}
	}
	g.state.Revision = digest(key)
	return nil
}

func (g *guest) copyAction(lock *os.File) error {
	storage := g.Action == "storage" || g.state.StorageCopy
	if g.Confirm != g.Name || (!storage && g.state.Image == 0) {
		return invalid
	}
	slot, dir := g.slot(), g.slot()+"/guest"
	if g.Action == "convert" || g.Action == "storage" {
		if g.state.TypeCopy != "" || g.Action == "convert" && !g.state.CanConvert || g.Action == "storage" && !g.validStorageTarget() {
			return unsupported
		}
		if err := g.state.Settings.checkSources(); err != nil {
			return err
		}
		if (!storage && g.state.Free < g.state.Allocated+512*mib) || g.state.Free < 512*mib {
			return space
		}
		if err := knownTree(g.dir, g.state.Image == 0); err != nil {
			return err
		}
		if err := os.Mkdir(slot, 0700); err != nil {
			return err
		}
		if err := os.Mkdir(dir, 0700); err != nil {
			return err
		}
	} else if g.state.TypeCopy == "" {
		return changed
	}
	if _, err := os.Lstat(dir); err == nil {
		other, e := os.Open(dir)
		if e != nil {
			return e
		}
		g.typeLock = other
		if unix.Flock(int(other.Fd()), unix.LOCK_EX|unix.LOCK_NB) != nil || !lockedPath(other, dir) {
			return busy
		}
	} else if !os.IsNotExist(err) || g.Action != "dropcopy" {
		return changed
	}
	if err := offline(slot); err != nil {
		return err
	}
	if g.Action == "dropcopy" {
		if err := g.unchanged(); err != nil {
			return err
		}
		return dropCopy(slot, storage)
	}
	if g.Action == "storage" {
		if err := g.prepareStorage(dir); err != nil {
			return err
		}
	} else if g.Action == "convert" {
		if err := g.prepareConversion(dir); err != nil {
			return err
		}
	} else {
		if g.state.TypeCopy != "previous" {
			return changed
		}
		if err := knownTree(g.dir, g.state.Image == 0); err != nil {
			return err
		}
		if err := g.verifyOriginal(dir); err != nil {
			return err
		}
	}
	if err := g.typeLock.Sync(); err != nil {
		return err
	}
	if err := syncDir(slot); err != nil {
		return err
	}
	if err := syncDir(base); err != nil {
		return err
	}
	if err := g.unchanged(); err != nil {
		return err
	}
	if !lockedPath(lock, g.dir) || !lockedPath(g.typeLock, dir) {
		return changed
	}
	if err := offline(slot); err != nil {
		return err
	}
	if err := unix.Renameat2(unix.AT_FDCWD, g.dir, unix.AT_FDCWD, dir, unix.RENAME_EXCHANGE); err != nil {
		return err
	}
	if err := syncDir(filepath.Dir(g.dir)); err != nil {
		return err
	}
	return syncDir(slot)
}

func syncDir(path string) error {
	fd, err := os.Open(path)
	if err != nil {
		return err
	}
	defer fd.Close()
	return fd.Sync()
}

func knownTree(dir string, directory bool) error {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return err
	}
	for _, f := range entries {
		switch "/" + f.Name() {
		case "/rootfs":
			if directory {
				if directoryID(dir+"/rootfs") == "" {
					return invalid
				}
				continue
			}
			if !privateDir(dir + "/rootfs") {
				return invalid
			}
			children, e := os.ReadDir(dir + "/rootfs")
			if e != nil || len(children) != 0 {
				return busy
			}
		case "/rootfs.img", "/.antigem-system", "/.antigem-projects", "/container.config", backupName:
			if directory && (f.Name() == "rootfs.img" || "/"+f.Name() == backupName) {
				return invalid
			}
			if _, e := regular(dir + "/" + f.Name()); e != nil {
				return e
			}
		default:
			return unsupported
		}
	}
	return nil
}

// Remove individual known files only. A mounted or unexpected directory
// never becomes a recursive delete target, including after an interruption.
func dropCopy(slot string, storage bool) error {
	dir := slot + "/guest"
	if err := os.Remove(slot + "/preparing"); err != nil && !os.IsNotExist(err) {
		return err
	}
	if _, err := os.Lstat(dir); !os.IsNotExist(err) {
		directory := storage && missing(dir+"/rootfs.img")
		if err := knownTree(dir, directory); err != nil {
			return err
		}
		if err := os.Remove(slot + "/record"); err != nil && !os.IsNotExist(err) {
			return err
		}
		// Only the recorded inactive rootfs may contain a directory tree.
		// The helper holds both locks in a private, mount-free namespace.
		if directory {
			if err := removeStorageTree(dir); err != nil {
				return err
			}
		}
		for _, name := range []string{"/rootfs", "/rootfs.img", backupName, "/container.config", "/.antigem-projects", "/.antigem-system", ""} {
			if err := os.Remove(dir + name); err != nil && !os.IsNotExist(err) {
				return err
			}
		}
	}
	if err := os.Remove(slot + "/storage"); err != nil && !os.IsNotExist(err) {
		return err
	}
	if err := os.Remove(slot); err != nil {
		return err
	}
	return syncDir(base)
}

func writeNew(path, value string) error {
	out, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return err
	}
	defer out.Close()
	if _, err = out.WriteString(value); err != nil {
		return err
	}
	return out.Sync()
}

func (g *guest) convertedSettings() (string, string) {
	suffix := ""
	isolated := "0"
	if !g.state.Isolated {
		isolated = "1"
		suffix = ":owner=1000"
	}
	project := g.source + ":/home/" + strings.SplitN(g.Profile, "-", 2)[0] + "/projects:rw" + suffix
	var buf strings.Builder
	for _, line := range strings.Split(strings.TrimSuffix(g.raw, "\n"), "\n") {
		key, v, _ := strings.Cut(line, "=")
		switch key {
		case "unprivileged":
			line = key + "=" + isolated
		case "bind_mounts":
			mounts := strings.Split(v, ",")
			for i, entry := range mounts {
				if entry == g.project {
					mounts[i] = project
				} else if g.state.Isolated {
					// There is no user namespace on the privileged side. The
					// rollback copy keeps the original mapping intact.
					mounts[i], _, _ = strings.Cut(entry, ":owner")
				}
			}
			line = key + "=" + strings.Join(mounts, ",")
		}
		fmt.Fprintln(&buf, line)
	}
	return buf.String(), g.source + "\n" + strconv.Itoa(g.owner) + "\n" + isolated + "\n"
}

func (g *guest) prepareConversion(dir string) error {
	img, err := os.Open(g.dir + "/rootfs.img")
	if err != nil {
		return err
	}
	defer img.Close()
	out, err := os.OpenFile(dir+"/rootfs.img", os.O_CREATE|os.O_EXCL|os.O_RDWR, 0600)
	if err != nil {
		return err
	}
	defer out.Close()
	var magic [2]byte
	if _, err = img.ReadAt(magic[:], 1080); err != nil || magic != [2]byte{0x53, 0xef} {
		return damaged
	}
	sum, err := transfer(img, out, g.state.Image, g.identity+g.raw)
	if err != nil {
		return err
	}
	if err = out.Sync(); err != nil {
		return err
	}
	copied, err := transfer(out, nil, g.state.Image, g.identity+g.raw)
	if err != nil || !bytes.Equal(sum, copied) {
		return damaged
	}
	if err = os.Mkdir(dir+"/rootfs", 0700); err != nil {
		return err
	}
	config, share := g.convertedSettings()
	check := guest{request: g.request, dir: g.dir, raw: config}
	if check.parse(share) != nil || check.state.Isolated == g.state.Isolated {
		return invalid
	}
	if err = writeNew(dir+"/container.config", config); err != nil {
		return err
	}
	if err = writeNew(dir+"/.antigem-projects", share); err != nil {
		return err
	}
	if _, e := os.Lstat(g.dir + "/.antigem-system"); e == nil {
		if err = writeNew(dir+"/.antigem-system", g.Profile+"\n"); err != nil {
			return err
		}
	}
	// The child inherits the copy lock. No other helper may discard the staged
	// image while the child is still using it, even if its parent is killed.
	cmd := exec.Command("/proc/self/exe", "shift-copy", g.Name)
	cmd.ExtraFiles = []*os.File{g.typeLock}
	cmd.SysProcAttr = &syscall.SysProcAttr{Cloneflags: unix.CLONE_NEWNS}
	if err = cmd.Run(); err != nil {
		if exit, ok := err.(*exec.ExitError); ok && exit.ExitCode() == 41 {
			return accountConflict
		}
		return err
	}
	if err = out.Sync(); err != nil {
		return err
	}
	if err = knownTree(dir, false); err != nil {
		return err
	}
	return g.saveRecord(dir, fmt.Sprintf("%x", sum))
}

func (g *guest) saveRecord(dir, checksum string) error {
	record := conversion{g.Name, g.Profile, g.source, directoryID(g.dir), directoryID(dir), checksum, g.owner}
	data, err := json.Marshal(record)
	if err != nil {
		return err
	}
	return g.writeRecord("record", string(data))
}

func (g *guest) writeRecord(file, value string) error {
	if err := writeNew(g.slot()+"/preparing", value); err != nil {
		return err
	}
	return os.Rename(g.slot()+"/preparing", g.slot()+"/"+file)
}

func (g *guest) verifyOriginal(dir string) error {
	if err := knownTree(dir, g.state.StorageCopy && g.state.CopyDirectory); err != nil {
		return err
	}
	data, err := read(g.slot() + "/record")
	var r conversion
	if err != nil || json.Unmarshal([]byte(data), &r) != nil {
		return damaged
	}
	raw, err := read(dir + "/container.config")
	if err != nil {
		return err
	}
	share, err := read(dir + "/.antigem-projects")
	if err != nil {
		return err
	}
	profile, e := read(dir + "/.antigem-system")
	if e != nil {
		if !os.IsNotExist(e) || g.Name != "ubuntu-2404" || g.Profile != "ubuntu-24.04" {
			return damaged
		}
	} else if profile != g.Profile+"\n" {
		return damaged
	}
	old := guest{request: g.request, dir: g.dir, raw: raw}
	if old.parseAt(share, dir) != nil || (old.state.Isolated == g.state.Isolated) != g.state.StorageCopy || old.owner != g.owner || old.source != g.source {
		return damaged
	}
	if g.state.StorageCopy {
		old.identity = g.Name + "\n" + g.Profile + "\n" + share
		if err := old.verifyStorage(dir, r.Checksum); err != nil {
			return err
		}
	} else {
		fi, err := regular(dir + "/rootfs.img")
		if err != nil || fi.Size() != g.state.Image {
			return damaged
		}
		img, err := os.Open(dir + "/rootfs.img")
		if err != nil {
			return err
		}
		defer img.Close()
		sum, err := transfer(img, nil, g.state.Image, g.Name+"\n"+g.Profile+"\n"+share+raw)
		if err != nil || fmt.Sprintf("%x", sum) != r.Checksum {
			return damaged
		}
	}
	if old.customNAT {
		return unsupported
	}
	if err := old.state.Settings.checkSources(); err != nil {
		return err
	}
	o := old.state.Settings
	if err := checkIPv6Ports(o.DisableIPv6, o.Forwards, ipv6PortFilters); err != nil {
		return err
	}
	if err := g.checkDeparture(o); err != nil {
		return err
	}
	if err := o.checkRouter(); err != nil {
		return err
	}
	return checkReservations(g.Name, o.NatIP, o.Forwards)
}
