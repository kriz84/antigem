package codex

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"sort"
	"strings"
	"sync"
	"time"
)

// Keep only the fields used by Settings. In particular, never send artwork,
// screenshots, share principals or the full plugin/list result to Android.
type catalogPlugin struct {
	sortTitle      string
	ID             string `json:"id"`
	Name           string `json:"name"`
	Version        string `json:"version,omitempty"`
	LocalVersion   string `json:"localVersion,omitempty"`
	Installed      bool   `json:"installed"`
	Enabled        *bool  `json:"enabled,omitempty"`
	RemotePluginID string `json:"remotePluginId,omitempty"`
	UI             struct {
		Title    string `json:"displayName,omitempty"`
		Short    string `json:"shortDescription,omitempty"`
		Long     string `json:"longDescription,omitempty"`
		Category string `json:"category,omitempty"`
	} `json:"interface"`
}

type catalogMarket struct {
	Name string `json:"name"`
	Path string `json:"path,omitempty"`
	UI   struct {
		Title string `json:"displayName,omitempty"`
	} `json:"interface"`
	Count   int             `json:"pluginCount"`
	Plugins []catalogPlugin `json:"plugins,omitempty"`
}

type legacyPluginCatalog struct {
	Markets []catalogMarket `json:"marketplaces"`
	Errors  []struct {
		Message string `json:"message"`
	} `json:"marketplaceLoadErrors,omitempty"`
}

type pluginQuery struct {
	View        string `json:"view"`
	Marketplace string `json:"marketplace"`
	Query       string `json:"query"`
	Page        int    `json:"page"`
}

type pluginPage struct {
	legacyPluginCatalog
	Total    int `json:"total"`   // before the text filter
	Matched  int `json:"matched"` // across all pages
	Page     int `json:"page"`
	PageSize int `json:"pageSize"`
}

func decodePlugins(raw json.RawMessage) (*legacyPluginCatalog, error) {
	var catalog legacyPluginCatalog
	if err := json.Unmarshal(raw, &catalog); err != nil {
		return nil, errors.New("invalid plugin catalog")
	}
	return catalog.prepare()
}

func (catalog *legacyPluginCatalog) prepare() (*legacyPluginCatalog, error) {
	if catalog.Markets == nil {
		return nil, errors.New("invalid plugin catalog")
	}
	markets := make(map[string]bool)
	out := catalog.Markets[:0]
	for _, m := range catalog.Markets {
		if m.Name == "" || markets[m.Name] {
			continue
		}
		markets[m.Name] = true
		ids := make(map[string]bool)
		plugins := m.Plugins[:0]
		for _, p := range m.Plugins {
			if p.Name == "" {
				continue
			}
			if p.ID == "" {
				p.ID = p.Name + "@" + m.Name
			}
			if ids[p.ID] {
				continue
			}
			ids[p.ID] = true
			if p.UI.Title == "" {
				p.UI.Title = p.Name
			}
			p.sortTitle = strings.ToLower(p.UI.Title)
			if p.UI.Short == "" {
				p.UI.Short = p.UI.Long
			}
			p.UI.Long = ""
			plugins = append(plugins, p)
		}
		clear(m.Plugins[len(plugins):])
		m.Plugins = plugins
		m.Count = len(plugins)
		sort.SliceStable(plugins, func(i, j int) bool {
			return plugins[i].sortTitle < plugins[j].sortTitle
		})
		out = append(out, m)
	}
	clear(catalog.Markets[len(out):])
	catalog.Markets = out
	return catalog, nil
}

