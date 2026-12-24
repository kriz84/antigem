"""Publish only the verified pairs selected by a manual GitHub or Gitea run."""
import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
from urllib.parse import quote, urlsplit

from assets import engine_name


def request(method, path, data):
    server = urlsplit(os.environ["SERVER"])
    repo = os.environ["REPO"]
    token = os.environ["API_TOKEN"]
    if server.scheme not in ("https", "http") or not server.hostname or not token or len(repo.split("/")) != 2:
        raise ValueError("Check Gitea's server URL, repository and job token")
    api = f"{server.path.rstrip('/')}/api/v1/repos/{quote(repo)}/releases"
    connection = http.client.HTTPSConnection if server.scheme == "https" else http.client.HTTPConnection
    conn = connection(server.hostname, server.port, timeout=300)
    headers = {"Authorization": f"token {token}", "Content-Type": "application/json"}
    if isinstance(data, Path):
        boundary = secrets.token_hex(24)
        headers["Content-Type"] = "multipart/form-data; boundary=" + boundary
        head = (f'--{boundary}\r\nContent-Disposition: form-data; name="attachment"; filename="{data.name}"\r\n'
                'Content-Type: application/octet-stream\r\n\r\n').encode()
        tail = f"\r\n--{boundary}--\r\n".encode()
        headers["Content-Length"] = str(len(head) + data.stat().st_size + len(tail))

        def stream():
            yield head
            with data.open("rb") as file:
                while chunk := file.read(1024 * 1024):
                    yield chunk
            yield tail

        body = stream()
    else:
        body = json.dumps(data).encode()
    try:
        # Never forward a job token on a redirect.
        conn.request(method, api + path, body=body, headers=headers)
        response = conn.getresponse()
        if response.status not in (200, 201):
            raise RuntimeError(f"Gitea {method} {path} returned HTTP {response.status}")
        return json.load(response)
    finally:
        conn.close()


def files_for(directory, version, variants, *, prepare=True):
    names = [engine_name()]
    for variant in variants:
        suffix = f"{version}-{variant}-arm64"
        names.extend((f"AntiGem-{suffix}.apk", f"Termux-X11-{suffix}.apk", f"termux-x11-{suffix}.deb",
                      f"AntiGem-{variant}-guide.zip"))
        if variant == "release":
            names.append("AntiGem-release-arm64-mapping.zip")
    files = [directory / name for name in names]
    lines = []
    for file in files:
        if file.is_symlink() or not file.is_file() or file.stat().st_size == 0:
            raise ValueError("Missing or invalid build output " + file.name)
        digest = hashlib.sha256()
        with file.open("rb") as source:
            while chunk := source.read(1024 * 1024):
                digest.update(chunk)
        lines.append(f"{digest.hexdigest()}  {file.name}\n")
    checksums = directory / "SHA256SUMS"
    if prepare:
        with checksums.open("x", encoding="ascii") as output:
            output.writelines(lines)
    elif checksums.is_symlink() or checksums.read_text(encoding="ascii") != "".join(lines):
        raise ValueError("Build outputs changed after verification")
    return files + [checksums]


def publish_github(tag, revision, title, notes, files):
    def gh(*args):
        return subprocess.check_output(["gh", "release", *args, "--repo", os.environ["REPO"]], text=True)
    gh("create", tag, "--target", revision, "--draft", "--prerelease", "--latest=false",
       "--title", title, "--notes", notes)
    gh("upload", tag, *(str(f) for f in files))
    draft = json.loads(gh("view", tag, "--json", "tagName,isDraft,assets"))
    received = {item["name"]: item["size"] for item in draft["assets"]}
    if not draft["isDraft"] or draft["tagName"] != tag or received != {f.name: f.stat().st_size for f in files}:
        raise ValueError("Check the GitHub draft uploads")
    gh("edit", tag, "--draft=false", "--prerelease", "--latest=false")
    print("Published", tag)


def publish(tag, revision, title, notes, files):
    release = request("POST", "", dict(tag_name=tag, target_commitish=revision, name=title,
                                       body=notes, draft=True, prerelease=True))
    number = int(release["id"])
    if not release.get("draft") or release["tag_name"] != tag:
        raise ValueError("Gitea did not create the expected draft")
    print(f"Draft #{number} for {tag}", flush=True)
    for file in files:
        result = request("POST", f"/{number}/assets?name={quote(file.name)}", file)
        if result.get("name") != file.name or result.get("size") != file.stat().st_size:
            raise ValueError("Check the draft upload of " + file.name)
        print("Uploaded", file.name, flush=True)
    result = request("PATCH", f"/{number}", {"draft": False})
    if result.get("draft") is not False:
        raise ValueError("Gitea did not publish the draft")
    print("Published", result.get("html_url", tag))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "github", "gitea"))
    action = parser.parse_args().action
    selected = os.environ["VARIANT"]
    variants = {"debug": ["debug"], "release": ["release"], "both": ["debug", "release"],
                "verify": ["debug", "release"]}[selected]
    if selected == "verify" and action != "prepare":
        raise ValueError("Never publish disposable signatures")
    version = subprocess.check_output(["python3", "scripts/release_version.py", "name"], text=True).strip()
    if not re.fullmatch(r"[a-zA-Z0-9._-]+", version):
        raise ValueError("Invalid version")
    files = files_for(Path(os.environ["BUILD_ROOT"]) / "dist", version, variants, prepare=action == "prepare")
    if action == "prepare":
        print(files[-1].read_text(), end="")
        return
    revision, run = os.environ["REVISION"], os.environ["RUN_ID"]
    if not re.fullmatch(r"[0-9a-f]{40}", revision) or not run.isdigit():
        raise ValueError("Invalid commit or run ID")
    if subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() != revision:
        raise ValueError("Workflow requested another commit")
    tag = f"dev-v{version}-{revision[:8]}-{run}"
    title = f"AntiGem Dev {version} · {' + '.join(variants)} · {revision[:8]}"
    packages = "\n".join(f"- {v.capitalize()} · `{os.environ[v.upper() + '_ID']}`" for v in variants)
    changes = subprocess.check_output(["python3", "scripts/changelog_dev.py", "--version", version], text=True)
    notes = ("ARM64 · Ubuntu chroot · Droidspaces · X11 · Network Interceptor\n\n" + packages +
             "\n\nInstall the matching AntiGem APK. It includes both X11 files and the Network Interceptor engine. "
             "The separate engine download is optional.\n\n" + changes)
    uploader = publish_github if action == "github" else publish
    uploader(tag, revision, title, notes, files)


if __name__ == "__main__":
    main()
