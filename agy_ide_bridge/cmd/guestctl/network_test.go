package main

import (
	"fmt"
	"slices"
	"strings"
	"testing"
)

func TestNatIP(t *testing.T) {
	for _, ip := range []string{"", "172.29.1.1", "172.29.254.254", "172.29.24.20"} {
		if !validIP(ip) {
			t.Fatal(ip)
		}
	}
	for _, ip := range []string{"172.28.1.2", "172.29.0.1", "172.29.255.2", "172.29.1.0", "172.29.1.255", "172.29.01.2",
		"172.29.5.8/16", "172.29.1.2\nrun_at_boot=1", "::ffff:172.29.1.1"} {
		if validIP(ip) {
			t.Fatal(ip)
		}
	}
}

func TestForwardParser(t *testing.T) {
	valid := []forward{{8080, 80, "tcp"}, {8080, 80, "udp"}, {65535, 65535, "tcp"}}
	rules, err := parseForwards("8080:80,8080:80/udp,65535")
	if err != nil || !slices.Equal(rules, valid) {
		t.Fatal(rules, err)
	}
	for _, value := range []string{"22:22,23:22", "8080:80/tcp,8080:81/tcp", "22,22", "22,", "22:22/tcp\n", "0", "65536", "1:0", "1:65536", "1:-1",
		"80:80/tcp66", "1:2/udp4", "1:2/sctp", "1-4:5-8/tcp", "22:22/tcp;id", "+22", "02", "80:80/udp\nfoo=1"} {
		if _, err := parseForwards(value); err == nil {
			t.Fatal(value)
		}
	}
	many := []forward{}
	for i := 1; i <= 32; i++ {
		many = append(many, forward{i, 65536 - i, "tcp"})
	}
	if !validForwards(many) || validForwards(append(many, valid[0])) {
		t.Fatal("32 rule limit")
	}
}

func TestIPv6Ports(t *testing.T) {
	const ports = "8080:80/tcp,8080:80/tcp6,8081:81/tcp6,8080:80/udp6"
	rules, err := parseForwards(ports)
	if err != nil || len(rules) != 4 || rules[3].Protocol != "udp6" {
		t.Fatal(rules, err)
	}
	for _, conflict := range []string{"8081:85/tcp6", "8082:81/tcp6", "8080:80/udp6"} {
		if _, err := parseForwards(ports + "," + conflict); err == nil {
			t.Fatal(conflict)
		}
	}
	g, marker := sample()
	if err := g.parse(marker); err != nil {
		t.Fatal(err)
	}
	g.state.CanNetwork = true
	g.Settings = g.state.Settings
	g.Settings.Shares = nil
	g.Settings.Forwards = rules
	g.state.HasIPv6 = true
	if _, err := g.render(); err != ipv6PortsUnavailable {
		t.Fatal("filter missing", err)
	}
	g.state.HasIPv6Ports = true
	if _, err := g.render(); err != invalid {
		t.Fatal("missing confirmation", err)
	}
	g.Confirm = g.Name
	content, err := g.render()
	if err != nil || !strings.Contains(content, "port_forwards="+ports+"\n") {
		t.Fatal(content, err)
	}
	g, _ = sample()
	g.raw = content
	if err := g.parse(marker); err != nil || !slices.Equal(g.state.Settings.Forwards, rules) {
		t.Fatal("round trip", err)
	}
	g.state.CanNetwork = true
	g.state.HasIPv6 = true
	g.state.HasIPv6Ports = true
	g.Settings = g.state.Settings
	g.Settings.DisableIPv6 = true
	if _, err := g.render(); err != ipv6PortsUnavailable {
		t.Fatal("disabled with saved IPv6 forwards", err)
	}
	g.state.HasIPv6Ports = false
	g.Settings.Forwards = rules[:1]
	g.Confirm = ""
	if _, err := g.render(); err != nil {
		t.Fatal("cannot remove stale forwards", err)
	}
	if checkIPv6Ports(false, rules, func() bool { return false }) != ipv6PortsUnavailable ||
		checkIPv6Ports(true, rules, func() bool { return true }) != ipv6PortsUnavailable ||
		checkIPv6Ports(false, rules, func() bool { return true }) != nil ||
		checkIPv6Ports(true, rules[:1], nil) != nil || installExit(ipv6PortsUnavailable) != 59 {
		t.Fatal("IPv6 preflight")
	}
}

func TestIPv6Reservations(t *testing.T) {
	peer := map[string]string{"net_mode": "nat", "port_forwards": "8081:82/tcp6"}
	listener := "sl local_address rem_address st\n0: 00000000000000000000000000000000:1F91 00000000:0000 0A\n"
	for _, tc := range []struct {
		proto        string
		socket, peer error
	}{
		{"tcp", portTaken, nil}, {"tcp6", portTaken, portTaken}, {"udp6", nil, nil},
	} {
		rules := []forward{{8080, 80, tc.proto}, {8081, 81, tc.proto}, {8082, 82, tc.proto}}
		if checkPeer(peer, "", rules) != tc.peer ||
			checkSockets(strings.NewReader(listener), "tcp6", rules) != tc.socket ||
			checkSockets(strings.NewReader(strings.Replace(listener, " 0A", " 01", 1)), "tcp6", rules) != nil {
			t.Fatal(tc.proto)
		}
	}
	if checkSockets(strings.NewReader(listener), "tcp", []forward{{8081, 80, "tcp6"}}) != nil ||
		checkSockets(strings.NewReader(listener), "udp6", []forward{{8081, 80, "udp6"}}) != portTaken {
		t.Fatal("socket family and protocol")
	}
}

