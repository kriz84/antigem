package codex

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

const pluginFixture = `{"marketplaces":[
 {"name":"remote","interface":{"displayName":"Remote plugins"},"plugins":[
   {"id":"abc@remote","name":"abc","remotePluginId":"opaque-id","interface":{"displayName":"Zürich","category":"Media","shortDescription":"Search this text","logoUrl":"unused-image"}},
   {"name":"installed","version":"2","localVersion":"1","installed":true,"enabled":false},
   {"id":"abc@remote","name":"duplicated"},
   {"name":"second","interface":{"displayName":"Alpha","longDescription":"Fallback text"}}
 ]},
 {"name":"local","path":"/tmp/my market","plugins":[{"name":"dev","installed":false}]},
 {"name":"local","plugins":[{"name":"ghost"}]}
 ],"marketplaceLoadErrors":[{"message":"example failure","marketplacePath":"unused-path"}]}`

func TestPluginViews(t *testing.T) {
	c, err := decodePlugins([]byte(pluginFixture))
	if err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct {
		q     pluginQuery
		total int
		ids   string
	}{
		{pluginQuery{View: "installed"}, 1, "installed@remote"},
		{pluginQuery{View: "discover"}, 3, "second@remote abc@remote dev@local"},
		{pluginQuery{View: "discover", Query: "  zÜRICH  "}, 3, "abc@remote"},
		{pluginQuery{View: "discover", Query: "SEARCH THIS"}, 3, "abc@remote"},
		{pluginQuery{View: "discover", Query: "media"}, 3, "abc@remote"},
		{pluginQuery{View: "discover", Query: "fallback"}, 3, "second@remote"},
		{pluginQuery{View: "discover", Query: "remote"}, 3, "second@remote abc@remote"},
		{pluginQuery{View: "discover", Query: "absent", Page: 999}, 3, ""},
		{pluginQuery{View: "marketplaces"}, 0, ""},
		{pluginQuery{View: "marketplaces", Marketplace: "local"}, 1, "dev@local"},
		{pluginQuery{View: "marketplaces", Marketplace: "remote"}, 3, "second@remote installed@remote abc@remote"},
	} {
		p := c.page(tc.q)
		var ids []string
		for _, m := range p.Markets {
			for _, plugin := range m.Plugins {
				ids = append(ids, plugin.ID)
			}
		}
		if strings.Join(ids, " ") != tc.ids || p.Matched != len(ids) || p.Total != tc.total || p.Page != 0 ||
			len(p.Markets) != 2 || p.Markets[0].Count != 3 || p.Markets[1].Count != 1 || len(p.Errors) != 1 {
			t.Errorf("%+v: got ids %q, total %d, matched %d", tc.q, ids, p.Total, p.Matched)
		}
	}
	p := c.page(pluginQuery{View: "marketplaces", Marketplace: "remote"})
	if *p.Markets[0].Plugins[1].Enabled || p.Markets[0].Plugins[1].LocalVersion != "1" ||
		p.Markets[0].Plugins[2].RemotePluginID != "opaque-id" || p.Markets[1].Path != "/tmp/my market" {
		t.Fatal("lost plugin operation metadata")
	}
}

func TestPluginSearchBeforePaging(t *testing.T) {
	var raw bytes.Buffer
	raw.WriteString(`{"marketplaces":[{"name":"many","plugins":[`)
	for i := 0; i < 24128; i++ {
		if i > 0 {
			raw.WriteByte(',')
		}
		fmt.Fprintf(&raw, `{"name":"command-%05d","interface":{"logo":"unused-image"}}`, i)
	}
	raw.WriteString(`]}]}`)
	c, err := decodePlugins(raw.Bytes())
	if err != nil {
		t.Fatal(err)
	}
	for _, idx := range []int{0, 1, 482, 99999} {
		p := c.page(pluginQuery{View: "discover", Page: idx})
		items := p.Markets[0].Plugins
		if p.Matched != 24128 || p.Page != min(idx, 482) || len(items) != min(50, 24128-p.Page*50) || items[0].Name != fmt.Sprintf("command-%05d", p.Page*50) {
			t.Fatalf("page %d: page=%d matched=%d items=%d", idx, p.Page, p.Matched, len(items))
		}
	}
	p := c.page(pluginQuery{View: "discover", Query: "24127"})
	if p.Matched != 1 || p.Total != 24128 || p.Markets[0].Plugins[0].ID != "command-24127@many" {
		t.Fatal("missing last entry")
	}
}

