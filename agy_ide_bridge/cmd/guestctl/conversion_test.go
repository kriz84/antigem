package main

import (
	"encoding/json"
	"os"
	"strings"
	"testing"
)

func TestMissingMarkerIsDistinctFromUnsafeMarker(t *testing.T) {
	path := t.TempDir() + "/record"
	if _, err := read(path); !os.IsNotExist(err) {
		t.Fatal("an interrupted copy has no completed record", err)
	}
	if err := os.Symlink("missing", path); err != nil {
		t.Fatal(err)
	}
	if _, err := read(path); err != invalid {
		t.Fatal("a symlink cannot stand in for an absent marker", err)
	}
}

func TestAccountIDMapping(t *testing.T) {
	for _, entry := range []struct {
		row    string
		passwd bool
	}{
		{"debian:x:1000:1000:AntiGem:/home/debian:/bin/bash\n", true},
		{"debian:x:1000:dev\n", false},
	} {
		changed, err := moveLogin(entry.row, "debian", 1000, 10459, entry.passwd)
		if err != nil || !strings.Contains(changed, ":10459:") {
			t.Fatal(changed, err)
		}
		round, err := moveLogin(changed, "debian", 10459, 1000, entry.passwd)
		if err != nil || round != entry.row {
			t.Fatal(round, err)
		}
		for _, bad := range []string{"", entry.row + entry.row, strings.ReplaceAll(entry.row, "1000", "999"),
			strings.ReplaceAll(entry.row, "debian", "other"), entry.row + strings.ReplaceAll(changed, "debian", "other")} {
			if _, err := moveLogin(bad, "debian", 1000, 10459, entry.passwd); err == nil {
				t.Fatal("unsafe login", bad)
			}
		}
	}
}

func TestMappedFilesRefuseConflictsAndIgnoreSymlinkTargets(t *testing.T) {
	dir := t.TempDir()
	tree := dir + "/rootfs"
	if err := os.Mkdir(tree, 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(dir, tree+"/external"); err != nil {
		t.Fatal(err)
	}
	// The destination is already the owner of the tree, refuse before any chown.
	if err := moveFiles(tree, 1000, os.Getuid()); err != accountConflict {
		t.Fatal(err)
	}
	if err := moveFiles(tree, 500000, 600000); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(tree, dir+"/alias"); err != nil {
		t.Fatal(err)
	}
	if hasRootOwner(dir+"/alias", uint32(os.Getuid())) {
		t.Fatal("accepted symlink as root")
	}
}

func TestConversionRoundTripPreservesAllSharesAndUnrelatedFields(t *testing.T) {
	g, share := sample()
	g.raw = strings.ReplaceAll(g.raw, "projects:rw:owner", "projects:owner")
	if err := g.parse(share); err != nil {
		t.Fatal(err)
	}
	next, marker := g.convertedSettings()
	if marker != strings.TrimSuffix(share, "1\n")+"0\n" || strings.Contains(next, "owner=1000") {
		t.Fatal(next, marker)
	}
	priv, _ := sample()
	priv.raw = next
	if err := priv.parse(marker); err != nil || priv.state.Isolated {
		t.Fatal(err)
	}
	again, back := priv.convertedSettings()
	if back != share || again != strings.ReplaceAll(g.raw, "projects:owner", "projects:rw:owner") {
		t.Fatal(again, back)
	}
}

func TestGuestConversionRequiresKnownCapabilitiesAndConfig(t *testing.T) {
	g, share := sample()
	g.raw = strings.ReplaceAll(g.raw, "future_option=opaque_123", "enable_hw_access=0")
	if err := g.parse(share); err != nil {
		t.Fatal(err)
	}
	caps := map[string]json.RawMessage{}
	for _, k := range []string{"requirements_met", "loop", "ext4", "user_ns", "idmapped_binds", "seccomp", "cgroup2", "mnt_ns"} {
		caps[k] = json.RawMessage("1")
	}
	if !g.canConvert(caps) {
		t.Fatal("managed guest refused")
	}
	for k := range caps {
		caps[k] = json.RawMessage("0")
		if g.canConvert(caps) {
			t.Fatal("missing", k)
		}
		caps[k] = json.RawMessage("1")
	}
	for _, k := range []string{"privileged", "force_cgroupv1", "enable_android_storage", "init_path", "unknown", "selinux_permissive"} {
		g.fields[k] = "1"
		if g.canConvert(caps) {
			t.Fatal("accepted", k)
		}
		delete(g.fields, k)
	}
	g.state.TypeCopy = "partial"
	if g.canConvert(caps) {
		t.Fatal("would overwrite staging")
	}
}

func TestNetworkModeAndIPv6(t *testing.T) {
	g, share := sample()
	g.raw += "static_nat_ip=172.29.2.15\ndisable_ipv6=0\n"
	if err := g.parse(share); err != nil {
		t.Fatal(err)
	}
	g.Settings = g.state.Settings
	g.Settings.Network = "none"
	if _, err := g.render(); err == nil {
		t.Fatal("ignored network prerequisites")
	}
	g.state.CanNetwork = true
	g.Settings.DisableIPv6 = true
	g.Settings.Shares = nil
	// Android folders cannot be probed on the test host.
	next, err := g.render()
	if err != nil || !strings.Contains(next, "net_mode=none\n") || strings.Contains(next, "static_nat_ip") ||
		!strings.Contains(next, "disable_ipv6=1\n") || strings.Count(next, "net_mode=") != 1 {
		t.Fatal(next, err)
	}
	fresh, _ := sample()
	fresh.raw = next
	if err = fresh.parse(share); err != nil || fresh.state.Settings.Network != "none" || !fresh.state.Settings.DisableIPv6 {
		t.Fatal(err)
	}
	fresh.state.CanNetwork = true
	fresh.Settings = fresh.state.Settings
	fresh.Settings.Network = "nat"
	fresh.Settings.DisableIPv6 = false
	if _, err = fresh.render(); err == nil {
		t.Fatal("IPv6 enabled without support")
	}
	fresh.state.HasIPv6 = true
	if _, err = fresh.render(); err != nil {
		t.Fatal(err)
	}
	for _, mode := range []string{"", "host", "gateway", "nat\nprivileged=full", "macvlan"} {
		fresh.Settings.Network = mode
		if _, err = fresh.render(); err == nil {
			t.Fatal("accepted", mode)
		}
	}
}
