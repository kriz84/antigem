package main

import (
	"bufio"
	"errors"
	"fmt"
	"io"
	"net/netip"
	"os"
	"slices"
	"strconv"
	"strings"
)

var (
	addressTaken   = errors.New("address")
	portTaken      = errors.New("port")
	networkUnknown = errors.New("network")
)

type forward struct {
	Host     int    `json:"host"`
	Guest    int    `json:"guest"`
	Protocol string `json:"protocol"`
}

func (r forward) String() string {
	return fmt.Sprintf("%d:%d/%s", r.Host, r.Guest, r.Protocol)
}

// Match the AntiGem build of src/net/static_ip.c, including the reserved rows.
func validIP(value string) bool {
	if value == "" {
		return true
	}
	ip, err := netip.ParseAddr(value)
	if err != nil || !ip.Is4() {
		return false
	}
	b := ip.As4()
	return b[0] == 172 && b[1] == 29 && b[2] >= 1 && b[2] <= 254 && b[3] >= 1 && b[3] <= 254
}

// The engine drops overlapping mappings, even on the guest side. Reject
// the whole change instead of presenting a rule it would silently ignore.
func validForwards(rules []forward) bool {
	if len(rules) > 32 {
		return false
	}
	for i, r := range rules {
		if (r.Protocol != "tcp" && r.Protocol != "udp") || r.Host < 1 || r.Host > 65535 || r.Guest < 1 || r.Guest > 65535 {
			return false
		}
		for _, other := range rules[:i] {
			if other.Protocol == r.Protocol && (other.Host == r.Host || other.Guest == r.Guest) {
				return false
			}
		}
	}
	return true
}

func parseForwards(raw string) ([]forward, error) {
	rules := []forward{}
	if raw == "" {
		return rules, nil
	}
	for _, token := range strings.Split(raw, ",") {
		ports, protocol, ok := strings.Cut(token, "/")
		if !ok {
			protocol = "tcp"
		}
		host, guest, ok := strings.Cut(ports, ":")
		if !ok {
			guest = host
		}
		h, e1 := strconv.Atoi(host)
		g, e2 := strconv.Atoi(guest)
		if e1 != nil || e2 != nil || host != strconv.Itoa(h) || guest != strconv.Itoa(g) {
			return nil, unsupported
		}
		rules = append(rules, forward{h, g, protocol})
	}
	if !validForwards(rules) {
		return nil, unsupported
	}
	return rules, nil
}

func (g *guest) natChanged() bool {
	old, next := g.state.Settings, g.Settings
	return next.Network != old.Network || next.NatIP != old.NatIP ||
		!slices.Equal(next.Upstreams, old.Upstreams) || !slices.Equal(next.Forwards, old.Forwards)
}

func (g *guest) validateNAT() error {
	old, next := g.state.Settings, g.Settings
	if !g.natChanged() {
		return nil
	}
	if g.customNAT || !g.state.CanNetwork {
		return unsupported
	}
	if !validIP(next.NatIP) || !validForwards(next.Forwards) || !validUplinks(next.Upstreams) ||
		(len(old.Upstreams) > 0 && next.Upstreams == nil) ||
		(len(old.Forwards) > 0 && next.Forwards == nil) {
		return invalid
	}
	if next.Network == "none" && (len(old.Upstreams) > 0 || len(next.Upstreams) > 0 ||
		len(old.Forwards) > 0 || len(next.Forwards) > 0 || next.NatIP != "" && next.NatIP != old.NatIP) {
		return invalid
	}
	for _, r := range next.Forwards {
		if !slices.Contains(old.Forwards, r) && g.Confirm != g.Name {
			return invalid
		}
	}
	return nil
}

