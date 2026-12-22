package main

import (
	"archive/tar"
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"os"
	"strings"
	"testing"
)

func testArchive(t *testing.T) ([]byte, string) {
	t.Helper()
	root := t.TempDir()
	for _, dir := range []string{"etc", "home/ubuntu/projects", "sdcard", "srv/custom", "proc", "dev", "run"} {
		if e := os.MkdirAll(root+"/"+dir, 0750); e != nil {
			t.Fatal(e)
		}
		if e := os.WriteFile(root+"/"+dir+"/test", []byte("my data"), 0640); e != nil {
			t.Fatal(e)
		}
	}
	if e := os.Chmod(root+"/etc/test", 0640); e != nil {
		t.Fatal(e)
	}
	if e := os.Symlink("/etc/test", root+"/absolute"); e != nil {
		t.Fatal(e)
	}
	if e := os.Link(root+"/etc/test", root+"/hardlink"); e != nil {
		t.Fatal(e)
	}
	g := guest{request: request{Profile: "ubuntu-24.04"}}
	g.state.Settings.Mounts = []folderMount{{Target: "/srv/custom"}}
	a := archiveInfo{archiveVersion, "original", g.Profile, 4, 10459}
	raw, _ := json.Marshal(a)
	out := &bytes.Buffer{}
	if err := packArchive(out, root, a, g.exclusions()); err != nil {
		t.Fatal(err)
	}
	return append(out.Bytes(), 1), digest(string(raw))
}
func TestPortableArchiveRoundTrip(t *testing.T) {
	b, key := testArchive(t)
	dir := t.TempDir()
	a, err := unpackArchive(bytes.NewReader(b), dir, key, 4096, func() error { return nil })
	if err != nil || a.Name != "original" {
		t.Fatal(a, err)
	}
	for _, skip := range []string{"proc", "dev", "run", "sdcard", "srv/custom", "home/ubuntu/projects"} {
		entries, err := os.ReadDir(dir + "/" + skip)
		if err != nil || len(entries) != 0 {
			t.Fatal(skip, err)
		}
	}
	if data, err := os.ReadFile(dir + "/etc/test"); err != nil || string(data) != "my data" {
		t.Fatal(err)
	}
	f, e := os.Stat(dir + "/etc/test")
	link, e2 := os.Stat(dir + "/hardlink")
	if e != nil || e2 != nil || !os.SameFile(f, link) || f.Mode().Perm() != 0640 {
		t.Fatal(e, e2)
	}
	if target, err := os.Readlink(dir + "/absolute"); err != nil || target != "/etc/test" {
		t.Fatal(err)
	}
}
func TestPortableArchiveRequiresCompleteVerifiedStream(t *testing.T) {
	b, key := testArchive(t)
	for _, tc := range []struct {
		name string
		data []byte
		hash string
	}{
		{"no decoder receipt", b[:len(b)-1], key},
		{"bad trailer", append(bytes.Clone(b), 1), key},
		{"file changed", bytes.Replace(b, []byte("my data"), []byte("my edit"), 1), key},
		{"truncated before checksum", b[:len(b)-2048], key},
		{"changed since preview", b, digest("wrong")},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if _, err := unpackArchive(bytes.NewReader(tc.data), t.TempDir(), tc.hash, 4096, func() error { return nil }); err == nil {
				t.Fatal("accepted")
			}
		})
	}
	if _, err := unpackArchive(bytes.NewReader(b), t.TempDir(), key, 4096, func() error { return space }); !errors.Is(err, space) {
		t.Fatal(err)
	}
	if _, err := unpackArchive(bytes.NewReader(b), t.TempDir(), key, 5, func() error { return nil }); err == nil {
		t.Fatal("over limit")
	}
}
func TestImportPathsAndOwners(t *testing.T) {
	for _, p := range []string{"/rootfs/etc", "../oops", "rootfs/../outside", "rootfs/a/./b", "rootfs//b", "rootfs/", "rootfs/."} {
		if _, e := guestPath(p); e == nil {
			t.Fatal(p)
		}
	}
	a := archiveInfo{archiveVersion, "test", "ubuntu-24.04", 4, 0}
	if a.owns(&tar.Header{Uid: 0, Gid: uidBase}) || !a.owns(&tar.Header{Uid: uidBase + 1000, Gid: uidBase}) {
		t.Fatal("wrong namespace")
	}
	target := archiveTarget{Name: "test", Size: 4, Profile: routerProfile, Header: strings.Repeat("0", 64)}
	if !target.valid() {
		t.Fatal("expected router")
	}
	target.Projects = "/data/local/antigem/ubuntu/home/ubuntu/projects"
	target.User = 10459
	if target.valid() {
		t.Fatal("router with host mount")
	}
	target.Profile = "ubuntu-24.04"
	if !target.valid() {
		t.Fatal("expected guest")
	}
	for _, path := range []string{"/data/../home/ubuntu/projects", base + "/test/home/user/projects", "/sdcard/dir", "/data/app/home/ubuntu/projects:rw"} {
		target.Projects = path
		if target.valid() {
			t.Fatal(path)
		}
	}
}
func TestImportRejectsSymlinkParents(t *testing.T) {
	outside := t.TempDir()
	dir := t.TempDir()
	var buf bytes.Buffer
	w := tar.NewWriter(&buf)
	a := archiveInfo{archiveVersion, "guest", "ubuntu-24.04", 4, 10459}
	meta, _ := json.Marshal(a)
	for _, h := range []*tar.Header{
		{Name: manifestName, Typeflag: tar.TypeReg, Size: int64(len(meta))},
		{Name: "rootfs", Typeflag: tar.TypeDir, Mode: 0700},
		{Name: "rootfs/home", Typeflag: tar.TypeSymlink, Linkname: outside},
		{Name: "rootfs/home/out", Typeflag: tar.TypeReg, Mode: 0600, Size: 1},
	} {
		h.Uid, h.Gid = os.Getuid(), os.Getgid()
		if e := w.WriteHeader(h); e != nil {
			t.Fatal(e)
		}
		if h.Name == manifestName {
			_, _ = w.Write(meta)
		} else if h.Size > 0 {
			_, _ = io.WriteString(w, "x")
		}
	}
	_ = w.Close()
	if _, e := unpackArchive(&buf, dir, digest(string(meta)), 4096, func() error { return nil }); !errors.Is(e, damaged) {
		t.Fatal(e)
	}
	if _, e := os.Lstat(outside + "/out"); !os.IsNotExist(e) {
		t.Fatal("escaped")
	}
}
