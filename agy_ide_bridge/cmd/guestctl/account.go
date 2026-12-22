package main

import (
	"encoding/binary"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"

	"golang.org/x/sys/unix"
)

const bb = base + "/bin/busybox"
const uidBase = 1024000000

// Runs only in the worker created with CLONE_NEWNS. Never execute a binary
// from the converted filesystem or bind Android storage into the mount.
func shiftCopy(name string) error {
	if os.Geteuid() != 0 || !nameRE.MatchString(name) {
		return invalid
	}
	slot := base + "/.type-" + name
	dir := slot + "/guest"
	lock := os.NewFile(3, "locked guest")
	if lock == nil {
		return invalid
	}
	defer lock.Close()
	if !privateDir(slot) || !privateDir(dir) || !lockedPath(lock, dir) || !privateDir(dir+"/rootfs") {
		return invalid
	}
	if err := privateMounts(); err != nil {
		return err
	}
	if err := offline(slot); err != nil {
		return err
	}
	if _, err := regular(dir + "/rootfs.img"); err != nil {
		return err
	}
	marker, err := read(dir + "/.antigem-projects")
	if err != nil {
		return err
	}
	config, err := read(dir + "/container.config")
	if err != nil {
		return err
	}
	profile, e := read(dir + "/.antigem-system")
	if os.IsNotExist(e) && name == "ubuntu-2404" {
		profile = "ubuntu-24.04\n"
	} else if e != nil {
		return e
	}
	profile = strings.TrimSuffix(profile, "\n")
	target := guest{request: request{Name: name, Profile: profile}, dir: base + "/Containers/" + name, raw: config}
	if !profileRE.MatchString(profile) || target.parse(marker) != nil || target.owner < 10000 || target.owner > 65533 {
		return invalid
	}
	login, _, _ := strings.Cut(profile, "-")
	root := dir + "/rootfs"
	if err = exec.Command(bb, "mount", "-t", "ext4", "-o", "loop,rw,nosuid,nodev,noexec,noatime", dir+"/rootfs.img", root).Run(); err != nil {
		return err
	}
	err = convertTree(root, login, target.owner, target.state.Isolated)
	if e := unix.Unmount(root, 0); e != nil {
		return e
	}
	return err
}

func convertTree(root, login string, owner int, toIsolated bool) error {
	from, to := 1000, owner
	if toIsolated {
		from, to = owner, 1000
	}
	expected := uint32(0)
	if !toIsolated {
		expected = uidBase
	}
	if !hasRootOwner(root, expected) {
		return accountConflict
	}
	if !toIsolated {
		if err := exec.Command(bb, "idshift", "-r", strconv.Itoa(uidBase), root).Run(); err != nil {
			return err
		}
	}
	if !hasRootOwner(root, 0) || !privateDir(root+"/etc") {
		return accountConflict
	}
	for _, name := range []string{"passwd", "group"} {
		path := root + "/etc/" + name
		data, err := read(path)
		if err != nil {
			return accountConflict
		}
		updated, err := moveLogin(data, login, from, to, name == "passwd")
		if err != nil {
			return err
		}
		// Keep the existing inode, label and mode on the private staging copy.
		if err = os.WriteFile(path, []byte(updated), 0); err != nil {
			return err
		}
	}
	if err := moveFiles(root, from, to); err != nil {
		return err
	}
	if toIsolated {
		if err := exec.Command(bb, "idshift", strconv.Itoa(uidBase), root).Run(); err != nil {
			return err
		}
	}
	expect := uint32(0)
	if toIsolated {
		expect = uidBase
	}
	if !hasRootOwner(root, expect) || !hasRootOwner(root+"/etc", expect) {
		return accountConflict
	}
	return nil
}

func hasRootOwner(dir string, expected uint32) bool {
	info, err := os.Lstat(dir)
	if err != nil || !info.IsDir() {
		return false
	}
	st := info.Sys().(*syscall.Stat_t)
	return st.Uid == expected && st.Gid == expected
}