type pluginWriter func([]byte) (int, error)

func (f pluginWriter) Write(b []byte) (int, error) { return f(b) }
func (pluginWriter) Close() error                  { return nil }

// Exercise the real bridge HTTP and JSON-RPC paths without running the user's CLI.
func pluginBridge(t *testing.T, installedError string) (*Manager, *[]string) {
	t.Helper()
	m := NewManager(t.TempDir(), "", "")
	m.reaperOnce.Do(func() {})
	p := &process{exited: make(chan struct{}), calls: make(map[int64]rpcCall)}
	m.proc = p
	var methods []string
	p.stdin = pluginWriter(func(b []byte) (int, error) {
		var req struct {
			ID     int64
			Method string
		}
		if err := json.Unmarshal(b, &req); err != nil {
			return 0, err
		}
		methods = append(methods, req.Method)
		reply := `"result":` + pluginFixture
		if req.Method == "plugin/installed" && installedError != "" {
			reply = `"error":` + installedError
		}
		m.handleLine(p, []byte(fmt.Sprintf(`{"id":%d,%s}`, req.ID, reply)))
		return len(b), nil
	})
	t.Cleanup(p.legacyPlugins.clear)
	return m, &methods
}

func requestPlugins(t *testing.T, m *Manager, payload string) *httptest.ResponseRecorder {
	t.Helper()
	rec := httptest.NewRecorder()
	m.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/codex/plugins", strings.NewReader(payload)))
	return rec
}

func TestPluginBridgeReadsInstalledOnlyAndRefreshesAfterChanges(t *testing.T) {
	m, methods := pluginBridge(t, "")
	res := requestPlugins(t, m, `{"view":"installed"}`)
	if !strings.Contains(res.Body.String(), `"installed":true`) || strings.Contains(res.Body.String(), "abc@remote") || strings.Join(*methods, ",") != "plugin/installed" {
		t.Fatalf("installed: %v %s", *methods, res.Body)
	}
	for _, view := range []string{"discover", "marketplaces", "discover"} {
		res = requestPlugins(t, m, `{"view":"`+view+`"}`)
		if res.Code != 200 || strings.Contains(res.Body.String(), "unused-") || !strings.Contains(res.Body.String(), `"success":true`) {
			t.Fatal(res.Body)
		}
	}
	if strings.Join(*methods, ",") != "plugin/installed,plugin/list" {
		t.Fatal(*methods)
	}
	for _, mutation := range []string{"plugin/install", "plugin/uninstall", "config/batchWrite", "marketplace/add", "marketplace/upgrade", "marketplace/remove"} {
		before := len(*methods)
		if _, err := m.Call(context.Background(), mutation, json.RawMessage(`{}`)); err != nil {
			t.Fatal(err)
		}
		requestPlugins(t, m, `{"view":"discover"}`)
		if len(*methods) != before+2 || (*methods)[before+1] != "plugin/list" {
			t.Fatal(*methods)
		}
	}
}

func TestPluginBridgeFallbackOnlyForOldCodex(t *testing.T) {
	for _, tc := range []struct {
		err  string
		want int
	}{
		{`{"code":-32601,"message":"Method not found"}`, 2},
		{`{"code":-32000,"message":"Access denied"}`, 1},
	} {
		m, methods := pluginBridge(t, tc.err)
		for _, body := range []string{`{"view":"all"}`, `{"view":"discover","page":-1}`, `{"view":"discover","query":"` + strings.Repeat("x", 17000) + `"}`} {
			if res := requestPlugins(t, m, body); res.Code != 400 {
				t.Fatal(res.Code)
			}
		}
		res := requestPlugins(t, m, `{"view":"installed"}`)
		if len(*methods) != tc.want || strings.Contains(res.Body.String(), "abc@remote") ||
			strings.Contains(res.Body.String(), `"installed":true`) != (tc.want == 2) {
			t.Fatalf("%v %s", *methods, res.Body)
		}
	}
}

