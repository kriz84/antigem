package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"regexp"
	"sort"
	"strconv"
	"strings"

	"golang.org/x/sys/unix"
)

var revisionChanged = errors.New("process review changed")

// Inspect the guest's own procfs without starting a shell in it. Never read
// cmdline, environ, file descriptors or a host-wide list of Android processes.
type guestProcess struct {
	PID    int    `json:"pid"`
	Name   string `json:"name"`
	start  uint64
	leader bool
}

type processReview struct {
	Name      string         `json:"name"`
	PID       int            `json:"pid"`
	Init      string         `json:"init"`
	Complete  bool           `json:"complete"`
	Processes []guestProcess `json:"processes"`
	Revision  string         `json:"revision"`
}

// comm can contain spaces, closing parentheses and even newlines. Never
// interpret its contents as fields or pass it back to a shell.
func processStat(raw string, pid int) (guestProcess, error) {
	prefix := strconv.Itoa(pid) + " ("
	end := strings.LastIndexByte(raw, ')')
	if !strings.HasPrefix(raw, prefix) || end < len(prefix) {
		return guestProcess{}, invalid
	}
	fields := strings.Fields(raw[end+1:])
	if len(fields) < 20 || len(fields[0]) != 1 {
		return guestProcess{}, invalid
	}
	parent, e1 := strconv.Atoi(fields[1])
	group, e2 := strconv.Atoi(fields[2])
	start, e3 := strconv.ParseUint(fields[19], 10, 64)
	if e1 != nil || e2 != nil || e3 != nil || parent < 0 || group < 0 {
		return guestProcess{}, invalid
	}
	if strings.Contains("ZXx", fields[0]) {
		return guestProcess{}, nil
	}
	name := strings.Map(func(r rune) rune {
		if r < 32 || r > 126 {
			return '?'
		}
		return r
	}, raw[len(prefix):end])
	if name = strings.TrimSpace(name); name == "" {
		name = "?"
	}
	// A detached job is reparented to init. Foreground jobs usually lead
	// their own process group. Short-lived workers of a build can come and go.
	return guestProcess{pid, name[:min(32, len(name))], start, parent <= 1 || group == pid}, nil
}

func procEntry(dir int, path string, flags uint64) (int, error) {
	return unix.Openat2(dir, path, &unix.OpenHow{
		Flags:   flags | unix.O_CLOEXEC | unix.O_NOFOLLOW,
		Resolve: unix.RESOLVE_BENEATH | unix.RESOLVE_NO_SYMLINKS | unix.RESOLVE_NO_XDEV,
	})
}

func readProcess(dir, pid int) (guestProcess, error) {
	fd, err := procEntry(dir, strconv.Itoa(pid)+"/stat", unix.O_RDONLY)
	if err != nil {
		return guestProcess{}, err
	}
	f := os.NewFile(uintptr(fd), "stat")
	defer f.Close()
	raw, err := io.ReadAll(io.LimitReader(f, 4096))
	if err != nil {
		return guestProcess{}, err
	}
	return processStat(string(raw), pid)
}

// The final component must be a procfs directory. Verify PID 1's namespace
// through the same pinned descriptor before enumerating even one PID.
func guestProc(root string, namespace string) (*os.File, error) {
	fd, err := unix.Open(root+"/root/proc", unix.O_RDONLY|unix.O_DIRECTORY|unix.O_CLOEXEC|unix.O_NOFOLLOW, 0)
	if err != nil {
		return nil, err
	}
	var fs unix.Statfs_t
	if unix.Fstatfs(fd, &fs) != nil || fs.Type != unix.PROC_SUPER_MAGIC {
		unix.Close(fd)
		return nil, invalid
	}
	link, err := procEntry(fd, "1/ns/pid", unix.O_PATH)
	if err != nil {
		unix.Close(fd)
		return nil, err
	}
	defer unix.Close(link)
	var buf [64]byte
	n, err := unix.Readlinkat(link, "", buf[:])
	if err != nil || string(buf[:n]) != namespace {
		unix.Close(fd)
		return nil, changed
	}
	return os.NewFile(uintptr(fd), "proc"), nil
}

func listGuestProcesses(proc *os.File) ([]guestProcess, bool) {
	rows := []guestProcess{}
	entries, err := proc.Readdirnames(8192)
	if err != nil && err != io.EOF {
		return rows, false
	}
	complete := len(entries) < 8192
	for _, entry := range entries {
		pid, err := strconv.Atoi(entry)
		if err != nil || pid <= 1 {
			continue
		}
		p, err := readProcess(int(proc.Fd()), pid)
		if os.IsNotExist(err) || err == unix.ESRCH {
			continue // exited between enumeration and stat
		}
		if err != nil {
			complete = false
			continue
		}
		if p.PID != 0 {
			rows = append(rows, p)
		}
	}
	sort.Slice(rows, func(i, j int) bool { return rows[i].PID < rows[j].PID })
	return rows, complete
}

func (r *processReview) seal(namespace string, start uint64) {
	var b strings.Builder
	fmt.Fprintf(&b, "%q %d %s %d %t\n", r.Name, r.PID, namespace, start, r.Complete)
	for _, p := range r.Processes {
		if p.leader {
			fmt.Fprintf(&b, "%d %d %q\n", p.PID, p.start, p.Name)
		}
	}
	r.Revision = digest(b.String())
}

func reviewProcesses(args []string) error {
	if len(args) != 2 && len(args) != 3 || !regexp.MustCompile(`^[A-Za-z0-9._ -]{1,255}$`).MatchString(args[0]) ||
		strings.TrimSpace(args[0]) != args[0] || args[0] == "." || args[0] == ".." {
		return invalid
	}
	pid, err := strconv.Atoi(args[1])
	if err != nil || pid < 2 || strconv.Itoa(pid) != args[1] {
		return invalid
	}
	req := request{Name: args[0], PID: pid}
	r, err := inspectProcesses(req, checkPID)
	if err != nil {
		return err
	}
	if len(args) == 3 {
		if r.Revision != args[2] {
			return revisionChanged
		}
		return nil
	}
	return json.NewEncoder(os.Stdout).Encode(r)
}

func inspectProcesses(req request, verify func(request) error) (*processReview, error) {
	if verify(req) != nil {
		return nil, changed
	}
	root := "/proc/" + strconv.Itoa(req.PID)
	host, err := os.Readlink("/proc/self/ns/pid")
	if err != nil {
		return nil, changed
	}
	ns, err := os.Readlink(root + "/ns/pid")
	if err != nil || ns == host {
		return nil, changed
	}
	raw, err := os.ReadFile(root + "/stat")
	init, parseErr := processStat(string(raw), req.PID)
	if err != nil || parseErr != nil || init.PID != req.PID {
		return nil, changed
	}
	r := processReview{Name: req.Name, PID: req.PID, Init: init.Name, Processes: []guestProcess{}}
	proc, err := guestProc(root, ns)
	if err == nil {
		defer proc.Close()
		r.Processes, r.Complete = listGuestProcesses(proc)
	} else if err == changed {
		return nil, changed
	}
	r.Complete = r.Complete && len(r.Processes) <= 1024
	r.seal(ns, init.start)
	if now, err := os.Readlink(root + "/ns/pid"); err != nil || now != ns || verify(req) != nil {
		return nil, changed
	}
	// Bound the JSON below the Android controller's 256 KiB output limit.
	if len(r.Processes) > 1024 {
		r.Processes = r.Processes[:1024]
	}
	return &r, nil
}