func TestNATRoundTrip(t *testing.T) {
	g, marker := sample()
	if err := g.parse(marker); err != nil {
		t.Fatal(err)
	}
	g.Settings = g.state.Settings
	g.Settings.Shares = nil
	g.Settings.NatIP = "172.29.8.9"
	g.Settings.Forwards = []forward{{8080, 80, "tcp"}, {8080, 80, "udp"}}
	if _, err := g.render(); err != unsupported {
		t.Fatal("kernel check", err)
	}
	g.state.CanNetwork = true
	for _, g.Confirm = range []string{"", "wrong"} {
		if _, err := g.render(); err != invalid {
			t.Fatal("confirmation", err)
		}
	}
	g.Confirm = g.Name
	rendered, err := g.render()
	if err != nil || strings.Count(rendered, "port_forwards=") != 1 ||
		!strings.Contains(rendered, "static_nat_ip=172.29.8.9\n") || !strings.Contains(rendered, "port_forwards=8080:80/tcp,8080:80/udp\n") {
		t.Fatal(rendered, err)
	}
	again, _ := sample()
	again.raw = rendered
	if err := again.parse(marker); err != nil || !slices.Equal(again.state.Settings.Forwards, g.Settings.Forwards) || again.state.Settings.NatIP != g.Settings.NatIP {
		t.Fatal(err)
	}
	again.state.CanNetwork = true
	again.Settings = again.state.Settings
	again.Settings.Network = "none"
	if _, err := again.render(); err == nil {
		t.Fatal("switching off must not drop ports")
	}
	again.Settings.Network = "nat"
	again.Settings.Forwards = nil
	if _, err := again.render(); err == nil {
		t.Fatal("omitted list")
	}
	again.Settings.Forwards = []forward{}
	again.Settings.NatIP = ""
	reset, err := again.render()
	if err != nil || strings.Contains(reset, "port_forwards=") || strings.Contains(reset, "static_nat_ip=") || !strings.Contains(reset, "future_option=opaque_123") {
		t.Fatal(reset, err)
	}
	converted, _ := again.convertedSettings()
	if !strings.Contains(converted, "port_forwards=8080:80/tcp,8080:80/udp\n") {
		t.Fatal(converted)
	}
}

func TestCustomNetworkPreserved(t *testing.T) {
	g, marker := sample()
	const custom = "static_nat_ip=172.29.1.9\nport_forwards=8000-8099:80-179/tcp\n"
	g.raw += custom
	if err := g.parse(marker); err != nil || !g.customNAT {
		t.Fatal(err)
	}
	g.Settings = g.state.Settings
	g.Settings.Shares = nil
	g.Settings.Hostname = "other"
	if s, err := g.render(); err != nil || !strings.Contains(s, custom) {
		t.Fatal(s, err)
	}
	g.Settings.NatIP = "172.29.2.2"
	if _, err := g.render(); err != unsupported {
		t.Fatal(err)
	}
}

func TestPeerReservations(t *testing.T) {
	fields := map[string]string{"net_mode": "nat", "static_nat_ip": "172.29.3.116", "port_forwards": "5555:80/tcp"}
	if checkPeer(fields, "172.29.3.116", nil) != addressTaken {
		t.Fatal("IP conflict")
	}
	if checkPeer(fields, "", []forward{{5555, 81, "tcp"}}) != portTaken {
		t.Fatal("host overlap")
	}
	if checkPeer(fields, "172.29.5.1", []forward{{5555, 80, "udp"}, {5556, 80, "tcp"}}) != nil {
		t.Fatal("independent mapping")
	}
	fields["port_forwards"] = "100-300:1-201/tcp"
	if checkPeer(fields, "", []forward{{101, 80, "tcp"}}) != networkUnknown {
		t.Fatal("unrecognized forwarding list")
	}
}

func TestListenerConflicts(t *testing.T) {
	rules := []forward{{8080, 80, "tcp"}, {9999, 53, "udp"}}
	for _, tc := range []struct {
		proto, state string
		port         int
		want         error
	}{
		{"tcp", "0A", 8080, portTaken}, {"tcp", "01", 8080, nil}, {"tcp", "0A", 9999, nil},
		{"udp", "07", 9999, portTaken}, {"udp", "07", 8080, nil}, {"tcp", "0A", 8081, nil},
	} {
		for _, ip := range []string{"0100007F", "00000000000000000000000000000000"} {
			f := fmt.Sprintf("sl local_address rem_address st\n0: %s:%04X 00000000:0000 %s\n", ip, tc.port, tc.state)
			if err := checkSockets(strings.NewReader(f), tc.proto, rules); err != tc.want {
				t.Fatal(tc, err)
			}
		}
	}
	for _, data := range []string{"", "sl local_address\n0: x", "sl local_address\n0: bad:x bad 0A"} {
		if checkSockets(strings.NewReader(data), "tcp", rules) != networkUnknown {
			t.Fatal("malformed input")
		}
	}
}
