package main

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"strings"
	"syscall"

	"golang.org/x/sys/unix"
)

// Zero is an explicit directory request. An omitted or malformed size must
// never silently remove the storage limit.
func (g *guest) validStorageTarget() bool {
	if !g.state.CanStore || g.GiB == nil || g.state.TypeCopy != "" {
		return false
	}
	n := *g.GiB
	return (n == 0 || n >= 4 && n <= 512) && int64(n)<<30 != g.state.Image
}

func (g *guest) canStore(caps map[string]json.RawMessage) bool {
	return g.state.TypeCopy == "" && !g.customNAT && (g.state.Isolated || g.owner >= 10000 && g.owner <= 65533) &&
		string(caps["mnt_ns"]) == "1" && string(caps["ext4"]) == "1" && string(caps["loop"]) == "1"
}

func missing(path string) bool { _, e := os.Lstat(path); return os.IsNotExist(e) }

func matchesStoragePair(marker, live, staged string) bool {
	x, y, ok := strings.Cut(marker, "\n")
	a, b := directoryID(live), directoryID(staged)
	return ok && x != "" && y != "" && x != y && (x == a && (y == b || missing(staged)) || y == a && (x == b || missing(staged)))
}

func removeStorageTree(dir string) error {
	root := dir + "/rootfs"
	if missing(root) {
		return nil
	}
	if !canonicalDir(root) {
		return invalid
	}
	if err := offline(dir); err != nil {
		return err
	}
	// RemoveAll uses unlinkat and does not descend into symbolic links.
	return os.RemoveAll(root)
}

// Use the same numeric ownership contract for both ends. Archive size here
// is a stream ceiling, not the capacity of either sparse filesystem.
func (g *guest) localInfo() archiveInfo {
	info := archiveInfo{Format: archiveVersion, Name: g.Name, Profile: g.Profile, Size: 512}
	if !g.state.Isolated {
		info.Owner = g.owner
	}
	return info
}

func treeHash(root string, info archiveInfo) (string, error) {
	h := sha256.New()
	if err := writeArchive(h, root, info, nil, true); err != nil {
		return "", err
	}
	return fmt.Sprintf("%x", h.Sum(nil)), nil
}

// A bounded pipe avoids a second multi-GiB temporary archive. Always join
// the writer, including when a small destination runs out of space.
func copyStorage(src, dst string, info archiveInfo, reserve func() error) (string, error) {
	head, _ := json.Marshal(info)
	pr, pw := io.Pipe()
	done := make(chan error, 1)
	h := sha256.New()
	go func() {
		err := writeArchive(io.MultiWriter(pw, h), src, info, nil, true)
		if err == nil {
			_, err = pw.Write([]byte{1})
		}
		pw.CloseWithError(err)
		done <- err
	}()
	_, err := unpackArchive(pr, dst, digest(string(head)), maxArchive, reserve)
	pr.Close()
	if e := <-done; e != nil && !errors.Is(e, io.ErrClosedPipe) {
		return "", e
	}
	if err != nil {
		return "", err
	}
	return fmt.Sprintf("%x", h.Sum(nil)), nil
}

// A read-only noload mount must not hide a pending journal replay.
func checkExt4(file string) error {
	if _, err := regular(file); err != nil {
		return err
	}
	fd, err := os.Open(file)
	if err != nil {
		return err
	}
	defer fd.Close()
	var sb [100]byte
	if _, err = fd.ReadAt(sb[:], 1024); err != nil || binary.LittleEndian.Uint16(sb[56:]) != 0xef53 ||
		binary.LittleEndian.Uint16(sb[58:]) != 1 || binary.LittleEndian.Uint32(sb[96:])&4 != 0 {
		return damaged
	}
	return nil
}

func readStorage(dir string, image bool, visit func(string) error) error {
	if !image {
		if !canonicalDir(dir + "/rootfs") {
			return invalid
		}
		return visit(dir + "/rootfs")
	}
	file := dir + "/rootfs.img"
	if err := checkExt4(file); err != nil {
		return err
	}
	root, err := os.MkdirTemp(base, ".read-")
	if err != nil {
		return err
	}
	defer os.Remove(root)
	if err = exec.Command(bb, "mount", "-t", "ext4", "-o", "loop,ro,noload,nosuid,nodev,noexec,noatime", file, root).Run(); err != nil {
		return err
	}
	err = visit(root)
	if e := unix.Unmount(root, 0); e != nil {
		return e
	}
	return err
}

