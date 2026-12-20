package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestFolderSpec(t *testing.T) {
	for _, spec := range []string{
		android + "/Download/My Music:/mnt/My Music:ro",
		"/storage/00AB-1234/Grüße:/media/Photos:rw:owner=65535",
		android + "/Android/media/a.b:/srv/data:ro:owner=0",
	} {
		m, err := parseMount(spec, true)
		if err != nil || m.spec() != spec {
			t.Fatal(spec, err)
		}
		if _, err = parseMount(spec, false); (err != nil) != (m.Owner != nil) {
			t.Fatal(spec)
		}
	}
	for _, spec := range []string{android + "/Download:/mnt/a:rw:owner=-1", android + "/Download:/mnt/a:ro:owner=65536", android + "/Download:/mnt/a:ro:rw", android + "/Download:/mnt/a:foo", android + "/Download:/mnt/a:rw:owner=01"} {
		if _, err := parseMount(spec, true); err == nil {
			t.Fatal(spec)
		}
	}
}

func TestFolderBoundaries(t *testing.T) {
	for _, s := range []string{"/", "/storage/emulated/0", "/data/adb", "/storage/abcd-0123", "/storage/self/primary/Foo", android + "/Android/data/private", android + "/ANDROID/Obb", android + "/Android", android + "/Download\nother", android + "/a,b", android + "/folder:ro", android + "/a/../../etc", android + "/a//b", android + "/x\u202e", android + "/x/ ..", android + "/x/./y"} {
		if validSource(s) {
			t.Fatal(s)
		}
	}
	for _, p := range []string{"", "/", "/mnt", "/srv", "/usr/bin", "/mnt/..", "/mnt/sub/../escape", "/mnt/t:rw", "/mnt/x,config", "/mnt/hi\nrun_at_boot=1", "/home/ubuntu/projects", "/sdcard", "/media/q\\r"} {
		if validTarget(p) {
			t.Fatal(p)
		}
	}
	m := folderMount{Source: android + "/Download/My Files", Target: "/mnt/Music", ReadOnly: true}
	for _, other := range []folderMount{{Source: android + "/download", Target: "/mnt/files"}, {Source: m.Source + "/private", Target: "/media/priv"}, {Source: android + "/Movies", Target: m.Target + "/child"}} {
		o := options{Mounts: []folderMount{m, other}}
		if o.validMounts(true) {
			t.Fatal(other)
		}
	}
	o := options{Mounts: []folderMount{m}}
	for _, id := range []string{"sdcard", "Download", "Music"} {
		o.Shares = []string{id}
		if o.validMounts(true) {
			t.Fatal(id)
		}
	}
	o.Shares = []string{"Movies"}
	if !o.validMounts(true) {
		t.Fatal("unrelated directory")
	}
	m.Source = android + "/" + strings.Repeat("x", 1400)
	if (options{Mounts: []folderMount{m}}).validMounts(true) {
		t.Fatal("overlong")
	}
}

func TestMissingFolderRemainsEditable(t *testing.T) {
	g, marker := sample()
	source := android + "/Download/antigem-test-missing"
	g.raw = strings.Replace(g.raw, android+":/sdcard:ro", source+":/mnt/test:rw:owner=1000", 1)
	if err := g.parse(marker); err != nil {
		t.Fatal(err)
	}
	saved := g.state.Settings
	if len(saved.Mounts) != 1 || *saved.Mounts[0].Owner != 1000 {
		t.Fatal(saved.Mounts)
	}
	raw, share := g.convertedSettings()
	if !strings.Contains(raw, source+":/mnt/test:rw\n") {
		t.Fatal(raw)
	}
	other, _ := sample()
	other.raw = raw
	if err := other.parse(share); err != nil || other.state.Settings.Mounts[0].Owner != nil {
		t.Fatal(err)
	}
	g.Settings = saved
	if _, err := g.render(); err != mountError {
		t.Fatal(err)
	}
	g.Settings.Mounts = nil
	if _, err := g.render(); err != invalid {
		t.Fatal("omission must not delete mounts")
	}
	g.Settings.Mounts = []folderMount{}
	raw, err := g.render()
	if err != nil || strings.Contains(raw, source) || !strings.Contains(raw, g.project) {
		t.Fatal(raw, err)
	}
	if installExit(mountError) != 57 {
		t.Fatal("wrong error")
	}
}

func TestFolderSourceRejectsSymlink(t *testing.T) {
	root := t.TempDir()
	if err := os.MkdirAll(filepath.Join(root, "real", "nested"), 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(filepath.Join(root, "real"), filepath.Join(root, "link")); err != nil {
		t.Fatal(err)
	}
	if !canonicalDir(filepath.Join(root, "real", "nested")) || canonicalDir(filepath.Join(root, "link", "nested")) {
		t.Fatal(root)
	}
}

func TestDroidspacesSavedBinds(t *testing.T) {
	for _, pair := range [][2]string{{"", ":rw"}, {":owner", ":rw:owner=0"}, {":ro:owner", ":ro:owner=0"}, {":owner=1000", ":rw:owner=1000"}} {
		base := android + "/Download/My Music:/mnt/My Music"
		m, err := parseMount(base+pair[0], true)
		if err != nil || m.spec() != base+pair[1] {
			t.Fatal(pair, err)
		}
	}
}
