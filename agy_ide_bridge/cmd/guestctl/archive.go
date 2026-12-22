package main

import (
	"archive/tar"
	"bufio"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"golang.org/x/sys/unix"
)

// A file-level backup. Never mount an image supplied by a document provider.
// Only this fixed header, the guest tree and the final digest cross the pipe.
// Device paths, the engine config and the local snapshot stay on the phone.
const (
	manifestName   = "antigem.json"
	footerName     = "antigem.sha256"
	archiveVersion = "antigem-ds-v1"
	maxArchive     = 512 * 1024 * int64(mib)
)

type archiveInfo struct {
	Format  string `json:"format"`
	Name    string `json:"name"`
	Profile string `json:"profile"`
	Size    int    `json:"gib"`
	// Zero = already shifted, otherwise the old chroot user's ID.
	Owner int `json:"owner"`
}

func (a archiveInfo) valid() bool {
	return a.Format == archiveVersion && nameRE.MatchString(a.Name) && profileRE.MatchString(a.Profile) &&
		a.Size >= 4 && a.Size <= 512 && (a.Owner == 0 || a.Profile != routerProfile && a.Owner >= 10000 && a.Owner <= 65533)
}

// Keep namespace ownership unambiguous. Other Android or host IDs are never
// accepted as owners in an isolated backup.
func (a archiveInfo) owns(h *tar.Header) bool {
	start := 0
	if a.Owner == 0 {
		start = uidBase
	}
	return h.Uid >= start && h.Gid >= start && h.Uid-start <= 65535 && h.Gid-start <= 65535
}

func (g *guest) exclusions() map[string]bool {
	skip := map[string]bool{"dev": true, "proc": true, "sys": true, "run": true, "sdcard": true}
	if !g.state.Router {
		login, _, _ := strings.Cut(g.Profile, "-")
		skip["home/"+login+"/projects"] = true
	}
	for _, id := range g.state.Settings.Shares {
		if id != "sdcard" {
			skip["mnt/"+id] = true
		}
	}
	for _, m := range g.state.Settings.Mounts {
		skip[strings.TrimPrefix(m.Target, "/")] = true
	}
	return skip
}

// Do not carry Android SELinux labels or trusted host filesystem metadata.
func portableAttr(key string) bool {
	return key == "security.capability" || key == "system.posix_acl_access" ||
		key == "system.posix_acl_default" || strings.HasPrefix(key, "user.")
}
func readAttrs(file string, h *tar.Header) error {
	n, err := unix.Llistxattr(file, nil)
	if err == unix.ENOTSUP {
		return nil
	}
	if err != nil || n > 65536 {
		return unsupported
	}
	if n == 0 {
		return nil
	}
	keys := make([]byte, n)
	if _, err = unix.Llistxattr(file, keys); err != nil {
		return err
	}
	for _, key := range strings.Split(string(keys), "\x00") {
		if !portableAttr(key) {
			continue
		}
		size, e := unix.Lgetxattr(file, key, nil)
		if e != nil || size > 65536 {
			return unsupported
		}
		data := make([]byte, size)
		if _, e = unix.Lgetxattr(file, key, data); e != nil {
			return e
		}
		if h.Xattrs == nil {
			h.Xattrs = map[string]string{}
		}
		h.Xattrs[key] = string(data)
	}
	return nil
}

// Suppress host user/group lookups for every inode.
type numericInfo struct{ os.FileInfo }

func (numericInfo) Uname() (string, error) { return "", nil }
func (numericInfo) Gname() (string, error) { return "", nil }

func packArchive(dst io.Writer, root string, a archiveInfo, skip map[string]bool) error {
	return writeArchive(dst, root, a, skip, false)
}

