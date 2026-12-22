package main

import (
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"os/signal"
	"regexp"
	"strings"
	"syscall"

	"golang.org/x/sys/unix"
)

// No file name or Android document URI is passed to the root process.
func portableCommand(action, raw string) int {
	cmd := exec.Command("/proc/self/exe", "archive-worker", action, raw)
	cmd.SysProcAttr = &syscall.SysProcAttr{Cloneflags: unix.CLONE_NEWNS}
	cmd.Stdin, cmd.Stdout = os.Stdin, os.Stdout
	if err := cmd.Run(); err != nil {
		if exit, ok := err.(*exec.ExitError); ok && exit.ExitCode() > 0 {
			return exit.ExitCode()
		}
		return 45
	}
	return 0
}

func portableWorker(action, raw string) int {
	if os.Geteuid() != 0 || privateMounts() != nil {
		return 45
	}
	signal.Ignore(syscall.SIGPIPE) // let deferred unmount/cleanup run on a closed pipe
	var err error
	switch action {
	case "export":
		err = run(raw, true)
	case "import":
		err = importArchive(raw)
	default:
		return 45
	}
	switch {
	case errors.Is(err, damaged):
		return 50
	case errors.Is(err, accountConflict):
		return 53
	case errors.Is(err, space):
		return 51
	case errors.Is(err, changed):
		return 49
	default:
		return installExit(err)
	}
}

func (g *guest) exportArchive() error {
	info := archiveInfo{Format: archiveVersion, Name: g.Name, Profile: g.Profile, Size: int(g.state.Image >> 30)}
	if !g.state.Isolated {
		info.Owner = g.owner
	}
	root := g.dir + "/rootfs"
	if g.state.Image == 0 {
		info.Size = 64
		if g.state.Router {
			info.Size = 4
		}
		if !canonicalDir(root) {
			return invalid
		}
	} else {
		if g.state.Image != int64(info.Size)<<30 {
			return unsupported
		}
		mount, err := os.MkdirTemp(base, ".export-")
		if err != nil {
			return err
		}
		defer os.Remove(mount)
		if err = exec.Command(bb, "mount", "-t", "ext4", "-o", "loop,ro,noload,nosuid,nodev,noexec,noatime", g.dir+"/rootfs.img", mount).Run(); err != nil {
			return err
		}
		root = mount
	}
	err := packArchive(os.Stdout, root, info, g.exclusions())
	if g.state.Image != 0 {
		if e := unix.Unmount(root, 0); e != nil {
			return e
		}
	}
	if err != nil {
		return err
	}
	return g.unchanged()
}

type archiveTarget struct {
	Name        string `json:"name"`
	Profile     string `json:"profile"`
	Header      string `json:"header"`
	Projects    string `json:"projects"`
	User        int    `json:"user"`
	Size        int    `json:"gib"`
	DisableIPv6 bool   `json:"disableIpv6"`
}

var projectPath = regexp.MustCompile(`^/data/([A-Za-z0-9._-]+/)+home/[a-z_][a-z0-9_-]{0,30}/projects$`)

func (t archiveTarget) valid() bool {
	if !nameRE.MatchString(t.Name) || !profileRE.MatchString(t.Profile) || t.Size < 4 || t.Size > 512 || len(t.Header) != 64 {
		return false
	}
	if t.Profile == routerProfile {
		return t.Projects == "" && t.User == 0
	}
	return t.User > 0 && projectPath.MatchString(t.Projects) && !strings.HasPrefix(t.Projects, base+"/") &&
		!strings.Contains(t.Projects, "/../") && !strings.Contains(t.Projects, "/./")
}
func (t archiveTarget) checkProjects() error {
	if t.Profile == routerProfile {
		return nil
	}
	st, err := os.Lstat(t.Projects)
	if err != nil || !canonicalDir(t.Projects) || int(st.Sys().(*syscall.Stat_t).Uid) != t.User {
		return changed
	}
	return nil
}
func reserveStorage() error {
	var disk unix.Statfs_t
	if err := unix.Statfs(base, &disk); err != nil {
		return err
	}
	if disk.Bavail*uint64(disk.Bsize) < 512*mib {
		return space
	}
	return nil
}

// Only format an exclusively created image in a private staging directory.
func mountNewImage(dir string, size int64) error {
	image, root := dir+"/rootfs.img", dir+"/rootfs"
	var err error
	if err = writeNew(image, ""); err != nil {
		return err
	}
	if err = os.Truncate(image, size); err != nil {
		return err
	}
	format := "/system/bin/mke2fs"
	if _, e := os.Stat(format); e != nil {
		format = "/system/bin/mkfs.ext4"
	}
	if err = exec.Command(format, "-t", "ext4", "-F", "-m", "0", "-L", "rootfs", image).Run(); err != nil {
		return err
	}
	if err = exec.Command(bb, "mount", "-t", "ext4", "-o", "loop,rw,nosuid,nodev,noexec,noatime", image, root).Run(); err != nil {
		return err
	}
	return nil
}