func (g *guest) storageHash(dir, tree string) (string, error) {
	size := int64(0)
	if g.state.Image != 0 {
		f, e := regular(dir + "/rootfs.img")
		if e != nil {
			return "", e
		}
		size = f.Size()
	}
	return digest(fmt.Sprintf("storage-v1\n%d\n%s\n%s%s", size, tree, g.identity, g.raw)), nil
}

func (g *guest) verifyStorage(dir, expected string) error {
	return readStorage(dir, g.state.Image != 0, func(root string) error {
		tree, err := treeHash(root, g.localInfo())
		if err != nil {
			return err
		}
		got, err := g.storageHash(dir, tree)
		if err != nil || got != expected {
			return damaged
		}
		return nil
	})
}

// Like ubuntu.sh, grant only the shifted root group traversal. Do not
// broaden access for other users or replace custom permissions.
func directoryAccess(dir string) error {
	parent, err := os.Stat("/data/local/antigem")
	if err != nil || parent.Mode().Perm()&1 == 0 {
		return unsupported
	}
	paths := []string{dir, containers, base}
	for _, p := range paths {
		fi, err := os.Lstat(p)
		if err != nil || !privateDir(p) {
			return invalid
		}
		gid := fi.Sys().(*syscall.Stat_t).Gid
		if !(fi.Mode().Perm() == 0700 && (gid == 0 || gid == uidBase) || fi.Mode().Perm() == 0710 && gid == uidBase) {
			return unsupported
		}
	}
	for _, p := range paths {
		if err := os.Chown(p, 0, uidBase); err != nil {
			return err
		}
		if err := os.Chmod(p, 0710); err != nil {
			return err
		}
	}
	return nil
}

func (g *guest) storageSettings(image bool) string {
	lines := strings.Split(g.raw, "\n")
	for i, line := range lines {
		if strings.HasPrefix(line, "rootfs_path=") {
			lines[i] = "rootfs_path=" + g.dir + "/rootfs"
			if image {
				lines[i] += ".img"
			}
		}
	}
	return strings.Join(lines, "\n")
}

func (g *guest) prepareStorage(dir string) error {
	image := *g.GiB != 0
	size := int64(*g.GiB) << 30
	if err := g.writeRecord("storage", directoryID(g.dir)+"\n"+directoryID(dir)); err != nil {
		return err
	}
	if err := syncDir(g.slot()); err != nil {
		return err
	}
	root := dir + "/rootfs"
	if err := os.Mkdir(root, 0700); err != nil {
		return err
	}
	config := g.storageSettings(image)
	share, err := read(g.dir + "/.antigem-projects")
	if err != nil {
		return err
	}
	check := guest{request: g.request, dir: g.dir, raw: config}
	if check.parseAt(share, dir) != nil || check.state.Isolated != g.state.Isolated || (check.state.Image != 0) != image {
		return invalid
	}
	for k, v := range map[string]string{"container.config": config, ".antigem-projects": share, ".antigem-system": g.Profile + "\n"} {
		if err = writeNew(dir+"/"+k, v); err != nil {
			return err
		}
	}
	if image {
		if err = mountNewImage(dir, size); err != nil {
			return err
		}
		defer func() {
			if root != "" {
				_ = unix.Unmount(root, 0)
			}
		}()
		if err = os.Remove(root + "/lost+found"); err != nil && !os.IsNotExist(err) {
			return err
		}
	}
	var tree string
	err = readStorage(g.dir, g.state.Image != 0, func(src string) error {
		var e error
		tree, e = copyStorage(src, root, g.localInfo(), reserveStorage)
		return e
	})
	if err != nil {
		return err
	}
	if image {
		if err = unix.Unmount(root, 0); err != nil {
			return err
		}
		root = ""
	} else if err = unix.Syncfs(int(g.typeLock.Fd())); err != nil {
		return err
	}
	if err = reserveStorage(); err != nil {
		return err
	}
	if err = knownTree(dir, !image); err != nil {
		return err
	}
	// Reopen the completed filesystem. Check file contents, owners, modes,
	// mtimes, supported xattrs and links before exchanging directories.
	if err = readStorage(dir, image, func(dst string) error {
		got, e := treeHash(dst, g.localInfo())
		if e != nil {
			return e
		}
		if got != tree {
			return damaged
		}
		return nil
	}); err != nil {
		return err
	}
	sum, err := g.storageHash(g.dir, tree)
	if err != nil {
		return err
	}
	if !image && g.state.Isolated {
		if err = directoryAccess(dir); err != nil {
			return err
		}
	}
	return g.saveRecord(dir, sum)
}