// A local move also checks the destination by reading it back. Access and
// inode-change times cannot be compared across filesystems.
func writeArchive(dst io.Writer, root string, a archiveInfo, skip map[string]bool, local bool) error {
	if !a.valid() {
		return invalid
	}
	meta, _ := json.Marshal(a)
	out := bufio.NewWriterSize(dst, 256*1024)
	sum := sha256.New()
	tw := tar.NewWriter(io.MultiWriter(out, sum))
	if err := tw.WriteHeader(&tar.Header{Name: manifestName, Mode: 0600, Size: int64(len(meta)), Typeflag: tar.TypeReg}); err != nil {
		return err
	}
	if _, err := tw.Write(meta); err != nil {
		return err
	}
	top, err := os.Lstat(root)
	if err != nil || !top.IsDir() {
		return invalid
	}
	dev := top.Sys().(*syscall.Stat_t).Dev
	hard := map[uint64]string{}
	buf := make([]byte, 128*1024)
	var total int64
	err = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, e := filepath.Rel(root, path)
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
		if local && fi.Mode()&os.ModeDevice != 0 {
			return unsupported
		}
		if fi.Mode()&(os.ModeSocket|os.ModeDevice) != 0 {
			return nil
		}
		var link string
		if fi.Mode()&os.ModeSymlink != 0 {
			link, e = os.Readlink(path)
			if e != nil {
				return e
			}
		}
		h, e := tar.FileInfoHeader(numericInfo{fi}, link)
		if e != nil {
			return e
		}
		h.Name = filepath.Join("rootfs", rel)
		h.Format = tar.FormatPAX
		if local {
			h.AccessTime, h.ChangeTime = time.Time{}, time.Time{}
		}
		if !a.owns(h) {
			return accountConflict
		}
		if _, e = guestPath(h.Name); e != nil {
			return unsupported
		}
		if h.Typeflag == tar.TypeReg && st.Nlink > 1 {
			if old, ok := hard[st.Ino]; ok {
				h.Typeflag = tar.TypeLink
				h.Linkname = old
				h.Size = 0
			} else {
				hard[st.Ino] = h.Name
			}
		}
		if h.Typeflag == tar.TypeReg || h.Typeflag == tar.TypeDir {
			if e = readAttrs(path, h); e != nil {
				return e
			}
		}
		if h.Size > maxArchive-total {
			return space
		}
		total += h.Size
		if e = tw.WriteHeader(h); e != nil {
			return e
		}
		if fi.IsDir() && skip[rel] {
			return filepath.SkipDir
		}
		if h.Typeflag != tar.TypeReg || h.Size == 0 {
			return nil
		}
		f, e := os.OpenFile(path, os.O_RDONLY|unix.O_NOFOLLOW, 0)
		if e != nil {
			return e
		}
		defer f.Close()
		if opened, e := f.Stat(); e != nil || !os.SameFile(opened, fi) {
			return changed
		}
		_, e = io.CopyBuffer(tw, f, buf)
		return e
	})
	if err != nil {
		return err
	}
	// Cover header, contents and padding up to and including the last header.
	if err = tw.WriteHeader(&tar.Header{Name: footerName, Mode: 0600, Size: 64, Typeflag: tar.TypeReg}); err != nil {
		return err
	}
	if _, err = tw.Write([]byte(hex.EncodeToString(sum.Sum(nil)))); err != nil {
		return err
	}
	if err = tw.Close(); err != nil {
		return err
	}
	return out.Flush()
}

func archiveHeader(tr *tar.Reader, expected string) (archiveInfo, error) {
	var a archiveInfo
	h, err := tr.Next()
	if err != nil || h.Name != manifestName || h.Typeflag != tar.TypeReg || h.Size <= 0 || h.Size > 512 {
		return a, damaged
	}
	raw, err := io.ReadAll(tr)
	if err != nil || digest(string(raw)) != expected || json.Unmarshal(raw, &a) != nil || !a.valid() {
		return a, damaged
	}
	return a, nil
}

// Only descend into directories created by this import. A link can never
// become the parent of another entry. The tree is private until publication.
type archiveDir struct {
	name   string
	header *tar.Header
}

func guestPath(name string) (string, error) {
	if name == "rootfs" {
		return ".", nil
	}
	rel, ok := strings.CutPrefix(name, "rootfs/")
	if !ok || rel == "." || !fs.ValidPath(rel) || strings.ContainsRune(rel, 0) || len(rel) > 4095 || strings.Count(rel, "/") > 255 {
		return "", damaged
	}
	return rel, nil
}

func restoreMetadata(root *os.Root, name string, h *tar.Header) error {
	if err := root.Lchown(name, h.Uid, h.Gid); err != nil {
		return err
	}
	if h.Typeflag != tar.TypeSymlink {
		if err := root.Chmod(name, h.FileInfo().Mode()); err != nil {
			return err
		}
	}
	path := filepath.Join(root.Name(), name)
	ts := unix.NsecToTimespec(h.ModTime.UnixNano())
	if err := unix.UtimesNanoAt(unix.AT_FDCWD, path, []unix.Timespec{ts, ts}, unix.AT_SYMLINK_NOFOLLOW); err != nil {
		return err
	}
	for k, v := range h.Xattrs {
		if !portableAttr(k) || len(v) > 65536 || (h.Typeflag != tar.TypeReg && h.Typeflag != tar.TypeDir) {
			return damaged
		}
		if err := unix.Lsetxattr(path, k, []byte(v), 0); err != nil {
			return err
		}
	}
	return nil
}

