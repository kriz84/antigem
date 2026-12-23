//go:build guestns

package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"syscall"
	"testing"
	"time"

	"golang.org/x/sys/unix"
)

// Opt-in integration test. Only the child, PID 1 in its own PID and mount
// namespaces, mounts procfs. No installed guest or engine is involved.
func TestPrivateGuestProcessReview(t *testing.T) {
	mnt, err := os.Readlink("/proc/self/ns/mnt")
	if err != nil {
		t.Fatal(err)
	}
	if parent := os.Getenv("ANTIGEM_TEST_PARENT_MNT"); parent != "" {
		if os.Getpid() != 1 || parent == mnt {
			t.Fatal("missing isolation")
		}
		if err = unix.Mount("", "/", "", unix.MS_REC|unix.MS_PRIVATE, ""); err != nil {
			t.Fatal(err)
		}
		if err = unix.Mount("proc", "/proc", "proc", unix.MS_NOSUID|unix.MS_NODEV|unix.MS_NOEXEC, ""); err != nil {
			t.Fatal(err)
		}
		lines := bufio.NewScanner(os.Stdin)
		for lines.Scan() {
			cmd := exec.Command("sleep", "30")
			if err = cmd.Start(); err != nil {
				t.Fatal(err)
			}
			fmt.Println("ready")
		}
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, os.Args[0], "-test.run=^TestPrivateGuestProcessReview$")
	cmd.SysProcAttr = &syscall.SysProcAttr{Cloneflags: unix.CLONE_NEWNS | unix.CLONE_NEWPID, Pdeathsig: unix.SIGKILL}
	cmd.Env = append(os.Environ(), "ANTIGEM_TEST_PARENT_MNT="+mnt)
	in, err := cmd.StdinPipe()
	if err != nil {
		t.Fatal(err)
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	cmd.Stderr = os.Stderr
	if err = cmd.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() {
		in.Close()
		if err := cmd.Wait(); err != nil {
			t.Error(err)
		}
	}()
	lines := bufio.NewScanner(out)
	req := request{Name: "test", PID: cmd.Process.Pid}
	read := func() *processReview {
		r, err := inspectProcesses(req, func(arg request) error {
			if arg.Name != req.Name || arg.PID != cmd.Process.Pid {
				return changed
			}
			return nil
		})
		if err != nil || !r.Complete {
			t.Fatalf("incomplete: %+v %v", r, err)
		}
		return r
	}
	previous := ""
	for i := 1; i <= 2; i++ {
		fmt.Fprintln(in, "start")
		if !lines.Scan() || lines.Text() != "ready" {
			t.Fatal(lines.Text(), lines.Err())
		}
		snapshot := read()
		if len(snapshot.Processes) != i || snapshot.Processes[i-1].Name != "sleep" ||
			snapshot.Revision == previous || snapshot.Revision != read().Revision {
			t.Fatalf("unexpected guest snapshot: %+v", snapshot)
		}
		previous = snapshot.Revision
		raw, err := json.Marshal(snapshot)
		if err != nil {
			t.Fatal(err)
		}
		t.Logf("snapshot %s", raw)
	}
	if after, err := os.Readlink("/proc/self/ns/mnt"); err != nil || after != mnt {
		t.Fatal("parent namespace changed")
	}
}
