"""Publish one built Android channel into a fresh checkout of the release branch.

version.json belongs to the build commit. published.json belongs to the latest
branch tip and only changes after GitHub reports all three signed APKs uploaded.
"""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

from publish_app_guide import FILES, write_index
from release_version import release


ROOT = Path(__file__).resolve().parents[1]
SUFFIXES = ("", "-chroot", "-x86_64")


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def apk_names(version):
    return [f"AntiGem-v{version}{suffix}.apk" for suffix in SUFFIXES]


def built_assets(output, version):
    assets = {}
    for name in apk_names(version):
        apk = output / name
        size = apk.stat().st_size
        if not size:
            raise ValueError(f"Empty APK: {name}")
        with apk.open("rb") as handle:
            digest = hashlib.file_digest(handle, "sha256").hexdigest()
        assets[name] = {"size": size, "sha256": digest}
    return assets


def published_entry(block, channel, metadata):
    version = block["version_name"]
    tag = "v" + version
    if (metadata.get("tag_name") != tag or metadata.get("draft") is not False
            or not metadata.get("published_at") or metadata.get("prerelease") != (channel != "stable")):
        raise ValueError(f"Expected a published {channel} release for {tag}")

    assets = {}
    for name in apk_names(version):
        matches = [a for a in metadata.get("assets", []) if a.get("name") == name]
        if len(matches) != 1:
            raise ValueError(f"Expected one release asset named {name}")
        asset = matches[0]
        size = asset.get("size")
        digest = asset.get("digest") or ""
        if (asset.get("state") != "uploaded" or type(size) is not int or size <= 0
                or not re.fullmatch(r"sha256:[0-9a-f]{64}", digest)):
            raise ValueError(f"Missing upload, size or SHA-256 for {name}")
        assets[name] = {"size": size, "sha256": digest.split(":")[1]}

    # The stable block sits at the root. Never copy unbuilt beta/alpha blocks into the feed.
    entry = {k: block[k] for k in ("version_code", "version_name", "changelog")}
    if channel == "stable":
        for key in ("min_supported_version_code", "is_critical"):
            if block.get(key) is not None:
                entry[key] = block[key]
    return {**entry, "published_at": metadata["published_at"], "assets": assets}


def verify_upload(block, channel, repository, expected):
    endpoint = f"repos/{repository}/releases/tags/v{block['version_name']}"
    # A release can become visible before all its assets and digests are visible.
    for delay in (0, 2, 4, 8, 16, 30):
        time.sleep(delay)
        try:
            metadata = json.loads(subprocess.check_output(["gh", "api", endpoint], timeout=30))
            entry = published_entry(block, channel, metadata)
            if entry["assets"] != expected:
                raise ValueError("Published APK sizes or checksums differ from this build")
            return entry
        except (ValueError, subprocess.SubprocessError) as error:
            print(f"{endpoint}: {error}", file=sys.stderr)
    raise RuntimeError("Could not confirm all release APKs. Keeping the previous update feed.")


def merge(feed, channel, entry):
    """Return None when another run has already published a newer release of this channel."""
    current = feed if channel == "stable" else feed.get(channel)
    if current is not None:
        if current["version_code"] > entry["version_code"]:
            return None
        if (current["version_code"] == entry["version_code"]
                and current["version_name"] != entry["version_name"]):
            raise ValueError(f"{channel} cannot reuse an existing version code")
    if channel == "stable":
        result = {**entry, **{k: feed[k] for k in ("beta", "alpha") if k in feed}}
    else:
        result = {**feed, channel: entry}
    release(result)  # Reject duplicate codes across channels, just like version.json.
    return result


def publish(target):
    block, channel = release(read(ROOT / "version.json"))
    if os.environ["RELEASE_TAG"] != "v" + block["version_name"] or os.environ["CHANNEL"] != channel:
        raise ValueError("Release inputs changed during the build")
    path = target / "published.json"
    feed = read(path)
    expected = built_assets(ROOT / "output", block["version_name"])
    entry = verify_upload(block, channel, os.environ["GITHUB_REPOSITORY"], expected)
    result = merge(feed, channel, entry)
    if result is None:
        print(f"Keeping the newer {channel} release already on the branch.")
        return

    path.write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    # A later release of another channel already includes this commit in its history.
    if release(result)[0]["version_code"] == entry["version_code"]:
        shutil.copyfile(ROOT / "CHANGELOG.md", target / "CHANGELOG.md")
    for name in FILES:
        relative = Path("app-guide") / channel / name
        (target / relative).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / relative, target / relative)
    write_index(target / "app-guide")


if __name__ == "__main__":
    publish(Path(sys.argv[1]))
