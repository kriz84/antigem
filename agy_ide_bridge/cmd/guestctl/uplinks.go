package main

import (
	"encoding/json"
	"errors"
	"os"
	"os/exec"
	"regexp"
	"slices"
	"strings"
)

// ds_parse_iface_csv uses IFNAMSIZ including the terminator. Accept only the
// portable single-byte name characters and the two globs used by uplink.c.
const maxUplinks = 32

var uplinkName = regexp.MustCompile(`^[a-zA-Z0-9._?*-]{1,15}$`)

func validUplinks(names []string) bool {
	if len(names) > maxUplinks {
		return false
	}
	for i, name := range names {
		if !uplinkName.MatchString(name) || name == "." || name == ".." ||
			slices.Contains(names[:i], name) {
			return false
		}
	}
	return true
}

func parseUplinks(raw string) ([]string, error) {
	if raw == "" {
		return []string{}, nil
	}
	names := strings.Split(raw, ",")
	if !validUplinks(names) {
		return nil, unsupported
	}
	return names, nil
}

type defaultRoute struct {
	Name string `json:"name"`
	IPv4 bool   `json:"ipv4"`
	IPv6 bool   `json:"ipv6"`
}

// Only return interface names and address families, never addresses, table
// numbers or other routing metadata. A default route isn't a connectivity test.
func defaultRoutes(v4, v6 string) []defaultRoute {
	result := []defaultRoute{}
	byName := map[string]int{}
	for family, raw := range []string{v4, v6} {
		for _, line := range strings.Split(raw, "\n") {
			fields := strings.Fields(line)
			if len(fields) < 3 || fields[0] != "default" || slices.Contains(fields, "linkdown") {
				continue
			}
			i := slices.Index(fields, "dev")
			if i < 1 || i+1 >= len(fields) {
				continue
			}
			name := fields[i+1]
			if !uplinkName.MatchString(name) || strings.ContainsAny(name, "*?") ||
				name == "." || name == ".." || name == "lo" || strings.HasPrefix(name, "dummy") ||
				strings.HasPrefix(name, "ds-") || strings.HasPrefix(name, "ag-") {
				continue
			}
			n, ok := byName[name]
			if !ok {
				n = len(result)
				byName[name] = n
				result = append(result, defaultRoute{Name: name})
			}
			if family == 0 {
				result[n].IPv4 = true
			} else {
				result[n].IPv6 = true
			}
		}
	}
	slices.SortFunc(result, func(a, b defaultRoute) int { return strings.Compare(a.Name, b.Name) })
	return result
}

// Run only when the user requests the picker or refresh. No arguments from
// the guest, no namespace switch and no route changes.
func listUplinks() error {
	if os.Geteuid() != 0 {
		return invalid
	}
	routes := func(family string) (string, error) {
		data, err := exec.Command("/system/bin/ip", family, "route", "show", "table", "all").Output()
		if err != nil {
			return "", err
		}
		return string(data), nil
	}
	v4, err4 := routes("-4")
	v6, err6 := routes("-6")
	if err4 != nil && err6 != nil {
		return networkUnknown
	}
	return json.NewEncoder(os.Stdout).Encode(struct {
		Routes  []defaultRoute `json:"routes"`
		Partial bool           `json:"partial"`
	}{defaultRoutes(v4, v6), err4 != nil || err6 != nil})
}

// Android policy routing uses a single source prefix for all AntiGem NAT
// guests. Two monitors choosing different tables would fight over that rule.
// Check live guests inside the launcher's Containers lock, not when saving
// the draft. Stopped guests can keep independent preferences.
var uplinkConflict = errors.New("uplinkConflict")

func checkUplinkPeers(pins []string, status []byte, readPeer func(string) (string, error)) error {
	var inventory struct {
		Running []struct {
			Name string `json:"name"`
		} `json:"running"`
	}
	if json.Unmarshal(status, &inventory) != nil || inventory.Running == nil {
		return networkUnknown
	}
	for _, peer := range inventory.Running {
		if !nameRE.MatchString(peer.Name) {
			return networkUnknown
		}
		raw, err := readPeer(peer.Name)
		if err != nil {
			return networkUnknown
		}
		fields, err := configFields(raw)
		if err != nil || fields["name"] != peer.Name || fields["net_mode"] == "" {
			return networkUnknown
		}
		if fields["net_mode"] != "nat" {
			continue
		}
		other, err := parseUplinks(fields["upstream_interfaces"])
		if err != nil {
			return networkUnknown
		}
		if !slices.Equal(pins, other) {
			return uplinkConflict
		}
	}
	return nil
}

func checkRunningUplinks(pins []string) error {
	out, err := exec.Command(engine, "--json", "show").Output()
	if err != nil {
		return networkUnknown
	}
	return checkUplinkPeers(pins, out, func(name string) (string, error) {
		dir := base + "/Containers/" + name
		if !privateDir(dir) {
			return "", invalid
		}
		return read(dir + "/container.config")
	})
}
