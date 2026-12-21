package main

import (
	"fmt"
	"net/netip"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
)

type options struct {
	Gateway     string         `json:"gateway,omitempty"`
	Upstreams   []string       `json:"upstreams,omitempty"`
	Mounts      []folderMount  `json:"mounts,omitempty"`
	Limits      resourceLimits `json:"limits"`
	Network     string         `json:"network"`
	NatIP       string         `json:"natIp"`
	Forwards    []forward      `json:"forwards"`
	DisableIPv6 bool           `json:"disableIpv6"`
	Hostname    string         `json:"hostname"`
	DNS         string         `json:"dns"`
	MemoryMiB   int64          `json:"memoryMiB"`
	Shares      []string       `json:"shares"`
}

const mib = 1024 * 1024

var hostname = regexp.MustCompile("^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$")
var folders = []string{"sdcard", "Download", "Documents", "DCIM", "Pictures", "Music", "Movies"}

// Only canonical, existing Android folders. Never accept a bind string from UI.
func bind(folder string) string {
	if folder == "sdcard" {
		return android + ":/sdcard:ro"
	}
	return android + "/" + folder + ":/mnt/" + folder + ":ro"
}

func available(folder string) bool {
	path := strings.SplitN(bind(folder), ":", 2)[0]
	return canonicalDir(path)
}

func (g *guest) parse(share string) error {
	return g.parseAt(share, g.dir)
}

func (g *guest) parseAt(share, root string) error {
	g.state.Router = g.Profile == routerProfile
	isolated := "1"
	if g.state.Router {
		if share != "router\n" {
			return invalid
		}
	} else {
		p := strings.Split(strings.TrimSuffix(share, "\n"), "\n")
		if len(p) != 3 || !strings.HasPrefix(p[0], "/data/") || filepath.Clean(p[0]) != p[0] ||
			!strings.HasSuffix(p[0], "/projects") || strings.ContainsAny(p[0], ":, \t") || (p[2] != "0" && p[2] != "1") {
			return invalid
		}
		uid, err := strconv.Atoi(p[1])
		if err != nil || uid <= 0 || strconv.Itoa(uid) != p[1] {
			return invalid
		}
		g.owner, g.source = uid, p[0]
		isolated = p[2]
	}
	fields, err := configFields(g.raw)
	if err != nil {
		return err
	}
	if fields["name"] != g.Name || fields["unprivileged"] != isolated ||
		!validLink(fields) ||
		(fields["disable_ipv6"] != "" && fields["disable_ipv6"] != "0" && fields["disable_ipv6"] != "1") ||
		fields["enable_android_storage"] != "0" || fields["run_at_boot"] != "0" {
		return unsupported
	}
	switch fields["rootfs_path"] {
	case g.dir + "/rootfs.img":
		g.state.Image = 1
	case g.dir + "/rootfs":
		if fi, e := os.Lstat(root + "/rootfs"); e != nil || !fi.IsDir() {
			return invalid
		}
	default:
		return invalid
	}
	g.state.Isolated = isolated == "1"
	o := options{Hostname: fields["hostname"], DNS: fields["dns_servers"], Shares: []string{}}
	o.Network, o.DisableIPv6 = fields["net_mode"], fields["disable_ipv6"] == "1"
	o.Gateway = fields["gateway_container"]
	o.NatIP = fields["static_nat_ip"]
	o.Forwards, err = parseForwards(fields["port_forwards"])
	upstreams, uplinkErr := parseUplinks(fields["upstream_interfaces"])
	o.Upstreams = upstreams
	g.customNAT = err != nil || uplinkErr != nil || !validIP(o.NatIP) ||
		o.Network != "nat" && (o.NatIP != "" || len(o.Forwards) > 0 || len(o.Upstreams) > 0)
	if g.customNAT {
		o.NatIP, o.Forwards, o.Upstreams = "", []forward{}, nil
	}
	if v := fields["memory_limit"]; v != "" {
		n, e := strconv.ParseInt(v, 10, 64)
		if e != nil || n < 0 || n%mib != 0 {
			return unsupported
		}
		o.MemoryMiB = n / mib
	}
	o.Limits, err = parseLimits(fields)
	if err != nil {
		g.state.Resources.Custom = true
		o.Limits = resourceLimits{Cores: []int{}}
	}
	if o.MemoryMiB == 0 {
		o.Limits.AllowSwap = false
	}
	if !o.validRole(g.Name, g.Profile) {
		return unsupported
	}
	if g.state.Router {
		if g.customNAT || fields["bind_mounts"] != "" || fields["enable_hw_access"] != "0" ||
			fields["selinux_permissive"] != "0" || fields["privileged"] != "" || fields["custom_init"] != "" {
			return unsupported
		}
		g.state.Settings = o
		g.fields = fields
		return nil
	}
	login, _, _ := strings.Cut(g.Profile, "-")
	required := g.source + ":/home/" + login + "/projects"
	suffix := ""
	if g.state.Isolated {
		suffix = ":owner=1000"
	}
	for _, entry := range strings.Split(fields["bind_mounts"], ",") {
		if entry == required+suffix || entry == required+":rw"+suffix {
			if g.project != "" {
				return invalid
			}
			g.project = entry
			continue
		}
		found := false
		for _, folder := range folders {
			if entry == bind(folder) {
				o.Shares = append(o.Shares, folder)
				found = true
				break
			}
		}
		if !found {
			m, err := parseMount(entry, g.state.Isolated)
			if err != nil {
				return err
			}
			o.Mounts = append(o.Mounts, m)
		}
	}
	if g.project == "" {
		return invalid
	}
	if !o.validMounts(g.state.Isolated) {
		return mountError
	}
	g.state.Settings = o
	g.fields = fields
	return nil
}