func TestPluginCacheCancelRetryAndInvalidation(t *testing.T) {
	var cache pluginCache
	var attempts atomic.Int32
	started, release := make(chan struct{}), make(chan struct{})
	fetch := func(context.Context) (*legacyPluginCatalog, error) {
		switch attempts.Add(1) {
		case 1:
			return nil, errors.New("temporary")
		case 2:
			close(started)
			<-release
		}
		return decodePlugins([]byte(pluginFixture))
	}
	ctx := context.Background()
	if _, err := cache.get(ctx, fetch); err == nil {
		t.Fatal("expected error")
	}
	stop, cancel := context.WithCancel(ctx)
	done := make(chan error, 1)
	go func() { _, err := cache.get(stop, fetch); done <- err }()
	<-started
	cancel()
	if !errors.Is(<-done, context.Canceled) {
		t.Fatal("abandoned query remained blocked")
	}
	close(release)
	if _, err := cache.get(ctx, fetch); err != nil || attempts.Load() != 2 {
		t.Fatal("retry or shared request failed")
	}
	old := cache.entry.done
	cache.clear()
	if _, err := cache.get(ctx, fetch); err != nil {
		t.Fatal(err)
	}
	cache.expire(old)
	if _, err := cache.get(ctx, fetch); err != nil || attempts.Load() != 3 {
		t.Fatal("old timer cleared newer catalog")
	}
	cache.clear()
}

// A multi-megabyte JSON line must neither become a whole catalog in memory
// nor consume any bytes of the following (possibly unrelated) RPC.
func TestStreamedPluginResponsePreservesFollowingRPC(t *testing.T) {
	m := NewManager(t.TempDir(), "", "")
	padding := strings.Repeat("X", 2<<20)
	full := strings.Replace(strings.ReplaceAll(pluginFixture, "\n", ""), "unused-image", padding, 1)
	for _, tc := range []struct {
		name, result string
		malformed    bool
	}{
		{"complete", full, false},
		{"truncated", full[:len(full)-5], true},
		{"bad prefix", `{"marketplaces":false,"tail":"` + padding + `"}`, true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			p := &process{calls: map[int64]rpcCall{
				1: {reply: make(chan rpcResult, 1), streamPlugins: true},
				2: {reply: make(chan rpcResult, 1)},
				3: {reply: make(chan rpcResult, 1)},
			}}
			lines := `{"id":1,"result":` + tc.result + "}\n" +
				`{"id":2,"result":` + full + "}\n" +
				`{"id":3,"result":{"threadId":"still-alive"}}` + "\n"
			m.readLoop(p, strings.NewReader(lines))
			for id := int64(1); id <= 3; id++ {
				if len(p.calls[id].reply) != 1 {
					t.Fatalf("missing response %d", id)
				}
			}
			reply := <-p.calls[1].reply
			if (reply.err != nil) != tc.malformed || len(reply.result) != 0 {
				t.Fatal("stream returned a raw or invalid result")
			}
			if !tc.malformed {
				parsed, err := reply.catalog.prepare()
				if err != nil || len(parsed.Markets) != 2 || parsed.Markets[0].Plugins[2].RemotePluginID != "opaque-id" ||
					parsed.Markets[1].Path != "/tmp/my market" || parsed.Errors[0].Message != "example failure" {
					t.Fatal("lost catalog metadata")
				}
			}
			if raw := <-p.calls[2].reply; string(raw.result) != full {
				t.Fatal("unrelated large RPC was changed")
			}
			if next := <-p.calls[3].reply; string(next.result) != `{"threadId":"still-alive"}` {
				t.Fatal("lost following RPC")
			}
		})
	}
}

func TestPluginConcurrentReadersShareCatalog(t *testing.T) {
	var cache pluginCache
	defer cache.clear()
	var loads atomic.Int32
	fetch := func(context.Context) (*legacyPluginCatalog, error) {
		loads.Add(1)
		return decodePlugins([]byte(pluginFixture))
	}
	const readers = 32
	results := make(chan bool, readers)
	for i := 0; i < readers; i++ {
		go func(i int) {
			c, err := cache.get(context.Background(), fetch)
			if err != nil {
				results <- false
				return
			}
			q := pluginQuery{View: "discover", Query: "abc"}
			if i%2 == 0 {
				q.Query = "dev"
			}
			p := c.page(q)
			results <- p.Matched == 1 && p.Markets[(i+1)%2].Plugins[0].Name == q.Query
		}(i)
	}
	for i := 0; i < readers; i++ {
		if !<-results {
			t.Fatal("wrong search result")
		}
	}
	if loads.Load() != 1 {
		t.Fatalf("%d catalog requests for %d readers", loads.Load(), readers)
	}
}
