package main

import (
	"encoding/json"
	"slices"
	"strings"
	"testing"
)

func TestCPULists(t *testing.T) {
	for raw, want := range map[string]string{"": "", "0": "0", "0,1,2,4,7": "0-2,4,7", "2-4,9-10": "2-4,9-10", "1023": "1023"} {
		ids, e := cpuList(raw)
		if e != nil || ids == nil || cpuText(ids) != want {
			t.Fatal(raw, ids, e)
		}
	}
	for _, raw := range []string{"-1", "1-0", "0-2,2", "3,2", "1,", ",1", "2;3", "2\n4", "0-1024", "0-9223372036854775807", "03", "1,1", "1--3", "a"} {
		if _, e := cpuList(raw); e == nil {
			t.Fatal("unsafe or malformed list", raw)
		}
	}
}

func resourceGuest(t *testing.T) guest {
	t.Helper()
	g, m := sample()
	if err := g.parse(m); err != nil {
		t.Fatal(err)
	}
	g.state.HasMemory = true
	g.state.Resources = resourceCaps{Online: []cpuCore{{ID: 0}, {ID: 2}, {ID: 3}, {ID: 5}}, Pinning: true, Swap: true, Quota: true, Pids: true}
	g.Settings = options{Hostname: "lab", Network: "nat", MemoryMiB: 512,
		Limits: resourceLimits{Cores: []int{0, 2, 3}, AllowSwap: true, HalfCores: 3, Tasks: 1024}}
	return g
}

func TestResourceRoundTripAndClear(t *testing.T) {
	g := resourceGuest(t)
	raw, err := g.render()
	if err != nil {
		t.Fatal(err)
	}
	for _, item := range []string{"cpuset_cpus=0,2-3", "allow_swap=1", "cpu_quota=150000", "cpu_period=100000", "pids_limit=1024", "memory_limit=536870912"} {
		if strings.Count(raw, item+"\n") != 1 {
			t.Fatal(item, raw)
		}
	}
	h, m := sample()
	h.raw = raw
	if err = h.parse(m); err != nil || h.state.Resources.Custom {
		t.Fatal(h.state, err)
	}
	if !slices.Equal(h.state.Settings.Limits.Cores, g.Settings.Limits.Cores) || !h.state.Settings.Limits.AllowSwap ||
		h.state.Settings.Limits.HalfCores != 3 || h.state.Settings.Limits.Tasks != 1024 {
		t.Fatal(h.state.Settings)
	}
	h.Settings = h.state.Settings
	h.Settings.Hostname = "newhost"
	next, err := h.render()
	if err != nil || !strings.Contains(next, "cpuset_cpus=0,2-3\n") {
		t.Fatal("offline setting lost", next, err)
	}
	h.Settings.Limits = resourceLimits{}
	h.Settings.MemoryMiB = 0
	next, err = h.render()
	if err != nil || strings.Contains(next, "cpuset_cpus=") || strings.Contains(next, "cpu_quota=") ||
		strings.Contains(next, "memory_limit=") || strings.Contains(next, "allow_swap=") || strings.Contains(next, "pids_limit=") || strings.Contains(next, "cpu_period=") {
		t.Fatal(next, err)
	}
}

func TestResourceGuards(t *testing.T) {
	for i, patch := range []func(*guest){
		func(g *guest) { g.Settings.MemoryMiB = 0 }, func(g *guest) { g.state.Resources.Swap = false },
		func(g *guest) { g.state.Resources.Pinning = false }, func(g *guest) { g.Settings.Limits.Cores = []int{2, 1} },
		func(g *guest) { g.Settings.Limits.Cores = []int{1} }, func(g *guest) { g.Settings.Limits.Cores = []int{2, 2} },
		func(g *guest) { g.state.Resources.Pids = false }, func(g *guest) { g.Settings.Limits.Tasks = 15 },
		func(g *guest) { g.Settings.Limits.Tasks = 4194305 }, func(g *guest) { g.state.Resources.Quota = false },
		func(g *guest) { g.Settings.Limits.HalfCores = 9 }, func(g *guest) { g.Settings.Limits.HalfCores = -1 },
		func(g *guest) {
			g.Settings.Limits.Cores = nil
			for n := 0; n < 150; n += 2 {
				g.state.Resources.Online = append(g.state.Resources.Online, cpuCore{ID: n})
				g.Settings.Limits.Cores = append(g.Settings.Limits.Cores, n)
			}
		},
	} {
		g := resourceGuest(t)
		patch(&g)
		if _, e := g.render(); e == nil {
			t.Fatal("accepted", i)
		}
	}
}

func TestCustomResourcesSurviveUnrelatedSave(t *testing.T) {
	for _, field := range []string{"cpu_quota=25000", "cpu_period=50000", "cpuset_cpus=0-2048", "allow_swap=yes", "pids_limit=4"} {
		g, m := sample()
		g.raw += field + "\n"
		if e := g.parse(m); e != nil || !g.state.Resources.Custom {
			t.Fatal(field, e)
		}
		g.Settings = options{Hostname: "renamed", Network: "nat"}
		out, e := g.render()
		if e != nil || !strings.Contains(out, field+"\n") {
			t.Fatal(field, out, e)
		}
		g.Settings.Limits.Cores = []int{2}
		if _, e = g.render(); e == nil {
			t.Fatal("custom limit overwritten", field)
		}
	}
}

func TestResourceTypeChange(t *testing.T) {
	g, m := sample()
	g.raw = strings.Replace(g.raw, "future_option=opaque_123", "cpuset_cpus=0-2,5\nallow_swap=1\nmemory_limit=1073741824\ncpu_period=100000\ncpu_quota=50000\npids_limit=100", 1)
	if e := g.parse(m); e != nil {
		t.Fatal(e)
	}
	caps := map[string]json.RawMessage{}
	for _, k := range []string{"requirements_met", "loop", "ext4", "user_ns", "idmapped_binds", "seccomp", "cgroup2", "mnt_ns"} {
		caps[k] = json.RawMessage("1")
	}
	if !g.canConvert(caps) {
		t.Fatal("approved limits prevented conversion")
	}
	raw, share := g.convertedSettings()
	h, _ := sample()
	h.raw = raw
	if err := h.parse(share); err != nil || h.state.Isolated || h.state.Resources.Custom {
		t.Fatal(err)
	}
	revert, _ := h.convertedSettings()
	if revert != g.raw {
		t.Fatal(revert)
	}
}