// Always format a fresh private image. Never trust host settings in an archive.
func importArchive(raw string) error {
	var t archiveTarget
	if len(raw) > 4096 || json.Unmarshal([]byte(raw), &t) != nil || !t.valid() {
		return invalid
	}
	for _, p := range []string{"/data/local/antigem", base, base + "/Containers"} {
		if !privateDir(p) {
			return invalid
		}
	}
	marker, err := read(base + "/.antigem-engine")
	if err != nil || strings.TrimSpace(marker) != "antigem-v1" {
		return invalid
	}
	dest := base + "/Containers/" + t.Name
	if _, err = os.Lstat(dest); !os.IsNotExist(err) {
		return unix.EEXIST
	}
	if err = t.checkProjects(); err != nil {
		return err
	}
	if err = reserveStorage(); err != nil {
		return err
	}
	name := ".ubuntu." + rand.Text()[:6]
	dir := base + "/" + name
	if err = os.Mkdir(dir, 0700); err != nil {
		return err
	}
	root := dir + "/rootfs"
	mounted := false
	defer func() {
		if mounted && unix.Unmount(root, 0) != nil {
			return
		}
		// Never recurse into an imported filesystem, even if a mount failed.
		for _, n := range []string{"rootfs", "rootfs.img", "container.config", ".antigem-projects", ".antigem-system"} {
			_ = os.Remove(dir + "/" + n)
		}
		_ = os.Remove(dir)
	}()
	if err = os.Mkdir(root, 0700); err != nil {
		return err
	}
	size := int64(t.Size) << 30
	if err = mountNewImage(dir, size); err != nil {
		return err
	}
	mounted = true
	if err = os.Remove(root + "/lost+found"); err != nil && !os.IsNotExist(err) {
		return err
	}
	info, err := unpackArchive(os.Stdin, root, t.Header, size, reserveStorage)
	if err != nil {
		return err
	}
	if info.Profile != t.Profile {
		return damaged
	}
	if err = validateGuestTree(root, info); err != nil {
		return err
	}
	if err = unix.Unmount(root, 0); err != nil {
		return err
	}
	mounted = false
	if err = t.checkProjects(); err != nil {
		return err
	}
	return t.publish(name, dir, dest)
}

func (t archiveTarget) publish(stage, dir, dest string) error {
	share, bind := "router\n", ""
	if t.Profile != routerProfile {
		login, _, _ := strings.Cut(t.Profile, "-")
		share = fmt.Sprintf("%s\n%d\n1\n", t.Projects, t.User)
		bind = t.Projects + ":/home/" + login + "/projects:rw:owner=1000"
	}
	cfg := fmt.Sprintf("name=%s\nhostname=%s\nrootfs_path=%s/rootfs.img\nnet_mode=nat\nunprivileged=1\nenable_hw_access=0\nenable_android_storage=0\nselinux_permissive=0\nrun_at_boot=0\nbind_mounts=%s\n", t.Name, t.Name, dest, bind)
	for k, v := range map[string]string{"container.config": cfg, ".antigem-projects": share, ".antigem-system": t.Profile + "\n"} {
		if err := writeNew(dir+"/"+k, v); err != nil {
			return err
		}
	}
	data, err := json.Marshal(request{Action: "install", Name: t.Name, Profile: t.Profile, Settings: options{Hostname: t.Name, Network: "nat", DisableIPv6: t.DisableIPv6}})
	if err != nil {
		return err
	}
	return publish(stage, string(data))
}

func validateGuestTree(root string, a archiveInfo) error {
	login, version, _ := strings.Cut(a.Profile, "-")
	if a.Owner != 0 {
		// Reuse the account collision, ACL and ID-shift checks for a privileged source.
		if err := convertTree(root, login, a.Owner, true); err != nil {
			return err
		}
	}
	if !hasRootOwner(root, uidBase) || !hasRootOwner(root+"/etc", uidBase) {
		return accountConflict
	}
	tree, err := os.OpenRoot(root)
	if err != nil {
		return err
	}
	defer tree.Close()
	fi, err := tree.Stat("usr/lib/os-release")
	if err != nil || !fi.Mode().IsRegular() || fi.Size() > 65536 {
		return damaged
	}
	data, err := tree.ReadFile("usr/lib/os-release")
	if err != nil {
		return damaged
	}
	var id, v string
	for _, row := range strings.Split(string(data), "\n") {
		key, value, _ := strings.Cut(row, "=")
		if key == "ID" {
			id = strings.Trim(value, "\"")
		}
		if key == "VERSION_ID" {
			v = strings.Trim(value, "\"")
		}
	}
	if id != login || v != version && !(a.Profile == routerProfile && strings.HasPrefix(v, version+".")) {
		return damaged
	}
	if a.Profile == routerProfile {
		for _, path := range []string{"sbin/procd", "bin/ash", "etc/config/network"} {
			fi, e := tree.Stat(path)
			if e != nil || !fi.Mode().IsRegular() {
				return damaged
			}
		}
		return nil
	}
	for _, path := range []string{"home", "home/" + login, "home/" + login + "/projects"} {
		if fi, e := tree.Lstat(path); e != nil || !fi.IsDir() {
			return damaged
		}
	}
	for _, name := range []string{"passwd", "group"} {
		path := "etc/" + name
		fi, e := tree.Lstat(path)
		if e != nil || !fi.Mode().IsRegular() || fi.Size() > 65536 {
			return accountConflict
		}
		text, e := tree.ReadFile(path)
		if e != nil {
			return e
		}
		if _, e = moveLogin(string(text), login, 1000, 1000, name == "passwd"); e != nil {
			return accountConflict
		}
	}
	return nil
}
