// Command guestctl is a one-shot, local Android root helper for the bundled
// engine. It has no listener and accepts no executable or image path. User-selected
// folders are validated independently of the Android UI.
package main

import (
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"syscall"

	"golang.org/x/sys/unix"
)

const base = "/data/local/antigem/droidspaces"
const engine = base + "/bin/droidspaces"
const android = "/storage/emulated/0"

var (
	invalid         = errors.New("invalid")
	changed         = errors.New("changed")
	busy            = errors.New("busy")
	damaged         = errors.New("damaged")
	space           = errors.New("space")
	unsupported     = errors.New("unsupported")
	accountConflict = errors.New("account")
	nameRE          = regexp.MustCompile("^[a-z]([a-z0-9-]{0,30}[a-z0-9])?$")
	profileRE       = regexp.MustCompile("^(ubuntu-(22|24|26)\\.04|debian-1[23]|openwrt-24\\.10)$")
)

type request struct {
	GiB      *int    `json:"gib,omitempty"`
	Name     string  `json:"name"`
	Profile  string  `json:"profile"`
	PID      int     `json:"pid"`
	Action   string  `json:"action"`
	Revision string  `json:"revision"`
	Confirm  string  `json:"confirm"`
	Settings options `json:"settings"`
}

type report struct {
	StorageCopy       bool          `json:"storageCopy,omitempty"`
	CanStore          bool          `json:"canStore,omitempty"`
	CopyDirectory     bool          `json:"copyDirectory,omitempty"`
	Router            bool          `json:"router,omitempty"`
	Routers           []string      `json:"routers,omitempty"`
	Clients           []string      `json:"clients,omitempty"`
	HasBridge         bool          `json:"hasBridge,omitempty"`
	CanMapOwner       bool          `json:"canMapOwner"`
	MissingMounts     []string      `json:"missingMounts,omitempty"`
	PreviousMounts    []folderMount `json:"previousMounts,omitempty"`
	Resources         resourceCaps  `json:"resources"`
	Revision          string        `json:"revision"`
	Settings          options       `json:"settings"`
	HasMemory         bool          `json:"hasMemory"`
	Available         []string      `json:"available"`
	Isolated          bool          `json:"isolated"`
	Image             int64         `json:"image"`
	Allocated         int64         `json:"allocated"`
	Free              int64         `json:"free"`
	Backup            int64         `json:"backup"`
	Saved             int64         `json:"saved"`
	CanConvert        bool          `json:"canConvert"`
	CanNetwork        bool          `json:"canNetwork"`
	HasIPv6           bool          `json:"hasIpv6"`
	HasIPv6Ports      bool          `json:"hasIpv6Ports"`
	TypeCopy          string        `json:"typeCopy"`
	CopySize          int64         `json:"copySize"`
	CopyBackup        bool          `json:"copyBackup"`
	PreviousUpstreams []string      `json:"previousUpstreams,omitempty"`
	PreviousForwards  []forward     `json:"previousForwards,omitempty"`
}

