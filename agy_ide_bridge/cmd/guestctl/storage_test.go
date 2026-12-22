package main

import (
	"encoding/json"
	"errors"
	"os"
	"strings"
	"testing"
)

func TestExplicitStorageTarget(t *testing.T) {
	g, share := sample()
	if err := g.parse(share); err != nil {
		t.Fatal(err)
	}
	if got := g.storageSettings(false); got != strings.Replace(g.raw, "/rootfs.img\n", "/rootfs\n", 1) {
		t.Fatalf("unrelated config changed %q", got)
	}
	if got := g.storageSettings(true); got != g.raw {
		t.Fatal("resize changed settings")
	}
	caps := map[string]json.RawMessage{"loop": []byte("1"), "mnt_ns": []byte("1"), "ext4": []byte("1")}
	g.state.CanStore = g.canStore(caps)
	g.state.Image = 8 << 30
	if g.validStorageTarget() {
		t.Fatal("missing gib requests a directory")
	}
	for _, n := range []int{-1, 0, 1, 3, 4, 8, 32, 512, 513} {
		g.GiB = &n
		if g.validStorageTarget() != (n == 0 || n == 4 || n == 32 || n == 512) {
			t.Errorf("size %d", n)
		}
	}
	zero := 0
	g.GiB = &zero
	g.state.Image = 0
	if g.validStorageTarget() {
		t.Error("directory to directory")
	}
	g.state.TypeCopy = "partial"
	if g.canStore(caps) {
		t.Error("existing working copy")
	}
	g.state.TypeCopy = ""
	delete(caps, "mnt_ns")
	if g.canStore(caps) {
		t.Error("no private mounts")
	}
}

func TestStorageCopiesPrivateFilesAndLinks(t *testing.T) {
	src, dst := t.TempDir(), t.TempDir()
	data := src + "/.data"
	if err := os.WriteFile(data, []byte("private"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Link(data, src+"/hard"); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink("/unrelated", src+"/sym"); err != nil {
		t.Fatal(err)
	}
	info := archiveInfo{Format: archiveVersion, Name: "test", Profile: "debian-13", Size: 512, Owner: 10459}
	sum, err := copyStorage(src, dst, info, func() error { return nil })
	if err != nil {
		t.Fatal(err)
	}
	for _, root := range []string{src, dst} {
		got, e := treeHash(root, info)
		if e != nil || got != sum {
			t.Fatal("tree mismatch", e)
		}
	}
	if err = os.WriteFile(dst+"/hard", []byte("changed"), 0600); err != nil {
		t.Fatal(err)
	}
	if got, e := treeHash(dst, info); e != nil || got == sum {
		t.Error("file change not detected", e)
	}
	if got, e := treeHash(src, info); e != nil || got != sum {
		t.Error("modified original", e)
	}
	if _, err = copyStorage(src, t.TempDir(), info, func() error { return space }); !errors.Is(err, space) {
		t.Error("no space", err)
	}
	info.Owner = 0
	if _, err = copyStorage(src, t.TempDir(), info, func() error { return nil }); !errors.Is(err, accountConflict) {
		t.Error("bad source owner", err)
	}
}

func TestStorageSlotIsBoundToBothDirectories(t *testing.T) {
	a, b, c := t.TempDir(), t.TempDir(), t.TempDir()
	marker := directoryID(a) + "\n" + directoryID(b)
	if !matchesStoragePair(marker, a, b) || !matchesStoragePair(marker, b, a) || matchesStoragePair(marker, c, a) || matchesStoragePair("", a, b) {
		t.Error("incorrect storage identities")
	}
	if err := os.Symlink(a, b+"/rootfs"); err != nil {
		t.Fatal(err)
	}
	if !errors.Is(knownTree(b, true), invalid) || !errors.Is(removeStorageTree(b), invalid) {
		t.Error("followed directory symlink")
	}
	if directoryID(a) == "" {
		t.Error("unrelated tree removed")
	}
}
