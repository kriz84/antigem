package main

import (
	"slices"
	"strings"
	"testing"
)

func TestUplinkLimits(t *testing.T) {
	names := []string{"v4-rmnet_data??", "wlan0", "rmnet*", "usb_0.7"}
	for i := 0; i < 28; i++ {
		names = append(names, "eth"+string(rune('A'+i/2))+string(rune('0'+i%2)))
	}
	for _, list := range [][]string{nil, names} {
		parsed, err := parseUplinks(strings.Join(list, ","))
		if err != nil || !slices.Equal(list, parsed) {
			t.Fatal(parsed, err)
		}
	}
	for _, invalid := range []string{"wlan0,wlan0", "foo,", ",bar", "en 1", "one,two\ndns_servers=", "name/..", "lo:1", "..", ";", "ä", "v4-rmnet_data???", strings.Join(names, ",") + ",extra"} {
		if _, err := parseUplinks(invalid); err == nil {
			t.Errorf("accepted %q", invalid)
		}
	}
	if validUplinks([]string{"wlan0,eth0"}) {
		t.Fatal("raw config injection")
	}
}

func TestUplinkRoundTrip(t *testing.T) {
	g, marker := sample()
	g.raw += "upstream_interfaces=eth0,wlan*,rmnet?\n"
	if err := g.parse(marker); err != nil || g.customNAT {
		t.Fatal(err)
	}
	g.Settings = g.state.Settings
	g.Settings.Shares = nil
	if !slices.Equal(g.Settings.Upstreams, []string{"eth0", "wlan*", "rmnet?"}) {
		t.Fatal(g.Settings)
	}
	g.Settings.Upstreams = []string{"wlan*", "eth0", "rmnet?"}
	if _, err := g.render(); err != unsupported {
		t.Fatal("kernel check", err)
	}
	g.state.CanNetwork = true
	rendered, err := g.render()
	if err != nil || !strings.Contains(rendered, "upstream_interfaces=wlan*,eth0,rmnet?\n") || strings.Count(rendered, "upstream_interfaces=") != 1 {
		t.Fatal(rendered, err)
	}
	again, _ := sample()
	again.raw = rendered
	if err := again.parse(marker); err != nil || !slices.Equal(again.state.Settings.Upstreams, g.Settings.Upstreams) {
		t.Fatal(err)
	}
	converted, _ := again.convertedSettings()
	if !strings.Contains(converted, "upstream_interfaces=wlan*,eth0,rmnet?\n") {
		t.Fatal(converted)
	}
	for _, bad := range [][]string{nil, {"wlan0", "wlan0"}, {"bad,name"}} {
		g.Settings.Upstreams = bad
		if _, err := g.render(); err != invalid {
			t.Fatal(bad, err)
		}
	}
	g.Settings.Upstreams = []string{}
	g.Settings.Network = "none"
	if _, err := g.render(); err != invalid {
		t.Fatal("silent removal", err)
	}
	g.Settings.Network = "nat"
	s, err := g.render()
	if err != nil || strings.Contains(s, "upstream_interfaces=") || !strings.Contains(s, "future_option=opaque_123") {
		t.Fatal(s, err)
	}
}

func TestExternalUplinksLocked(t *testing.T) {
	g, marker := sample()
	const external = "upstream_interfaces=wlan0,[a-d]*\n"
	g.raw += external
	if err := g.parse(marker); err != nil || !g.customNAT {
		t.Fatal(err)
	}
	g.Settings = g.state.Settings
	g.Settings.Shares = nil
	g.Settings.Hostname = "other"
	if s, err := g.render(); err != nil || !strings.Contains(s, external) {
		t.Fatal(s, err)
	}
	g.Settings.Upstreams = []string{"rmnet*"}
	if _, err := g.render(); err != unsupported {
		t.Fatal(err)
	}
}

func TestUplinkRoutes(t *testing.T) {
	a := `default via 10.1.1.1 dev wlan0 table wlan0
default dev eth1
default dev wlan0
default dev dummy0
default dev ag-br0
default dev ds-other
default dev lo
default dev eth0 linkdown
default dev bad:name
default dev rmnet*
default dev
unreachable default
10.0.0.1 dev private`
	b := "default dev wlan0 table 132\ndefault via fe80::1 dev rmnet_data8 metric 3"
	expected := []defaultRoute{{"eth1", true, false}, {"rmnet_data8", false, true}, {"wlan0", true, true}}
	if got := defaultRoutes(a, b); !slices.Equal(got, expected) {
		t.Fatal(got)
	}
	if got := defaultRoutes("", ""); got == nil || len(got) != 0 {
		t.Fatal(got)
	}
}

func TestSharedNATPolicy(t *testing.T) {
	active := []byte(`{"running":[{"name":"a"},{"name":"b"}]}`)
	readPeer := func(name string) (string, error) {
		if name == "a" {
			return "name=a\nnet_mode=none\n", nil
		}
		return "name=b\nnet_mode=nat\nupstream_interfaces=wlan0,eth0\n", nil
	}
	pins := []string{"wlan0", "eth0"}
	if err := checkUplinkPeers(pins, active, readPeer); err != nil {
		t.Fatal(err)
	}
	if err := checkUplinkPeers(pins, []byte(`{"running":[]}`), readPeer); err != nil {
		t.Fatal(err)
	}
	for _, other := range [][]string{nil, {"eth0", "wlan0"}, {"wlan0"}} {
		if err := checkUplinkPeers(other, active, readPeer); err != uplinkConflict {
			t.Fatal(other, err)
		}
	}
	auto := func(name string) (string, error) { return "name=" + name + "\nnet_mode=nat\n", nil }
	if err := checkUplinkPeers(pins, active, auto); err != uplinkConflict {
		t.Fatal(err)
	}
	if err := checkUplinkPeers(nil, active, auto); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []string{"{}", `{"running":[{"name":"../guest"}]}`, `{"running":[{"name":"wrong"}]}`} {
		if err := checkUplinkPeers(nil, []byte(bad), readPeer); err != networkUnknown {
			t.Fatal(bad, err)
		}
	}
}