func main() {
	unix.Umask(0077)
	if len(os.Args) >= 2 && os.Args[1] == "processes" {
		err := reviewProcesses(os.Args[2:])
		if err == revisionChanged {
			os.Exit(63)
		}
		os.Exit(installExit(err))
	}
	if len(os.Args) == 2 && os.Args[1] == "uplinks" {
		os.Exit(installExit(listUplinks()))
	}
	if len(os.Args) == 2 && os.Args[1] == "setup-info" {
		os.Exit(installExit(setupInfo()))
	}
	if len(os.Args) == 4 && os.Args[1] == "publish" {
		os.Exit(installExit(publish(os.Args[2], os.Args[3])))
	}
	if len(os.Args) == 3 && os.Args[1] == "check-stop" {
		os.Exit(installExit(checkStop(os.Args[2])))
	}
	if len(os.Args) == 3 && os.Args[1] == "check-network" {
		switch preflight(os.Args[2]) {
		case nil:
			return
		case addressTaken:
			os.Exit(54)
		case portTaken:
			os.Exit(55)
		case mountError:
			os.Exit(57)
		case gatewayInvalid:
			os.Exit(60)
		case routerOffline:
			os.Exit(61)
		case uplinkConflict:
			os.Exit(58)
		case ipv6PortsUnavailable:
			os.Exit(59)
		default:
			os.Exit(56)
		}
	}
	if len(os.Args) == 3 && os.Args[1] == "shift-copy" {
		if err := shiftCopy(os.Args[2]); err != nil {
			if errors.Is(err, accountConflict) {
				os.Exit(41)
			}
			os.Exit(42)
		}
		return
	}
	if len(os.Args) == 3 && (os.Args[1] == "export" || os.Args[1] == "import") {
		os.Exit(portableCommand(os.Args[1], os.Args[2]))
	}
	if len(os.Args) == 4 && os.Args[1] == "archive-worker" {
		os.Exit(portableWorker(os.Args[2], os.Args[3]))
	}
	var err error
	switch {
	case len(os.Args) == 3 && os.Args[1] == "storage-worker":
		if os.Geteuid() != 0 || privateMounts() != nil {
			os.Exit(45)
		}
		err = run(os.Args[2], false)
	case len(os.Args) == 2:
		var r request
		_ = json.Unmarshal([]byte(os.Args[1]), &r)
		switch r.Action {
		case "storage", "rollback", "dropcopy":
			cmd := exec.Command("/proc/self/exe", "storage-worker", os.Args[1])
			cmd.SysProcAttr = &syscall.SysProcAttr{Cloneflags: unix.CLONE_NEWNS}
			cmd.Stdout = os.Stdout
			if cmd.Run() != nil {
				os.Exit(45)
			}
			return
		default:
			err = run(os.Args[1], false)
		}
	default:
		os.Exit(45)
	}
	if err != nil {
		code := "failed"
		for _, e := range []error{invalid, changed, busy, damaged, space, unsupported, accountConflict, addressTaken, portTaken, networkUnknown, mountError, ipv6PortsUnavailable, gatewayInvalid, gatewayPinned} {
			if errors.Is(err, e) {
				code = e.Error()
			}
		}
		if errors.Is(err, unix.ENOSPC) {
			code = "space"
		}
		// Never send config contents, diagnostics or command arguments to the app log.
		_ = json.NewEncoder(os.Stdout).Encode(map[string]string{"error": code})
	}
}

func privateDir(path string) bool {
	fi, err := os.Lstat(path)
	return err == nil && fi.IsDir() && fi.Mode().Perm()&0022 == 0 && fi.Sys().(*syscall.Stat_t).Uid == 0
}

func regular(path string) (os.FileInfo, error) {
	fi, err := os.Lstat(path)
	if err != nil {
		return nil, err
	}
	st := fi.Sys().(*syscall.Stat_t)
	if !fi.Mode().IsRegular() || fi.Mode().Perm()&0022 != 0 || st.Uid != 0 || st.Nlink != 1 {
		return nil, invalid
	}
	return fi, nil
}

func read(path string) (string, error) {
	fi, err := regular(path)
	// Interrupted staging and the first Ubuntu profile legitimately lack a
	// marker. Callers must distinguish ENOENT from an unsafe existing file.
	if err != nil {
		return "", err
	}
	if fi.Size() > 65536 {
		return "", invalid
	}
	b, err := os.ReadFile(path)
	if err != nil || strings.ContainsAny(string(b), "\x00\r") {
		return "", invalid
	}
	return string(b), nil
}

func signature(fi os.FileInfo) string {
	st := fi.Sys().(*syscall.Stat_t)
	return fmt.Sprintf("%d:%d:%d:%d:%v", st.Dev, st.Ino, fi.Size(), fi.ModTime().UnixNano(), st.Ctim)
}

func digest(data string) string { return fmt.Sprintf("%x", sha256.Sum256([]byte(data))) }

