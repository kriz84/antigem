package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"golang.org/x/net/http2"
)

func TestGuestIDERejectsBadPrefaceOrWorkspace(t *testing.T) {
	t.Setenv("HOME", t.TempDir())
	for _, raw := range []string{"", strings.Repeat("x", 96), strings.Repeat("a", 96)} {
		if guestIDE(strings.NewReader(raw), io.Discard) == nil {
			t.Fatal("unexpected session")
		}
	}
}

func TestGuestIDEPrivateSession(t *testing.T) {
	home := t.TempDir()
	t.Setenv("HOME", home)
	root := filepath.Join(home, "projects")
	if err := os.MkdirAll(filepath.Join(root, "demo"), 0700); err != nil {
		t.Fatal(err)
	}
	t.Chdir(root)
	if os.Getuid() == 0 {
		if guestIDE(strings.NewReader(strings.Repeat("a", 96)), io.Discard) == nil {
			t.Fatal("accepted root")
		}
		return
	}
	client, pipe := net.Pipe()
	defer client.Close()
	defer pipe.Close()
	_ = client.SetDeadline(time.Now().Add(10 * time.Second))
	exit := make(chan error, 1)
	go func() { exit <- guestIDE(pipe, pipe) }()
	secret, challenge := strings.Repeat("ab", 32), strings.Repeat("cd", 16)
	if _, err := io.WriteString(client, secret+challenge); err != nil {
		t.Fatal(err)
	}
	conn, err := (&http2.Transport{}).NewClientConn(client)
	if err != nil {
		t.Fatal(err)
	}
	request := func(path, body, key string, status int, contains string) []byte {
		t.Helper()
		t.Helper()
		method := "GET"
		if body != "" {
			method = "POST"
		}
		req, err := http.NewRequest(method, "http://guest.invalid"+path, strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		if key != "" {
			req.Header.Set("Authorization", "Bearer "+key)
		}
		resp, err := conn.RoundTrip(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		data, err := io.ReadAll(resp.Body)
		if err != nil || resp.StatusCode != status || !bytes.Contains(data, []byte(contains)) || bytes.Contains(data, []byte(secret)) {
			t.Errorf("wrong response for %s: %d (%v)", path, resp.StatusCode, err)
		}
		return data
	}
	request("/api/health", "", "", 401, "")
	request("/api/projects", "", strings.Repeat("0", 64), 401, "")
	request("/api/health", "", secret, 200, challenge)
	const prepare = "/api/workspace/prepare"
	request(prepare, "echo rejected", "", 401, "")
	request(prepare, "bad\x00input", secret, 400, "")
	request(prepare, strings.Repeat("x", 256<<10+1), secret, 400, "")
	request(prepare, "echo ok", secret, 200, ".antigem-jobs-")
	files, _ := filepath.Glob(filepath.Join(home, ".antigem-jobs-*", "run-*"))
	if len(files) != 1 {
		t.Fatal("expected exactly one prepared script")
	}
	info, err := os.Stat(files[0])
	if err != nil || info.Mode().Perm() != 0600 || info.Size() != 7 {
		t.Fatal("guest script was not private")
	}
	request("/api/projects", "", secret, 200, "demo")
	// The file list and recycle bin must refer to this guest's own storage instance.
	const storage = "/api/fs/storage"
	request(storage, `{"op":"owner"}`, "", 401, "")
	var owner struct{ Instance string }
	var listing struct{ StorageInstance string }
	if json.Unmarshal(request(storage, `{"op":"owner"}`, secret, 200, "instance"), &owner) != nil ||
		json.Unmarshal(request("/api/fs/browse", "", secret, 200, "storageInstance"), &listing) != nil ||
		owner.Instance == "" || owner.Instance != listing.StorageInstance {
		t.Fatal("guest file listing and storage owner differ")
	}
	request(storage, `{"op":"scan","instance":"another-workspace"}`, secret, 409, "")
	request("/api/file/save", "{\"path\":\"demo/test.txt\",\"expectedHash\":\"NEW\",\"content\":\"first\"}", "", 401, "")
	request("/api/file/save", "{\"path\":\"demo/test.txt\",\"expectedHash\":\"NEW\",\"content\":\"first\"}", secret, 200, "hash")
	request("/api/file/save", "{\"path\":\"demo/test.txt\",\"expectedHash\":\"NEW\",\"content\":\"later\"}", secret, 409, "conflict")
	request("/api/file/read?path=demo/test.txt", "", secret, 200, "first")
	// Exercise V3's search and replacement on the private guest connection, including
	// the stale-preview guard. A matching file in a sibling project must be untouched.
	sibling := filepath.Join(root, "test.txt")
	if err := os.WriteFile(sibling, []byte("first"), 0600); err != nil {
		t.Fatal(err)
	}
	project := filepath.Join(root, "demo")
	query, err := json.Marshal(map[string]string{"root": project, "query": "first", "replacement": "second"})
	if err != nil {
		t.Fatal(err)
	}
	const search = "/api/search/project"
	const replace = "/api/search/project/replace"
	request(search, string(query), "", 401, "")
	data := request(search, string(query), secret, 200, "test.txt")
	var preview struct {
		Files []map[string]any
	}
	if err := json.Unmarshal(data, &preview); err != nil || len(preview.Files) != 1 {
		t.Fatalf("guest preview: %v, %d files", err, len(preview.Files))
	}
	file := preview.Files[0]
	file["root"] = project
	file["replacement"] = "second"
	payload, err := json.Marshal(file)
	if err != nil {
		t.Fatal(err)
	}
	request(replace, string(payload), "", 401, "")
	request(replace, string(payload), secret, 200, "hash")
	request(replace, string(payload), secret, 200, "hash") // Retrying the applied edit is idempotent.
	request("/api/file/read?path=demo/test.txt", "", secret, 200, "second")
	if err := os.WriteFile(filepath.Join(project, "test.txt"), []byte("newer edit"), 0600); err != nil {
		t.Fatal(err)
	}
	request(replace, string(payload), secret, 409, "")
	request("/api/file/read?path=demo/test.txt", "", secret, 200, "newer edit")
	if got, err := os.ReadFile(sibling); err != nil || string(got) != "first" {
		t.Fatal("replacement affected a sibling project")
	}
	for _, path := range []string{"/api/term/list", "/api/shutdown", "/api/mcp/config", "/api/auth/start-login"} {
		request(path, "", secret, 404, "")
	}
	_ = client.Close()
	select {
	case err := <-exit:
		if err != nil {
			t.Error(err)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("session survived EOF")
	}
	if _, err := os.Stat(filepath.Join(home, ".antigem_bridge", "csrf_token.txt")); !os.IsNotExist(err) {
		t.Fatal("persistent token")
	}
	if _, err := os.Stat(filepath.Dir(files[0])); !os.IsNotExist(err) {
		t.Fatal("abandoned scripts survived disconnect")
	}
}