func (c *legacyPluginCatalog) page(q pluginQuery) pluginPage {
	page := pluginPage{PageSize: pluginPageSize}
	page.Errors = c.Errors
	page.Markets = make([]catalogMarket, len(c.Markets))
	needle := strings.ToLower(strings.TrimSpace(q.Query))
	type hit struct{ market, plugin int }
	var hits []hit
	seen := make(map[string]bool)
	for i, m := range c.Markets {
		page.Markets[i] = m
		page.Markets[i].Plugins = nil
		if q.View == "marketplaces" && m.Name != q.Marketplace {
			continue
		}
		marketMatch := q.View == "discover" && strings.Contains(strings.ToLower(m.Name), needle)
		for j := range m.Plugins {
			p := &m.Plugins[j]
			if seen[p.ID] || q.View == "installed" && !p.Installed || q.View == "discover" && p.Installed {
				continue
			}
			seen[p.ID] = true
			page.Total++
			if needle == "" || marketMatch || strings.Contains(p.sortTitle, needle) ||
				strings.Contains(strings.ToLower(p.Name), needle) || strings.Contains(strings.ToLower(p.UI.Short), needle) ||
				strings.Contains(strings.ToLower(p.UI.Category), needle) {
				hits = append(hits, hit{i, j})
			}
		}
	}
	page.Matched = len(hits)
	// Clamp after filtering: installing the last item on a page can remove that page.
	page.Page = min(q.Page, (len(hits)-1)/pluginPageSize)
	start := page.Page * pluginPageSize
	for _, h := range hits[start:min(start+pluginPageSize, len(hits))] {
		p := c.Markets[h.market].Plugins[h.plugin]
		p.UI.Short = truncate(p.UI.Short, 2048)
		m := &page.Markets[h.market]
		m.Plugins = append(m.Plugins, p)
	}
	return page
}

// Per app-server process. Readers share one in-flight request. Neither a tab
// change nor rapid typing should launch several hundred-MB catalog transfers.
type pluginCache struct {
	mu    sync.Mutex
	entry *pluginLoad
}

type pluginLoad struct {
	done    chan struct{}
	catalog *legacyPluginCatalog
	err     error
}

func (c *pluginCache) clear() {
	c.mu.Lock()
	c.entry = nil
	c.mu.Unlock()
}

// Timers retain just the request token, never a discarded catalog.
func (c *pluginCache) expire(done chan struct{}) {
	c.mu.Lock()
	if c.entry != nil && c.entry.done == done {
		c.entry = nil
	}
	c.mu.Unlock()
}

func (c *pluginCache) get(ctx context.Context, fetch func(context.Context) (*legacyPluginCatalog, error)) (*legacyPluginCatalog, error) {
	c.mu.Lock()
	load := c.entry
	if load == nil {
		load = &pluginLoad{done: make(chan struct{})}
		c.entry = load
		go func() {
			fetchCtx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
			defer cancel()
			load.catalog, load.err = fetch(fetchCtx)
			done := load.done
			if load.err != nil {
				c.expire(done)
			} else {
				time.AfterFunc(5*time.Minute, func() { c.expire(done) })
			}
			close(done)
		}()
	}
	c.mu.Unlock()
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-load.done:
		return load.catalog, load.err
	}
}

func (m *Manager) plugins(ctx context.Context, p *process, installed bool) (*legacyPluginCatalog, error) {
	request := func(ctx context.Context, method string) (*legacyPluginCatalog, error) {
		r := m.exchange(ctx, p, method, struct{}{}, true)
		if r.err != nil {
			return nil, r.err
		}
		if r.catalog != nil {
			return r.catalog.prepare()
		}
		return decodePlugins(r.result)
	}
	if installed {
		catalog, err := request(ctx, "plugin/installed")
		if err == nil {
			return catalog, nil
		}
		// Old app-servers may only implement plugin/list. Never turn a network
		// or authentication failure into a second, much larger request.
		var rpc *RPCError
		if !errors.As(err, &rpc) {
			return nil, err
		}
		msg := strings.ToLower(rpc.Message)
		if rpc.Code != -32601 && !strings.Contains(msg, "method not found") && !strings.Contains(msg, "unknown variant `plugin/installed`") {
			return nil, err
		}
	}
	return p.legacyPlugins.get(ctx, func(ctx context.Context) (*legacyPluginCatalog, error) {
		return request(ctx, "plugin/list")
	})
}

// Compatibility endpoint for previous AntiGem builds using numbered pages.
func (m *Manager) handlePlugins(w http.ResponseWriter, r *http.Request) {
	var q pluginQuery
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16<<10)).Decode(&q); err != nil ||
		(q.View != "installed" && q.View != "discover" && q.View != "marketplaces") || q.Page < 0 {
		writeJSON(w, http.StatusBadRequest, map[string]any{"success": false, "error": "invalid plugin page"})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 100*time.Second)
	defer cancel()
	p, err := m.Ensure(ctx)
	var catalog *legacyPluginCatalog
	if err == nil {
		catalog, err = m.plugins(ctx, p, q.View == "installed")
	}
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]any{"success": false, "error": truncate(err.Error(), 400)})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"success": true, "result": catalog.page(q)})
}