func configFields(raw string) (map[string]string, error) {
	fields := map[string]string{}
	for _, line := range strings.Split(raw, "\n") {
		if len(line) > 2000 {
			return nil, invalid
		}
		if strings.TrimSpace(line) == "" || strings.HasPrefix(line, "#") {
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if _, dup := fields[k]; dup || !ok || k == "" || strings.TrimSpace(k) != k {
			return nil, invalid
		}
		fields[k] = v
	}
	return fields, nil
}

func checkPeer(fields map[string]string, ip string, rules []forward) error {
	if fields["net_mode"] != "nat" {
		return nil
	}
	if ip != "" && fields["static_nat_ip"] == ip {
		return addressTaken
	}
	if len(rules) == 0 {
		return nil
	}
	others, err := parseForwards(fields["port_forwards"])
	if err != nil {
		return networkUnknown
	}
	for _, a := range rules {
		for _, b := range others {
			if a.Host == b.Host && a.Protocol == b.Protocol {
				return portTaken
			}
		}
	}
	return nil
}

func checkSockets(reader io.Reader, protocol string, rules []forward) error {
	rows := bufio.NewScanner(reader)
	if !rows.Scan() || !strings.Contains(rows.Text(), "local_address") {
		return networkUnknown
	}
	for rows.Scan() {
		fields := strings.Fields(rows.Text())
		if len(fields) < 4 {
			return networkUnknown
		}
		if protocol == "tcp" && fields[3] != "0A" {
			continue
		}
		_, raw, ok := strings.Cut(fields[1], ":")
		port, e := strconv.ParseUint(raw, 16, 16)
		if !ok || e != nil {
			return networkUnknown
		}
		for _, r := range rules {
			if r.Protocol == protocol && r.Host == int(port) {
				return portTaken
			}
		}
	}
	if rows.Err() != nil {
		return networkUnknown
	}
	return nil
}

// The caller holds Containers/ across this check and the commit or start.
// Other apps can still bind after the check. Never claim to reserve a socket.
func checkReservations(name, ip string, rules []forward) error {
	if ip == "" && len(rules) == 0 {
		return nil
	}
	const root = base + "/Containers"
	entries, err := os.ReadDir(root)
	if err != nil {
		return networkUnknown
	}
	for _, entry := range entries {
		if entry.Name() == name || strings.HasPrefix(entry.Name(), ".") {
			continue
		}
		dir := root + "/" + entry.Name()
		if !privateDir(dir) {
			return networkUnknown
		}
		raw, e := read(dir + "/container.config")
		if e != nil {
			return networkUnknown
		}
		fields, e := configFields(raw)
		if e != nil {
			return networkUnknown
		}
		if e = checkPeer(fields, ip, rules); e != nil {
			return e
		}
	}
	for _, proto := range []string{"tcp", "udp"} {
		if !slices.ContainsFunc(rules, func(r forward) bool { return r.Protocol == proto }) {
			continue
		}
		for _, suffix := range []string{"", "6"} {
			file, e := os.Open("/proc/net/" + proto + suffix)
			if suffix == "6" && os.IsNotExist(e) {
				continue
			}
			if e != nil {
				return networkUnknown
			}
			e = checkSockets(file, proto, rules)
			file.Close()
			if e != nil {
				return e
			}
		}
	}
	return nil
}

// Read the persisted settings again inside the launcher's locks. No addresses,
// ports or host paths are taken from the command line.
func preflight(name string) error {
	if os.Geteuid() != 0 || !nameRE.MatchString(name) {
		return invalid
	}
	dir := base + "/Containers/" + name
	for _, p := range []string{"/data/local/antigem", base, base + "/Containers", dir} {
		if !privateDir(p) {
			return invalid
		}
	}
	raw, err := read(dir + "/container.config")
	if err != nil {
		return err
	}
	fields, err := configFields(raw)
	if err != nil || fields["name"] != name {
		return invalid
	}
	if err := checkStartMounts(name, dir, raw); err != nil {
		return err
	}
	if fields["net_mode"] != "nat" {
		return nil
	}
	rules, err := parseForwards(fields["port_forwards"])
	pins, uplinkErr := parseUplinks(fields["upstream_interfaces"])
	if err != nil || uplinkErr != nil || !validIP(fields["static_nat_ip"]) {
		return networkUnknown
	}
	if err := checkRunningUplinks(pins); err != nil {
		return err
	}
	return checkReservations(name, fields["static_nat_ip"], rules)
}