// PID is the identity from the menu, not a hint to find or start a guest.
func checkPID(r request) error {
	out, err := exec.Command(engine, "--name="+r.Name, "pid").Output()
	pid := strings.TrimSpace(string(out))
	if r.PID == 0 {
		var e *exec.ExitError
		if !errors.As(err, &e) || e.ExitCode() != 1 || pid != "NONE" {
			return busy
		}
	} else if r.PID < 2 || err != nil || pid != strconv.Itoa(r.PID) {
		return changed
	}
	return nil
}

func offline(dir string) error {
	mounts, err := os.ReadFile("/proc/self/mountinfo")
	if err != nil || strings.Contains(string(mounts), " "+dir+"/") || strings.Contains(string(mounts), " "+dir+" ") {
		return busy
	}
	loops, err := os.ReadDir("/sys/block")
	if err != nil {
		return err
	}
	for _, l := range loops {
		if !strings.HasPrefix(l.Name(), "loop") {
			continue
		}
		path := "/sys/block/" + l.Name() + "/loop/backing_file"
		b, e := os.ReadFile(path)
		if os.IsNotExist(e) {
			continue
		}
		if e != nil || strings.Contains(string(b), dir+"/") {
			return busy
		}
	}
	return nil
}

type guest struct {
	request
	dir, raw, identity, project string
	owner                       int
	source, original            string
	fields                      map[string]string
	customNAT                   bool
	typeLock                    *os.File
	state                       report
}

func run(raw string, export bool) error {
	var r request
	if os.Geteuid() != 0 || len(raw) > 16384 || json.Unmarshal([]byte(raw), &r) != nil || export != (r.Action == "export") ||
		!nameRE.MatchString(r.Name) || !profileRE.MatchString(r.Profile) {
		return invalid
	}
	dir := base + "/Containers/" + r.Name
	for _, p := range []string{filepath.Dir(base), base, base + "/Containers", dir} {
		if !privateDir(p) {
			return invalid
		}
	}
	marker, err := read(base + "/.antigem-engine")
	if err != nil || strings.TrimSpace(marker) != "antigem-v1" {
		return invalid
	}
	lock, err := os.Open(dir)
	if err != nil {
		return err
	}
	defer lock.Close()
	if unix.Flock(int(lock.Fd()), unix.LOCK_EX|unix.LOCK_NB) != nil {
		return busy
	}
	if !lockedPath(lock, dir) {
		return changed
	}
	g := guest{request: r, dir: dir}
	defer func() {
		if g.typeLock != nil {
			g.typeLock.Close()
		}
	}()
	if err = checkPID(r); err != nil {
		return err
	}
	if err = g.load(); err != nil {
		return err
	}
	if r.Action == "inspect" {
		if g.state.Router {
			g.state.Clients, err = activeClients(r.Name)
			if err != nil {
				return err
			}
		} else if g.state.HasBridge {
			g.state.Routers = routerNames()
		}
		return json.NewEncoder(os.Stdout).Encode(g.state)
	}
	if r.PID != 0 {
		return busy
	}
	if r.Revision != g.state.Revision {
		return changed
	}
	if err = offline(dir); err != nil {
		return err
	}
	if _, err = os.Stat("/system/bin/flock"); err != nil {
		return unsupported
	}
	if export {
		return g.exportArchive()
	}
	if r.Action == "save" && g.natChanged() || r.Action == "rollback" {
		parent, e := os.Open(base + "/Containers")
		if e != nil {
			return e
		}
		defer parent.Close()
		if unix.Flock(int(parent.Fd()), unix.LOCK_EX|unix.LOCK_NB) != nil {
			return busy
		}
	}
	if r.Action == "storage" || r.Action == "convert" || r.Action == "rollback" || r.Action == "dropcopy" {
		if g.state.Router && r.Action != "storage" && !g.state.StorageCopy {
			return unsupported
		}
		if err = g.copyAction(lock); err != nil {
			return err
		}
	} else if r.Action == "save" {
		if err = g.save(); err != nil {
			return err
		}
	} else {
		if g.state.Image == 0 {
			return unsupported
		}
		if err = g.imageAction(); err != nil {
			return err
		}
	}
	if err = lock.Sync(); err != nil {
		return err
	}
	return json.NewEncoder(os.Stdout).Encode(map[string]bool{"ok": true})
}

