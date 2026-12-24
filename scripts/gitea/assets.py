"""Verify what is actually inside the ARM64 fork APK before a release can be created."""
import hashlib
import json
import lzma
from pathlib import Path
import re
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
GUIDE = ("SKILL.md", "references/settings.md", "references/app.md")
REQUIRED = ("assets/bin/am.apk", "lib/arm64-v8a/libtermux.so", "assets/bin/agy_ide_bridge.xz",
            "assets/bin/agy_ide_bridge_linux.xz", "assets/android-dev-setup/android-setup.sh",
            "assets/i18n/de.json", "assets/bin/netcap.sha256", "assets/bin/netcap.xz")


def engine_name():
    version = json.loads((ROOT / "netcap/release.json").read_text())["version"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Invalid Network Interceptor version")
    return f"netcap-{version}-android-arm64.xz"


def inspect(apk, directory):
    engine = (directory / "netcap").read_bytes()
    if engine[:6] != b"\x7fELF\x02\x01" or engine[18:20] != b"\xb7\x00":
        raise ValueError("Expected an ARM64 Network Interceptor")
    archive = (directory / "dist" / engine_name()).read_bytes()
    if lzma.decompress(archive) != engine:
        raise ValueError("Network Interceptor download differs from the build")
    with zipfile.ZipFile(apk) as jar:
        for path in REQUIRED:
            if jar.getinfo(path).file_size == 0:
                raise ValueError("Empty file in the APK: " + path)
        if jar.read("assets/bin/netcap.xz") != archive:
            raise ValueError("Network Interceptor download and APK differ")
        if jar.read("assets/bin/netcap.sha256").decode().strip() != hashlib.sha256(engine).hexdigest():
            raise ValueError("Invalid Network Interceptor executable checksum")
        pages = {name: jar.read("assets/skills/antigem/" + name) for name in GUIDE}
        if not all(page.strip() for page in pages.values()):
            raise ValueError("Incomplete /antigem guide")
        return pages


def collect(apk, directory, variant):
    if variant not in ("debug", "release"):
        raise ValueError("Invalid build variant")
    pages = inspect(apk, directory)
    if variant == "release":
        mapping = ROOT / "app/build/outputs/mapping/release/mapping.txt"
        if mapping.stat().st_size == 0:
            raise ValueError("Empty R8 mapping")
        with zipfile.ZipFile(directory / "dist/AntiGem-release-arm64-mapping.zip", "x", zipfile.ZIP_DEFLATED) as out:
            out.write(mapping, "mapping.txt")
    with zipfile.ZipFile(directory / f"dist/AntiGem-{variant}-guide.zip", "x", zipfile.ZIP_DEFLATED) as out:
        for name, page in pages.items():
            out.writestr(name, page)
    print("Verified", variant, "Termux, bridges, build scripts, German pack, /antigem guide and", engine_name())


if __name__ == "__main__":
    collect(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3])