// Reserve both IDs. A second account, a preexisting group or a changed
// primary group must not acquire access to the project owner's files.
func moveLogin(data, login string, from, to int, passwd bool) (string, error) {
	rows := strings.Split(data, "\n")
	found := false
	for i, row := range rows {
		if row == "" || strings.HasPrefix(row, "#") {
			continue
		}
		f := strings.Split(row, ":")
		if passwd && len(f) != 7 || !passwd && len(f) != 4 {
			return "", accountConflict
		}
		id, err := strconv.Atoi(f[2])
		if err != nil {
			return "", accountConflict
		}
		group := id
		if passwd {
			group, err = strconv.Atoi(f[3])
			if err != nil {
				return "", accountConflict
			}
		}
		if f[0] != login {
			if id == from || id == to || group == from || group == to {
				return "", accountConflict
			}
			continue
		}
		if found || id != from || group != from {
			return "", accountConflict
		}
		found = true
		f[2] = strconv.Itoa(to)
		if passwd {
			if f[5] != "/home/"+login || f[6] != "/bin/bash" {
				return "", accountConflict
			}
			f[3] = f[2]
		}
		rows[i] = strings.Join(f, ":")
	}
	if !found {
		return "", accountConflict
	}
	return strings.Join(rows, "\n"), nil
}

// idshift handles the namespace range, ACLs and capabilities. The extra
// AntiGem account mapping is narrower. Refuse ambiguous named ACLs instead
// of granting them to a different user, and never follow a guest symlink.
func checkACL(path string, from, to uint32) error {
	for _, key := range []string{"system.posix_acl_access", "system.posix_acl_default"} {
		n, err := unix.Lgetxattr(path, key, nil)
		if err == unix.ENODATA || err == unix.ENOTSUP {
			continue
		}
		if err != nil || n < 4 || n > 65536 || (n-4)%8 != 0 {
			return accountConflict
		}
		data := make([]byte, n)
		if _, err = unix.Lgetxattr(path, key, data); err != nil || binary.LittleEndian.Uint32(data) != 2 {
			return accountConflict
		}
		for i := 4; i < n; i += 8 {
			id := binary.LittleEndian.Uint32(data[i+4:])
			if id == from || id == to {
				return accountConflict
			}
		}
	}
	return nil
}

func moveFiles(root string, oldUID, newUID int) error {
	from, to := uint32(oldUID), uint32(newUID)
	start, err := os.Lstat(root)
	if err != nil {
		return err
	}
	dev := start.Sys().(*syscall.Stat_t).Dev
	seen := map[uint64]bool{}
	return filepath.WalkDir(root, func(path string, d os.DirEntry, e error) error {
		if e != nil {
			return e
		}
		fi, e := d.Info()
		if e != nil {
			return e
		}
		st := fi.Sys().(*syscall.Stat_t)
		if st.Dev != dev {
			return busy
		}
		if seen[st.Ino] {
			return nil
		}
		if st.Uid == to || st.Gid == to {
			return accountConflict
		}
		if fi.Mode()&os.ModeSymlink == 0 {
			if err := checkACL(path, from, to); err != nil {
				return err
			}
		}
		if st.Uid != from && st.Gid != from {
			return nil
		}
		if fi.Mode()&(os.ModeSetuid|os.ModeSetgid) != 0 {
			return accountConflict
		}
		if fi.Mode().IsRegular() {
			if _, err := unix.Lgetxattr(path, "security.capability", nil); err != unix.ENODATA && err != unix.ENOTSUP {
				return accountConflict
			}
		}
		uid, gid := -1, -1
		if st.Uid == from {
			uid = newUID
		}
		if st.Gid == from {
			gid = newUID
		}
		if st.Nlink > 1 {
			seen[st.Ino] = true
		}
		return os.Lchown(path, uid, gid)
	})
}

func privateMounts() error {
	// Refuse to alter propagation in the caller's namespace.
	own, e := os.Stat("/proc/self/ns/mnt")
	parent, err := os.Stat("/proc/" + strconv.Itoa(os.Getppid()) + "/ns/mnt")
	if e != nil || err != nil || os.SameFile(own, parent) {
		return invalid
	}
	if err = unix.Mount("", "/", "", unix.MS_REC|unix.MS_PRIVATE, ""); err != nil {
		return err
	}
	return nil
}