func (g *guest) load() error {
	profile, err := read(g.dir + "/.antigem-system")
	if err != nil {
		if _, e := os.Lstat(g.dir + "/.antigem-system"); !os.IsNotExist(e) || g.Name != "ubuntu-2404" || g.Profile != "ubuntu-24.04" {
			return invalid
		}
	} else if profile != g.Profile+"\n" {
		return changed
	}
	share, err := read(g.dir + "/.antigem-projects")
	if err != nil {
		return err
	}
	g.identity = g.Name + "\n" + g.Profile + "\n" + share
	g.raw, err = read(g.dir + "/container.config")
	if err != nil {
		return err
	}
	if err = g.parse(share); err != nil {
		return err
	}
	var disk unix.Statfs_t
	if err = unix.Statfs(g.dir, &disk); err != nil {
		return err
	}
	g.state.Free = int64(disk.Bavail) * int64(disk.Bsize)
	key := g.identity + g.raw
	if g.state.Image != 0 {
		fi, e := regular(g.dir + "/rootfs.img")
		if e != nil || fi.Size() <= 0 {
			return invalid
		}
		g.state.Image = fi.Size()
		g.state.Allocated = fi.Sys().(*syscall.Stat_t).Blocks * 512
		key += signature(fi)
		if fi, e = regular(g.dir + backupName); e == nil {
			key += signature(fi)
			g.state.Saved = fi.ModTime().Unix()
			g.state.Backup = fi.Sys().(*syscall.Stat_t).Blocks * 512
		} else if !os.IsNotExist(e) {
			return invalid
		}
	} else {
		fi, e := os.Lstat(g.dir + "/rootfs")
		if e != nil || !fi.IsDir() {
			return invalid
		}
		key += signature(fi)
	}
	g.original = digest(key)
	if err = g.inspectCopy(); err != nil {
		return err
	}
	g.state.Available = availableFolders()
	g.probe()
	return nil
}

func (g *guest) probe() {
	for _, m := range g.state.Settings.Mounts {
		if !m.available() {
			g.state.MissingMounts = append(g.state.MissingMounts, m.Target)
		}
	}
	g.state.Resources.Online = onlineCores()
	if out, e := exec.Command(engine, "--json", "check").Output(); e == nil {
		var caps map[string]json.RawMessage
		if json.Unmarshal(out, &caps) == nil {
			g.state.CanMapOwner = string(caps["idmapped_binds"]) == "1" && g.state.Isolated
			g.state.HasMemory = string(caps["memory_limit"]) == "1"
			g.state.Resources.Swap = string(caps["swap_limit"]) == "1" && g.state.HasMemory
			g.state.Resources.Quota = string(caps["cpu_limit"]) == "1"
			g.state.Resources.Pinning = string(caps["cpu_pinning"]) == "1"
			g.state.Resources.Pids = string(caps["pids_limit"]) == "1"
			g.state.CanStore = g.canStore(caps)
			g.state.CanConvert = !g.state.Router && g.canConvert(caps)
			g.state.HasBridge = string(caps["bridge"]) == "1"
			g.state.CanNetwork = string(caps["net_ns"]) == "1" && string(caps["veth"]) == "1" &&
				!g.customNAT
			g.state.HasIPv6 = string(caps["ipv6_nat"]) == "1"
			g.state.HasIPv6Ports = g.state.HasIPv6 && ipv6PortFilters()
		}
	}
}

// Repeat the state checks after long copies and immediately before publication.
func (g *guest) unchanged() error {
	if err := checkPID(g.request); err != nil {
		return err
	}
	if err := offline(g.dir); err != nil {
		return err
	}
	fresh := guest{request: g.request, dir: g.dir}
	if e := fresh.load(); e != nil || fresh.original != g.original ||
		(g.Action != "convert" && g.Action != "storage" && fresh.state.Revision != g.Revision) {
		return changed
	}
	return nil
}
