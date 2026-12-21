package main

import (
	"strings"
	"testing"
)

func TestRouterProfileHasNoDeveloperAccess(t *testing.T) {
	router := guest{request: request{Name: "office", Profile: routerProfile}, dir: containers + "/office"}
	router.raw = "name=office\nhostname=office\nrootfs_path=" + router.dir + "/rootfs.img\n" +
		"unprivileged=1\nenable_android_storage=0\nenable_hw_access=0\nselinux_permissive=0\n" +
		"run_at_boot=0\nnet_mode=nat\nbind_mounts=\n"
	if err := router.parse("router\n"); err != nil {
		t.Fatal(err)
	}
	if !router.state.Isolated || !router.state.Router || router.project != "" {
		t.Fatal("router inherited developer settings")
	}
	router.Settings = router.state.Settings
	next, err := router.render()
	if err != nil || strings.Contains(next, "bind_mounts") {
		t.Fatal("host bind", err)
	}
	for _, pair := range [][2]string{
		{"unprivileged=1", "unprivileged=0"}, {"bind_mounts=", "bind_mounts=/storage/emulated/0:/sdcard:ro"},
		{"enable_hw_access=0", "enable_hw_access=1"}, {"selinux_permissive=0", "selinux_permissive=1"},
		{"net_mode=nat", "net_mode=gateway"}, {"net_mode=nat", "net_mode=none"}, {"bind_mounts=", "privileged=full"},
		{"bind_mounts=", "gateway_container=office"}, {"bind_mounts=", "port_forwards=8888:80/tcp"},
	} {
		changed := router
		changed.raw = strings.Replace(router.raw, pair[0], pair[1], 1)
		if changed.parse("router\n") == nil {
			t.Errorf("accepted unsafe %s", pair[1])
		}
	}
	if router.parse("/data/local/work/projects\n10459\n1\n") == nil {
		t.Fatal("accepted projects marker")
	}
	for _, o := range []options{
		{Network: "gateway", Gateway: "other"}, {Network: "nat", Shares: []string{"sdcard"}},
		{Network: "nat", Mounts: []folderMount{{}}}, {Network: "nat", Forwards: []forward{{8080, 80, "tcp"}}},
	} {
		if o.validRole("office", routerProfile) {
			t.Fatalf("router accepted %+v", o)
		}
	}
}

func TestGatewayConfigRoundTrip(t *testing.T) {
	g, marker := sample()
	if err := g.parse(marker); err != nil {
		t.Fatal(err)
	}
	g.state.CanNetwork = true
	g.Settings = g.state.Settings
	g.Settings.Shares = nil // The Ubuntu build host has no Android FUSE directory.
	g.Settings.Network = "gateway"
	g.Settings.Gateway = "router-1"
	if _, err := g.render(); err == nil {
		t.Fatal("bridge capability missing")
	}
	g.state.HasBridge = true
	next, err := g.render()
	if err != nil {
		t.Fatal(err)
	}
	for _, s := range []string{"net_mode=gateway", "gateway_container=router-1", "gateway_bridge=" + lanBridge("router-1"),
		"gateway_net=lan", "gateway_lan_ifname=eth1", "future_option=opaque_123", g.project} {
		if !strings.Contains(next, s) {
			t.Fatal("missing", s)
		}
	}
	for _, pair := range [][2]string{
		{"gateway_container=router-1", "gateway_container=debian-13"}, {"gateway_net=lan", "gateway_net=guest"},
		{"gateway_lan_ifname=eth1", "gateway_lan_ifname=eth0"}, {lanBridge("router-1"), "wlan0"},
		{"gateway_net=lan", "gateway_net=lan\nstatic_nat_ip=172.29.2.3"},
		{"gateway_net=lan", "gateway_net=lan\ndns_servers=1.1.1.1"},
	} {
		other, _ := sample()
		other.raw = strings.Replace(next, pair[0], pair[1], 1)
		if other.parse(marker) == nil {
			t.Errorf("accepted %q", pair[1])
		}
	}
	h, _ := sample()
	h.raw = next
	if err = h.parse(marker); err != nil || h.state.Settings.Gateway != "router-1" {
		t.Fatal("round trip", err)
	}
	h.state.CanNetwork = true
	h.state.HasIPv6 = true
	h.Settings = h.state.Settings
	h.Settings.Network = "nat"
	h.Settings.Gateway = ""
	result, err := h.render()
	if err != nil || strings.Contains(result, "gateway_") || !strings.Contains(result, "net_mode=nat\n") {
		t.Fatal("gateway fields survived", err)
	}
}

func TestGatewayFieldsFailClosed(t *testing.T) {
	g := options{Network: "gateway", Gateway: "router"}
	if !g.validRole("client", "debian-13") {
		t.Fatal("valid guest")
	}
	for _, name := range []string{"", "../host", "client", "guest\nnet_mode=host", "--option", "a:b", "router."} {
		o := g
		o.Gateway = name
		if o.validRole("client", "debian-13") {
			t.Fatal(name)
		}
	}
	for _, change := range []func(*options){
		func(o *options) { o.Forwards = []forward{{8080, 80, "tcp"}} }, func(o *options) { o.Upstreams = []string{"wlan0"} },
		func(o *options) { o.Network = "none" }, func(o *options) { o.Network = "nat" },
		func(o *options) { o.NatIP = "172.29.2.3" }, func(o *options) { o.DNS = "1.1.1.1" },
	} {
		o := g
		change(&o)
		if o.validRole("client", "debian-13") {
			t.Fatal("gateway retained NAT settings")
		}
	}
}

func TestGatewayBridgeOwnership(t *testing.T) {
	router := "office"
	bridge := lanBridge(router)
	if len(bridge) > 15 || !strings.HasPrefix(bridge, "ag-lan-") || lanBridge("home") == bridge {
		t.Fatal(bridge)
	}
	client := cable("c", "client")
	uplink := cable("g", router+":lan")
	if checkLAN(router, nil, []string{uplink}) != nil || checkLAN(router, []string{"client"}, []string{uplink, client}) != nil {
		t.Fatal("rejected known peers")
	}
	for _, members := range [][]string{nil, {client}, {"wlan0"}, {uplink, "eth0"}, {uplink, cable("c", "foreign")}} {
		if checkLAN(router, []string{"client"}, members) == nil {
			t.Fatal(members)
		}
	}
}
