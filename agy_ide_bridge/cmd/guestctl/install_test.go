package main

import (
	"os"
	"strings"
	"testing"

	"golang.org/x/sys/unix"
)

func TestInstallationInput(t *testing.T) {
	const stage = ".ubuntu.9aZx56"
	const request = `{"name":"lab","profile":"debian-13","action":"install","settings":{"hostname":"desk","network":"none"}}`
	if _, err := installRequest(stage, request); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []string{"../.ubuntu.abcdef", ".ubuntu.123456/..", "/data/test", "lab", ".ubuntu.abcdefg", ".ubuntu.abcdef\n"} {
		if _, err := installRequest(bad, request); err == nil {
			t.Fatal(bad)
		}
	}
	for _, raw := range []string{strings.Replace(request, "lab", "../lab", 1), strings.Replace(request, "install", "save", 1),
		strings.Replace(request, "debian-13", "alien", 1), strings.Replace(request, `"none"`, `"none","dns":"1.1.1.1"`, 1),
		strings.Replace(request, `"none"`, `"none","natIp":"172.29.2.3"`, 1), "{}"} {
		if _, err := installRequest(stage, raw); err == nil {
			t.Fatal(raw)
		}
	}
	for e, n := range map[error]int{nil: 0, busy: 48, addressTaken: 54, portTaken: 55, networkUnknown: 56, unix.EEXIST: 46, unix.ENOSPC: 51, invalid: 45} {
		if installExit(e) != n {
			t.Fatal(e)
		}
	}
}

func TestDirectoryBeforePublication(t *testing.T) {
	g, marker := sample()
	g.raw = strings.Replace(g.raw, "/rootfs.img", "/rootfs", 1)
	stage := t.TempDir()
	if g.parseAt(marker, stage) == nil {
		t.Fatal("missing staged tree")
	}
	if e := os.Mkdir(stage+"/rootfs", 0700); e != nil {
		t.Fatal(e)
	}
	if e := g.parseAt(marker, stage); e != nil {
		t.Fatal(e)
	}
	g.state.CanNetwork = true
	g.Settings = options{Hostname: "studio", Network: "none"}
	text, err := g.render()
	if err != nil || !strings.Contains(text, "rootfs_path="+g.dir+"/rootfs\n") || !strings.Contains(text, "hostname=studio\n") ||
		!strings.Contains(text, "net_mode=none\n") || strings.Contains(text, "/sdcard:") || !strings.Contains(text, g.project) {
		t.Fatal(text, err)
	}
}
