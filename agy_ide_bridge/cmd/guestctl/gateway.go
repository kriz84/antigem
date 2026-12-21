package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"strconv"
	"strings"
)

const routerProfile = "openwrt-24.10"
const containers = base + "/Containers"

var (
	gatewayInvalid = errors.New("gateway")
	gatewayPinned  = errors.New("gatewayPinned")
	routerOffline  = errors.New("routerOffline")
	routerInUse    = errors.New("routerInUse")
)

// The Android bridge is private to one router. Never accept an Android
// interface name from a catalog, a settings request or a guest.
func lanBridge(router string) string { return "ag-lan-" + digest(router)[:8] }

func (o options) validRole(name, profile string) bool {
	if profile == routerProfile {
		return o.Network == "nat" && o.Gateway == "" && len(o.Mounts) == 0 &&
			len(o.Shares) == 0 && len(o.Forwards) == 0
	}
	if o.Network == "gateway" {
		return nameRE.MatchString(o.Gateway) && o.Gateway != name && o.DNS == "" &&
			o.NatIP == "" && len(o.Upstreams) == 0 && len(o.Forwards) == 0
	}
	return (o.Network == "nat" || o.Network == "none") && o.Gateway == ""
}

func validLink(fields map[string]string) bool {
	if fields["net_mode"] != "gateway" {
		return fields["gateway_container"] == "" && fields["gateway_bridge"] == "" &&
			fields["gateway_lan_ifname"] == "" && fields["gateway_net"] == ""
	}
	router := fields["gateway_container"]
	return nameRE.MatchString(router) && router != fields["name"] &&
		fields["gateway_net"] == "lan" && fields["gateway_lan_ifname"] == "eth1" &&
		fields["gateway_bridge"] == lanBridge(router) && fields["static_nat_ip"] == "" &&
		fields["dns_servers"] == "" && fields["port_forwards"] == "" && fields["upstream_interfaces"] == ""
}

// A router is a managed, isolated appliance with no host shares. A regular
// Linux guest named "openwrt" is never sufficient and chains cannot form.
func routerConfig(name string) bool {
	if !nameRE.MatchString(name) {
		return false
	}
	dir := containers + "/" + name
	if !privateDir(dir) {
		return false
	}
	p, e := read(dir + "/.antigem-system")
	if e != nil || p != routerProfile+"\n" {
		return false
	}
	marker, e := read(dir + "/.antigem-projects")
	if e != nil {
		return false
	}
	raw, e := read(dir + "/container.config")
	if e != nil {
		return false
	}
	r := guest{request: request{Name: name, Profile: routerProfile}, dir: dir, raw: raw}
	return r.parse(marker) == nil
}

func routerNames() []string {
	entries, _ := os.ReadDir(containers)
	var names []string
	for _, entry := range entries {
		if entry.IsDir() && routerConfig(entry.Name()) {
			names = append(names, entry.Name())
		}
	}
	return names
}

func (o options) checkRouter() error {
	if o.Network == "gateway" && !routerConfig(o.Gateway) {
		return gatewayInvalid
	}
	return nil
}

// Match Droidspaces ds_net_hash_string for the two ends on Android.
func cable(prefix, key string) string {
	h := uint32(5381)
	for i := 0; i < len(key); i++ {
		h = h*33 ^ uint32(key[i])
	}
	return fmt.Sprintf("ag-%s%08x", prefix, h)
}

func activeClients(router string) ([]string, error) {
	var status struct {
		Running []struct {
			Name string `json:"name"`
		} `json:"running"`
	}
	raw, err := exec.Command(engine, "--json", "show").Output()
	if err != nil || json.Unmarshal(raw, &status) != nil || status.Running == nil {
		return nil, networkUnknown
	}
	clients := []string{}
	for _, row := range status.Running {
		if row.Name == router {
			continue
		}
		dir := containers + "/" + row.Name
		if !nameRE.MatchString(row.Name) || !privateDir(dir) {
			return nil, networkUnknown
		}
		data, e := read(dir + "/container.config")
		if e != nil {
			return nil, networkUnknown
		}
		f, e := configFields(data)
		if e != nil || f["name"] != row.Name {
			return nil, networkUnknown
		}
		if f["net_mode"] == "gateway" && f["gateway_container"] == router {
			if !validLink(f) {
				return nil, networkUnknown
			}
			clients = append(clients, row.Name)
		}
	}
	return clients, nil
}

func checkStop(router string) error {
	if os.Geteuid() != 0 || !routerConfig(router) {
		return gatewayInvalid
	}
	peers, err := activeClients(router)
	if err != nil {
		return err
	}
	if len(peers) > 0 {
		return routerInUse
	}
	return nil
}

func checkLAN(router string, clients, members []string) error {
	wanted := map[string]bool{cable("g", router+":lan"): true}
	for _, client := range clients {
		wanted[cable("c", client)] = true
	}
	// An existing bridge belongs to this router only if its own
	// gateway-side veth is already there. Never adopt an empty bridge.
	for _, member := range members {
		if !wanted[member] {
			return gatewayInvalid
		}
		delete(wanted, member)
	}
	if wanted[cable("g", router+":lan")] {
		return gatewayInvalid
	}
	return nil
}

// Called with both directory locks held. A stopped router must not cause
// an implicit start, a fallback to NAT or an indefinite wait for DHCP.
func checkGatewayStart(router string) error {
	if !routerConfig(router) {
		return gatewayInvalid
	}
	arg := "--name=" + router
	raw, e := exec.Command(engine, arg, "pid").Output()
	pid, err := strconv.Atoi(strings.TrimSpace(string(raw)))
	if e != nil || err != nil || pid < 2 {
		return routerOffline
	}
	comm, e := os.ReadFile(fmt.Sprintf("/proc/%d/comm", pid))
	if e != nil || strings.TrimSpace(string(comm)) != "procd" {
		return routerOffline
	}
	link := "/sys/class/net/" + lanBridge(router)
	if _, e = os.Lstat(link); os.IsNotExist(e) {
		return nil
	}
	entries, e := os.ReadDir(link + "/brif")
	if e != nil {
		return gatewayInvalid
	}
	peers, e := activeClients(router)
	if e != nil {
		return e
	}
	var members []string
	for _, entry := range entries {
		members = append(members, entry.Name())
	}
	return checkLAN(router, peers, members)
}

// Droidspaces 7.6 tears down a router's veth and bridge by scanning its
// clients' saved configs at stop. Keep at least one such config until the
// segment has gone away. The caller holds Containers/ across the rename.
func (g *guest) checkDeparture(next options) error {
	old := g.state.Settings.Gateway
	if old == "" || next.Gateway == old {
		return nil
	}
	if _, err := os.Lstat("/sys/class/net/" + lanBridge(old)); os.IsNotExist(err) {
		return nil
	} else if err != nil {
		return networkUnknown
	}
	entries, err := os.ReadDir(containers)
	if err != nil {
		return networkUnknown
	}
	for _, entry := range entries {
		if entry.Name() == g.Name || !nameRE.MatchString(entry.Name()) || !entry.IsDir() {
			continue
		}
		dir := containers + "/" + entry.Name()
		if !privateDir(dir) {
			continue
		}
		raw, e := read(dir + "/container.config")
		if e != nil {
			continue
		}
		f, e := configFields(raw)
		if e == nil && f["name"] == entry.Name() && f["net_mode"] == "gateway" &&
			f["gateway_container"] == old && validLink(f) {
			return nil
		}
	}
	return gatewayPinned
}