func (g *guest) render() (string, error) {
	o := g.Settings
	if !o.validRole(g.Name, g.Profile) || o.Network == "gateway" && g.natChanged() && !g.state.HasBridge {
		return "", invalid
	}
	if err := g.checkLimits(); err != nil {
		return "", err
	}
	if err := g.validateNAT(); err != nil {
		return "", err
	}
	if o.Network == "nat" && !o.DisableIPv6 && !g.state.HasIPv6 &&
		(g.state.Settings.DisableIPv6 || g.state.Settings.Network != "nat") {
		return "", unsupported
	}
	if !hostname.MatchString(o.Hostname) {
		return "", invalid
	}
	if o.MemoryMiB != g.state.Settings.MemoryMiB && o.MemoryMiB != 0 && (!g.state.HasMemory || o.MemoryMiB < 256 || o.MemoryMiB > 65536) {
		return "", invalid
	}
	if o.DNS != "" {
		servers := strings.Split(o.DNS, ",")
		if len(servers) > 3 {
			return "", invalid
		}
		for _, s := range servers {
			ip, err := netip.ParseAddr(s)
			if err != nil || !ip.Is4() || ip.IsUnspecified() || ip.IsMulticast() {
				return "", invalid
			}
		}
	}
	mounts := []string{g.project}
	seen := map[string]bool{}
	for _, folder := range o.Shares {
		if seen[folder] {
			return "", invalid
		}
		found := false
		for _, f := range folders {
			if f == folder {
				found = true
			}
		}
		if !found || !available(folder) {
			return "", invalid
		}
		seen[folder] = true
		mounts = append(mounts, bind(folder))
	}
	if seen["sdcard"] && len(o.Shares) > 1 {
		return "", invalid
	}
	if err := g.validateMounts(); err != nil {
		return "", err
	}
	for _, m := range o.Mounts {
		mounts = append(mounts, m.spec())
	}
	// Reproduce unrelated fields byte-for-byte, including comments and unknown keys.
	updateLimits := g.limitsChanged() || !g.state.Resources.Custom && g.Settings.MemoryMiB != g.state.Settings.MemoryMiB
	var b strings.Builder
	for _, line := range strings.Split(strings.TrimSuffix(g.raw, "\n"), "\n") {
		k, _, _ := strings.Cut(line, "=")
		switch k {
		case "gateway_container", "gateway_net", "gateway_lan_ifname", "gateway_bridge", "hostname", "dns_servers", "memory_limit", "bind_mounts", "net_mode", "disable_ipv6":
			continue
		case "cpuset_cpus", "allow_swap", "cpu_quota", "cpu_period", "pids_limit":
			if updateLimits {
				continue
			}
		case "static_nat_ip", "port_forwards", "upstream_interfaces":
			if !g.customNAT {
				continue
			}
		}
		fmt.Fprintln(&b, line)
	}
	fmt.Fprintln(&b, "hostname="+o.Hostname)
	fmt.Fprintln(&b, "net_mode="+o.Network)
	if o.Network == "gateway" {
		fmt.Fprintln(&b, "gateway_container="+o.Gateway)
		fmt.Fprintln(&b, "gateway_net=lan")
		fmt.Fprintln(&b, "gateway_lan_ifname=eth1")
		fmt.Fprintln(&b, "gateway_bridge="+lanBridge(o.Gateway))
	}
	if !g.customNAT && o.Network == "nat" {
		if len(o.Upstreams) > 0 {
			fmt.Fprintln(&b, "upstream_interfaces="+strings.Join(o.Upstreams, ","))
		}
		if o.NatIP != "" {
			fmt.Fprintln(&b, "static_nat_ip="+o.NatIP)
		}
		if len(o.Forwards) > 0 {
			rows := make([]string, len(o.Forwards))
			for i, rule := range o.Forwards {
				rows[i] = rule.String()
			}
			fmt.Fprintln(&b, "port_forwards="+strings.Join(rows, ","))
		}
	}
	if o.DisableIPv6 {
		fmt.Fprintln(&b, "disable_ipv6=1")
	} else {
		fmt.Fprintln(&b, "disable_ipv6=0")
	}
	if o.DNS != "" {
		fmt.Fprintln(&b, "dns_servers="+o.DNS)
	}
	if o.MemoryMiB != 0 {
		fmt.Fprintf(&b, "memory_limit=%d\n", o.MemoryMiB*mib)
	}
	if updateLimits {
		o.Limits.write(&b)
	}
	if g.state.Router {
		return b.String(), nil
	}
	line := "bind_mounts=" + strings.Join(mounts, ",")
	if len(line) > 2000 {
		return "", mountError
	}
	fmt.Fprintln(&b, line)
	return b.String(), nil
}

func (g *guest) save() error {
	content, err := g.render()
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(g.dir, ".config-")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	defer tmp.Close()
	if _, err = tmp.WriteString(content); err != nil {
		return err
	}
	if err = tmp.Sync(); err != nil {
		return err
	}
	if err = g.unchanged(); err != nil {
		return err
	}
	if g.natChanged() {
		if err = g.checkDeparture(g.Settings); err != nil {
			return err
		}
		if err = g.Settings.checkRouter(); err != nil {
			return err
		}
	}
	if g.Settings.Network == "nat" && g.natChanged() {
		if err = checkReservations(g.Name, g.Settings.NatIP, g.Settings.Forwards); err != nil {
			return err
		}
	}
	return os.Rename(tmp.Name(), g.dir+"/container.config")
}
