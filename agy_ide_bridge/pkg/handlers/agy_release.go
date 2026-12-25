package handlers

import (
	"context"
	"encoding/json"
	"runtime"
	"strings"

	"gemini-server/pkg/cliutil"
	"gemini-server/pkg/hub"
)

func (h *Handler) CheckAgyRelease(ctx context.Context) cliutil.Release {
	bin := h.agyPath()
	if !agyInstalled(bin) {
		return cliutil.Release{State: "absent"}
	}
	if !cliutil.SamePath(bin, hub.InstallerAgyPath()) {
		return cliutil.Release{State: "external"}
	}
	platform := runtime.GOOS + "_" + runtime.GOARCH
	if hub.UsesAgyLinuxBuild() {
		platform = "linux_amd64"
	}
	const base = "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/"
	data, err := cliutil.ReleaseData(ctx, base+platform+".json", 64<<10)
	var manifest struct{ Version, URL, SHA512 string }
	if err != nil || json.Unmarshal(data, &manifest) != nil || !strings.HasPrefix(manifest.URL, "https://") || manifest.SHA512 == "" {
		return cliutil.Release{State: "failed"}
	}
	return cliutil.Versions(agyVersion(bin), manifest.Version)
}
