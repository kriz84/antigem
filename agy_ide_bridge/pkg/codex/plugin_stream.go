package codex

import (
	"bufio"
	"bytes"
	"encoding/json"
	"errors"
	"io"
)

// Read exactly one newline-delimited message. The decoder may read ahead, so
// never hand it the shared app-server stdout directly.
type messageReader struct {
	rd   *bufio.Reader
	part []byte
	err  error
}

func (r *messageReader) Read(b []byte) (int, error) {
	if len(r.part) == 0 && r.err == bufio.ErrBufferFull {
		r.part, r.err = r.rd.ReadSlice('\n')
	}
	if len(r.part) == 0 {
		if r.err == nil {
			return 0, io.EOF
		}
		return 0, r.err
	}
	n := copy(b, r.part)
	r.part = r.part[n:]
	return n, nil
}

// Codex emits {"id":n,"result":...}. Probe the first fragment without consuming
// it. Other envelopes, errors, notifications and non-Settings callers must keep
// the original JSON, even when they happen to have a "marketplaces" field.
func streamPluginReply(p *process, line *messageReader) bool {
	probe := json.NewDecoder(bytes.NewReader(line.part))
	var id int64
	if !token(probe, json.Delim('{')) || !token(probe, "id") || probe.Decode(&id) != nil || !token(probe, "result") {
		return false
	}
	p.mu.Lock()
	call := p.calls[id]
	p.mu.Unlock()
	if !call.streamPlugins {
		return false
	}

	d := json.NewDecoder(line)
	var catalog legacyPluginCatalog
	err := objectFields(d, func(key string) error {
		if key != "result" {
			return skipValue(d)
		}
		return objectFields(d, func(key string) error {
			switch key {
			case "marketplaces":
				catalog.Markets = []catalogMarket{}
				return arrayItems(d, func() error {
					var m catalogMarket
					err := readMarket(d, &m)
					if err == nil {
						catalog.Markets = append(catalog.Markets, m)
					}
					return err
				})
			case "marketplaceLoadErrors":
				return d.Decode(&catalog.Errors)
			default:
				return skipValue(d)
			}
		})
	})
	// Drain malformed replies up to their delimiter so the next call still works.
	_, end := d.Token()
	_, _ = io.Copy(io.Discard, line)
	if err != nil || end != io.EOF || catalog.Markets == nil {
		call.reply <- rpcResult{err: errors.New("invalid plugin catalog")}
	} else {
		call.reply <- rpcResult{catalog: &catalog}
	}
	return true
}

func readMarket(d *json.Decoder, m *catalogMarket) error {
	return objectFields(d, func(key string) error {
		switch key {
		case "name":
			return d.Decode(&m.Name)
		case "path":
			return d.Decode(&m.Path)
		case "interface":
			return d.Decode(&m.UI)
		case "plugins":
			// Decode one summary at a time. Decoding the marketplace, even
			// into a typed struct, buffers the complete nested array.
			return arrayItems(d, func() error {
				var p catalogPlugin
				if err := d.Decode(&p); err != nil {
					return err
				}
				m.Plugins = append(m.Plugins, p)
				return nil
			})
		default:
			return skipValue(d)
		}
	})
}

func token(d *json.Decoder, want any) bool {
	t, err := d.Token()
	return err == nil && t == want
}

func objectFields(d *json.Decoder, field func(string) error) error {
	if !token(d, json.Delim('{')) {
		return errors.New("expected object")
	}
	for d.More() {
		k, err := d.Token()
		key, ok := k.(string)
		if err != nil || !ok {
			return errors.New("expected field name")
		}
		if err := field(key); err != nil {
			return err
		}
	}
	if !token(d, json.Delim('}')) {
		return errors.New("expected end of object")
	}
	return nil
}

func arrayItems(d *json.Decoder, item func() error) error {
	if !token(d, json.Delim('[')) {
		return errors.New("expected array")
	}
	for d.More() {
		if err := item(); err != nil {
			return err
		}
	}
	if !token(d, json.Delim(']')) {
		return errors.New("expected end of array")
	}
	return nil
}

func skipValue(d *json.Decoder) error {
	var ignored json.RawMessage
	return d.Decode(&ignored)
}
