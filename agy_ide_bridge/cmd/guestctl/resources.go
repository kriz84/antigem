package main

import (
	"fmt"
	"os"
	"slices"
	"strconv"
	"strings"
)

// The bundled engine uses DS_CPUSET_LEN=128 (including the trailing NUL)
// and a 100 ms period for the CPU bandwidth quota. The UI uses half cores.
const (
	maxCPU   = 1023
	periodUS = 100000
	minTasks = 16
	maxTasks = 4194304
)

type cpuCore struct {
	ID     int `json:"id"`
	MaxMHz int `json:"maxMHz"`
}

type resourceCaps struct {
	Online  []cpuCore `json:"online"`
	Pinning bool      `json:"pinning"`
	Swap    bool      `json:"swap"`
	Quota   bool      `json:"quota"`
	Pids    bool      `json:"pids"`
	Custom  bool      `json:"custom"`
}

type resourceLimits struct {
	Cores     []int `json:"cores"`
	AllowSwap bool  `json:"allowSwap"`
	HalfCores int   `json:"halfCores"`
	Tasks     int   `json:"tasks"`
}

// Parse Linux list format. Bound ranges before expansion, including host sysfs reads.
func cpuList(text string) ([]int, error) {
	ids := []int{}
	if text == "" {
		return ids, nil
	}
	for _, group := range strings.Split(text, ",") {
		low, high, span := strings.Cut(group, "-")
		if !span {
			high = low
		}
		first, e1 := strconv.Atoi(low)
		last, e2 := strconv.Atoi(high)
		if e1 != nil || e2 != nil || first < 0 || first > last || last > maxCPU ||
			strconv.Itoa(first) != low || strconv.Itoa(last) != high ||
			len(ids) != 0 && first <= ids[len(ids)-1] {
			return nil, invalid
		}
		for i := first; i <= last; i++ {
			ids = append(ids, i)
		}
	}
	return ids, nil
}

func onlineCores() []cpuCore {
	const root = "/sys/devices/system/cpu/"
	result := []cpuCore{}
	data, err := os.ReadFile(root + "online")
	if err != nil {
		return result
	}
	ids, err := cpuList(strings.TrimSpace(string(data)))
	if err != nil {
		return result
	}
	for _, id := range ids {
		freq, _ := os.ReadFile(root + "cpu" + strconv.Itoa(id) + "/cpufreq/cpuinfo_max_freq")
		khz, err := strconv.Atoi(strings.TrimSpace(string(freq)))
		core := cpuCore{ID: id}
		if err == nil && khz > 0 && khz < 100_000_000 {
			core.MaxMHz = khz / 1000
		}
		result = append(result, core)
	}
	return result
}

func cpuText(ids []int) string {
	var b strings.Builder
	for i := 0; i < len(ids); i++ {
		if i > 0 {
			b.WriteByte(',')
		}
		start := ids[i]
		for i+1 < len(ids) && ids[i+1] == ids[i]+1 {
			i++
		}
		b.WriteString(strconv.Itoa(start))
		if ids[i] != start {
			fmt.Fprintf(&b, "-%d", ids[i])
		}
	}
	return b.String()
}

func parseLimits(fields map[string]string) (resourceLimits, error) {
	cores, err := cpuList(fields["cpuset_cpus"])
	if err != nil || len(fields["cpuset_cpus"]) >= 128 {
		return resourceLimits{}, unsupported
	}
	swap := fields["allow_swap"]
	if swap != "" && swap != "0" && swap != "1" {
		return resourceLimits{}, unsupported
	}
	l := resourceLimits{Cores: cores, AllowSwap: swap == "1"}
	if v := fields["cpu_period"]; v != "" && v != strconv.Itoa(periodUS) {
		return resourceLimits{}, unsupported
	}
	if v := fields["cpu_quota"]; v != "" {
		n, e := strconv.Atoi(v)
		if e != nil || n < periodUS/2 || n > (maxCPU+1)*periodUS || n%(periodUS/2) != 0 {
			return resourceLimits{}, unsupported
		}
		l.HalfCores = n / (periodUS / 2)
	}
	if v := fields["pids_limit"]; v != "" {
		n, e := strconv.Atoi(v)
		if e != nil || n < minTasks || n > maxTasks {
			return resourceLimits{}, unsupported
		}
		l.Tasks = n
	}
	return l, nil
}

func (g *guest) limitsChanged() bool {
	old, next := g.state.Settings.Limits, g.Settings.Limits
	return old.AllowSwap != next.AllowSwap || old.HalfCores != next.HalfCores ||
		old.Tasks != next.Tasks || !slices.Equal(old.Cores, next.Cores)
}

// Keep already configured values when editing unrelated fields, even if a
// previously online CPU is now offline. Clearing a stale limit is always safe.
func (g *guest) checkLimits() error {
	caps := g.state.Resources
	old, next := g.state.Settings.Limits, g.Settings.Limits
	if caps.Custom {
		if g.limitsChanged() || g.state.Settings.MemoryMiB != g.Settings.MemoryMiB {
			return unsupported
		}
		return nil
	}
	if next.AllowSwap && (g.Settings.MemoryMiB == 0 || !old.AllowSwap && !caps.Swap) {
		return invalid
	}
	if next.Tasks != old.Tasks && next.Tasks != 0 && (!caps.Pids || next.Tasks < minTasks || next.Tasks > maxTasks) {
		return invalid
	}
	if next.HalfCores != old.HalfCores && next.HalfCores != 0 &&
		(!caps.Quota || next.HalfCores < 1 || next.HalfCores > 2*len(caps.Online)) {
		return invalid
	}
	if !slices.Equal(next.Cores, old.Cores) && len(next.Cores) > 0 {
		if !caps.Pinning || len(next.Cores) > len(caps.Online) || len(cpuText(next.Cores)) >= 128 {
			return invalid
		}
		for i, id := range next.Cores {
			if i > 0 && id <= next.Cores[i-1] || !slices.ContainsFunc(caps.Online, func(c cpuCore) bool { return c.ID == id }) {
				return invalid
			}
		}
	}
	return nil
}

func (l resourceLimits) write(b *strings.Builder) {
	if len(l.Cores) > 0 {
		fmt.Fprintln(b, "cpuset_cpus="+cpuText(l.Cores))
	}
	if l.AllowSwap {
		fmt.Fprintln(b, "allow_swap=1")
	}
	if l.HalfCores > 0 {
		fmt.Fprintf(b, "cpu_quota=%d\ncpu_period=%d\n", l.HalfCores*(periodUS/2), periodUS)
	}
	if l.Tasks > 0 {
		fmt.Fprintf(b, "pids_limit=%d\n", l.Tasks)
	}
}
