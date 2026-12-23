package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func testStat(pid, parent, group, start int, comm string) string {
	return fmt.Sprintf("%d (%s) S %d %d %s%d 0 0\n", pid, comm, parent, group, strings.Repeat("0 ", 16), start)
}

func TestProcessStatKeepsOnlyNamesAndIdentity(t *testing.T) {
	raw := testStat(11, 1, 3, 909090, "a ) S 1 ( x\n\x1b")
	p, err := processStat(raw, 11)
	if err != nil || p.Name != "a ) S 1 ( x??" || p.PID != 11 || !p.leader || p.start != 909090 {
		t.Fatal(p, err)
	}
	for _, s := range []string{"", "11 () S", testStat(12, 1, 1, 100, "other"), testStat(11, 1, 1, -2, "bad")} {
		if _, e := processStat(s, 11); e == nil {
			t.Fatalf("invalid stat accepted: %q", s)
		}
	}
	for _, state := range []string{"Z", "X"} {
		p, err = processStat(strings.Replace(raw, ") S 1 3 ", ") "+state+" 1 3 ", 1), 11)
		if err != nil || p.PID != 0 {
			t.Fatal("dead task counted", p, err)
		}
	}
}

func TestReviewTracksInitAndJobsButNotShortLivedBuildWorkers(t *testing.T) {
	r := processReview{Name: "demo", PID: 123, Complete: true}
	stamp := func(ns string, start uint64) string { r.seal(ns, start); return r.Revision }
	base := stamp("pid:[42]", 4)
	if base == stamp("pid:[43]", 4) || base == stamp("pid:[42]", 5) {
		t.Fatal("reused host PID")
	}
	job, _ := processStat(testStat(6, 2, 6, 100, "codex"), 6)
	child, _ := processStat(testStat(7, 6, 6, 110, "cc"), 7)
	r.Processes = []guestProcess{job}
	shown := stamp("pid:[42]", 4)
	r.Processes = append(r.Processes, child)
	if shown == base || stamp("pid:[42]", 4) != shown {
		t.Fatal("wrong process group")
	}
	r.Processes[0].start++
	if stamp("pid:[42]", 4) == shown {
		t.Fatal("reused job PID")
	}
	r.Processes[0].start--
	r.Complete = false
	if stamp("pid:[42]", 4) == shown {
		t.Fatal("lost access to procfs")
	}
}

func TestProcessReviewRejectsHostOrUnverifiedGuest(t *testing.T) {
	req := request{Name: "test", PID: os.Getpid()}
	for _, e := range []error{changed, nil} {
		if _, err := inspectProcesses(req, func(request) error { return e }); err != changed {
			t.Fatal(err)
		}
	}
	for _, args := range [][]string{nil, {"bad/name", "10"}, {"test", "1"}, {"test", "012"}, {"test", "-3"}, {"test", "12", "x", "x"}} {
		if reviewProcesses(args) != invalid {
			t.Fatalf("accepted %q", args)
		}
	}
	root := t.TempDir()
	if err := os.MkdirAll(filepath.Join(root, "root/proc"), 0700); err != nil {
		t.Fatal(err)
	}
	if _, err := guestProc(root, "pid:[42]"); err == nil {
		t.Fatal("expected procfs")
	}
}

func TestProcessListPartialAndNoSymlinkTraversal(t *testing.T) {
	dir := t.TempDir()
	for _, id := range []int{1, 12, 3, 4, 5} {
		path := filepath.Join(dir, fmt.Sprint(id))
		if err := os.Mkdir(path, 0700); err != nil {
			t.Fatal(err)
		}
		if id == 4 {
			continue
		} // process already exited
		if id == 5 {
			if err := os.Symlink("/proc/self/stat", filepath.Join(path, "stat")); err != nil {
				t.Fatal(err)
			}
			continue
		}
		if err := os.WriteFile(filepath.Join(path, "stat"), []byte(testStat(id, 1, id, 91, "sleep")), 0600); err != nil {
			t.Fatal(err)
		}
	}
	fd, err := os.Open(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer fd.Close()
	items, complete := listGuestProcesses(fd)
	if complete || len(items) != 2 || items[0].PID != 3 || items[1].PID != 12 {
		t.Fatal(items, complete)
	}
}