func restoreFile(root *os.Root, name string, tr io.Reader, size int64, buf []byte, reserve func() error) error {
	out, err := root.OpenFile(name, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return err
	}
	defer out.Close()
	for pos := int64(0); pos < size; {
		if pos > 0 && pos%(32*mib) == 0 {
			if err = reserve(); err != nil {
				return err
			}
		}
		b := buf[:min(int64(len(buf)), size-pos)]
		if _, err = io.ReadFull(tr, b); err != nil {
			return damaged
		}
		if len(bytes.Trim(b, "\x00")) > 0 {
			if _, err = out.WriteAt(b, pos); err != nil {
				return err
			}
		}
		pos += int64(len(b))
	}
	if err = out.Truncate(size); err != nil {
		return err
	}
	return out.Close()
}

// The Android decoder appends a receipt only after validating the compression
// trailer. End of pipe alone could also mean a failed, truncated download.
func unpackArchive(input io.Reader, dir, expected string, limit int64, reserve func() error) (archiveInfo, error) {
	in := bufio.NewReaderSize(input, 256*1024)
	sum := sha256.New()
	stream := io.LimitReader(io.TeeReader(in, sum), limit+int64(2<<30))
	tr := tar.NewReader(stream)
	a, err := archiveHeader(tr, expected)
	if err != nil {
		return a, err
	}
	root, err := os.OpenRoot(dir)
	if err != nil {
		return a, err
	}
	defer root.Close()
	buf := make([]byte, 128*1024)
	var stack []archiveDir
	var pending int64
	for i := 0; i < 4_000_000; i++ {
		h, e := tr.Next()
		if e != nil {
			return a, damaged
		}
		name, e := guestPath(h.Name)
		if h.Name == footerName {
			name = ""
		} else if e != nil || (name == ".") != (i == 0) {
			return a, damaged
		}
		parent := filepath.Dir(name)
		for len(stack) > 0 && (name == "" || stack[len(stack)-1].name != parent) {
			last := stack[len(stack)-1]
			stack = stack[:len(stack)-1]
			if e = restoreMetadata(root, last.name, last.header); e != nil {
				return a, e
			}
		}
		if name == "" {
			if i == 0 || h.Typeflag != tar.TypeReg || h.Size != 64 {
				return a, damaged
			}
			want := hex.EncodeToString(sum.Sum(nil))
			b, e := io.ReadAll(tr)
			if e != nil || string(b) != want {
				return a, damaged
			}
			// Require standard TAR padding, two zero end blocks, the receipt and EOF.
			var tail [448 + 1024 + 1]byte
			if _, e = io.ReadFull(in, tail[:]); e != nil || tail[len(tail)-1] != 1 || len(bytes.Trim(tail[:len(tail)-1], "\x00")) != 0 {
				return a, damaged
			}
			if _, e = in.ReadByte(); !errors.Is(e, io.EOF) {
				return a, damaged
			}
			return a, nil
		}
		if i == 0 && h.Typeflag != tar.TypeDir || i > 0 && len(stack) == 0 ||
			h.Mode < 0 || h.Mode > 07777 || h.Size < 0 || h.Size > limit || h.Typeflag != tar.TypeReg && h.Size != 0 ||
			!a.owns(h) {
			return a, damaged
		}
		limit -= h.Size
		pending += h.Size
		if i%1024 == 0 || pending >= 32*mib {
			if e = reserve(); e != nil {
				return a, e
			}
			pending = 0
		}
		switch h.Typeflag {
		case tar.TypeDir:
			if name != "." {
				if e = root.Mkdir(name, 0700); e != nil {
					return a, e
				}
			}
			stack = append(stack, archiveDir{name, h})
			continue
		case tar.TypeReg:
			e = restoreFile(root, name, tr, h.Size, buf, reserve)
		case tar.TypeSymlink:
			e = root.Symlink(h.Linkname, name)
		case tar.TypeLink:
			target, err := guestPath(h.Linkname)
			if err != nil || target == "." {
				return a, damaged
			}
			fi, err := root.Lstat(target)
			if err != nil || !fi.Mode().IsRegular() {
				return a, damaged
			}
			if e = root.Link(target, name); e != nil {
				return a, e
			}
			continue
		case tar.TypeFifo:
			e = unix.Mkfifo(filepath.Join(dir, name), 0600)
		default:
			return a, damaged
		}
		if e != nil {
			return a, e
		}
		if e = restoreMetadata(root, name, h); e != nil {
			return a, e
		}
	}
	return a, damaged
}
