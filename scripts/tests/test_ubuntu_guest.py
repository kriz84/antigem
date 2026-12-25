#!/usr/bin/env python3
"""Check the real installer transaction with a fake jail and no mounts, root or ownership changes."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = Path(__file__).resolve().parents[2] / "app/src/main/assets/droidspaces/ubuntu.sh"


class GuestInstallerTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.target = self.root / "engine"
        (self.target / "Containers").mkdir(parents=True)
        self.guest = self.target / "Containers/ubuntu-2404"
        self.projects = self.root / "old/home/ubuntu/projects"
        self.projects.mkdir(parents=True)
        (self.projects / "Android").mkdir()
        (self.projects / "another").mkdir()
        self.original = self.projects / "another/work.txt"
        self.original.write_text("unchanged")
        self.bind = f"{self.projects}:/home/ubuntu/projects:rw:owner=1000"
        self.archive = self.root / "guest file.tar.xz"
        self.archive.write_bytes(b"fixture")
        self.expected = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        self.trace = self.root / "log"
        self.bin = self.target / "bin"
        self.bin.mkdir()
        (self.bin / "post_extract_fixes.sh").write_text("exit 66")
        (self.bin / "validate_rootfs.sh").write_text('echo validated >> "$LOG"\n')
        (self.bin / "rootfs_jail.sh").write_text("""set -eu
[ -d "$1" ] || exit 1
echo "jail $2" >> "$LOG"
if [ "${5-}" = fixes ]; then printf '%s' "$8" > "$BASE/zone"; fi
[ "${FAIL:-}" != "$2" ] || exit 1
""")
        bb = self.bin / "busybox"
        bb.write_text("""#!/bin/sh
set -eu
case "$1" in
    idshift)
        [ "$2" = 1024000000 ] && [ -d "$3" ] || exit 1
        case "$3" in "$BASE"/.ubuntu.*/rootfs) ;; *) exit 1 ;; esac
        echo shifted >> "$LOG"
        [ "${FAIL:-}" != shift ] || exit 1 ;;
    stat)
        if [ "$3" = %u ] && [ -n "${FAKE_OWNER:-}" ]; then echo "$FAKE_OWNER"
        elif [ "$3" = %a ] && [ "$4" = "$BASE/.." ]; then echo 755
        else exec "$@"; fi ;;
    chown|chmod)
        [ "$3" = "$BASE" ] && [ "$4" = "$BASE/Containers" ] || exit 1
        case "$5" in "$BASE"/.ubuntu.*) ;; *) exit 1 ;; esac
        echo "$1 $2" >> "$LOG" ;;
    awk|dd|readlink|mkdir|mktemp|sha256sum|rm|cat|mv) exec "$@" ;;
    *) exit 98 ;;
esac
""")
        bb.chmod(0o700)
        self.tool = self.bin / "guestctl"
        self.tool.write_text("""#!/bin/sh
set -eu
[ "$1" = publish ] && [ "$3" = fixture ] || exit 46
[ "${FAIL:-}" != publish ] || exit 55
stage=$BASE/$2
name=$(sed -n 's/^name=//p' "$stage/container.config")
mv -T "$stage" "$BASE/Containers/$name"
""")
        self.tool.chmod(0o700)
        self.script = SOURCE.read_text().replace("/data/local/antigem/droidspaces", str(self.target))
        self.script = self.script.replace("/storage/emulated/0", str(self.root / "android"))

    def run_setup(self, fail="", code=0, mode="isolated", fake_owner="", name="ubuntu-2404",
                  system="ubuntu-24.04", size="7", compression="xz", disk="0", share=True):
        source = (self.projects, fake_owner or str(os.getuid()), self.bind) if share else ("", "", "")
        result = subprocess.run(["/bin/sh", "-c", self.script, "guest", self.bin, self.archive,
                                 self.expected, source[0], source[1], disk, source[2], mode,
                                 name, system, size, compression, self.tool, "fixture"],
                                env={"PATH": "/usr/bin:/bin", "FAIL": fail, "FAKE_OWNER": fake_owner,
                                     "LOG": str(self.trace),
                                     "BASE": str(self.target)}, timeout=10, text=True, capture_output=True)
        self.assertEqual(code, result.returncode, result.stderr)
        self.assertEqual([], list(self.target.glob(".ubuntu.*")))
        self.assertEqual("unchanged", self.original.read_text())

    def test_only_guest_shifted_and_no_start(self):
        (self.root / "android").mkdir()
        self.run_setup()
        self.assertEqual(self.trace.read_text().splitlines(),
                         ["validated", "jail tar", "jail ash", "jail ash", "shifted",
                          "chown 0:1024000000", "chmod 710"])
        config = dict(row.split("=", 1) for row in (self.guest / "container.config").read_text().splitlines())
        self.assertEqual(config["rootfs_path"], str(self.guest / "rootfs"))
        self.assertEqual(config["net_mode"], "nat")
        self.assertEqual(config["unprivileged"], "1")
        self.assertEqual(config["run_at_boot"], "0")
        self.assertEqual(config["selinux_permissive"], "0")
        self.assertEqual(config["bind_mounts"], f"{self.bind},{self.root}/android:/sdcard:ro")
        self.assertEqual((self.guest / ".antigem-projects").read_text().splitlines(),
                         [str(self.projects), str(os.getuid()), "1"])
        self.run_setup(code=46)

    def test_only_a_valid_phone_timezone_reaches_the_linux_jail(self):
        source = self.script
        for i, value in enumerate(("Europe/Vienna", "Etc/GMT+1", "/etc/passwd", "../etc", "a//b", "two words", "")):
            with self.subTest(zone=value):
                self.script = source.replace("getprop persist.sys.timezone", f"printf '%s' '{value}'")
                self.run_setup(name=f"tz-test-{i}")
                self.assertEqual(value if i < 2 else "", (self.target / "zone").read_text())

    def test_bad_digest_cannot_reach_jail(self):
        self.archive.write_bytes(b"wrong data")
        self.run_setup(code=50)
        self.assertFalse(self.trace.exists())
        self.assertFalse(self.guest.exists())

    def test_jail_only_calls_explicit_applets(self):
        # The bundled ash has no [ or echo builtins. The jail deliberately has no PATH tools.
        router, setup = self.script.split("jail ash -c '\n")[1:]
        router = router.split("\n    ' router", 1)[0]
        setup = setup.split("\n' setup", 1)[0]
        self.assertIn("/sbin/procd", router)
        self.assertIn("/etc/rc.d/S*dropbear /etc/rc.d/S*uhttpd", router)
        self.assertIn('"$b" test -x /usr/lib/systemd/systemd', setup)
        self.assertIn('"$b" echo "$login:x:', setup)
        for line in router.splitlines() + setup.splitlines():
            command = line.strip()
            if command and not command.startswith("#"):
                self.assertTrue(command.startswith(('set ', 'b=', 'account=', 'login=', 'home=', '"$b" ', 'if "$b" ', 'for ', 'done', 'fi')),
                                command)
                self.assertNotRegex(command, r'(?:&&|\|\|)\s+(?!exit |"\$b" )')

    def test_router_rejects_an_unpinned_archive_before_extraction(self):
        self.run_setup(system="openwrt-24.10", code=50)
        self.assertFalse(self.trace.exists())
        self.run_setup(system="openwrt-25.12", code=46)
        self.assertFalse(self.trace.exists())

    def test_router_only_publishes_an_isolated_guest_without_android_shares(self):
        # Exercise the actual policy with our tiny fake archive in place of the pinned bytes.
        self.script = self.script.replace(
            "4289f44b25b25dc03ea26380ddab07bbdb79aa3e55be0d0e55b8df7cc9212115", self.expected
        ).replace('"$bytes" = 3003596', '"$bytes" = 7')
        (self.root / "android").mkdir()
        router = dict(system="openwrt-24.10", name="router-test")
        self.run_setup(**router, code=49)
        self.run_setup(**router, share=False, mode="privileged", code=49)
        self.assertFalse(self.trace.exists())
        self.script = self.script.replace("getprop persist.sys.timezone", "printf '%s' Europe/Vienna")
        self.run_setup(**router, share=False)
        self.assertEqual("", (self.target / "zone").read_text())
        guest = self.target / "Containers/router-test"
        self.assertEqual((guest / ".antigem-projects").read_text(), "router\n")
        self.assertEqual((guest / ".antigem-system").read_text(), "openwrt-24.10\n")
        config = dict(row.split("=", 1) for row in (guest / "container.config").read_text().splitlines())
        self.assertEqual(config["unprivileged"], "1")
        self.assertEqual(config["net_mode"], "nat")
        self.assertEqual(config["bind_mounts"], "")
        self.assertEqual(config["run_at_boot"], "0")
        self.assertIn("shifted", self.trace.read_text())
        self.run_setup(**router, share=False, code=46)

    def test_interrupted_setup_not_published(self):
        for fail, code in (("tar", 52), ("ash", 52), ("shift", 53), ("publish", 55)):
            self.run_setup(fail, code)
            self.assertFalse(self.guest.exists())

    def test_second_guest_has_own_identity_and_workspace(self):
        self.run_setup()
        original = (self.guest / "container.config").read_bytes()
        self.bind = self.bind.replace("/home/ubuntu/projects:rw", "/home/debian/projects:rw")
        self.run_setup(name="lab-2", system="debian-13", compression="gz")
        sibling = self.target / "Containers/lab-2"
        self.assertEqual((sibling / ".antigem-system").read_text(), "debian-13\n")
        config = (sibling / "container.config").read_text().splitlines()
        self.assertIn("name=lab-2", config)
        self.assertIn("hostname=lab-2", config)
        self.assertIn("rootfs_path=" + str(sibling / "rootfs"), config)
        self.assertIn("bind_mounts=" + self.bind, config)
        self.assertEqual((self.guest / "container.config").read_bytes(), original)
        self.run_setup(name="lab-2", system="debian-13", code=46)

    def test_copy_block_count_at_android_signed_overflow_boundary(self):
        rounding = self.script.split('case "$format"', 1)[0] + 'printf "%s" "$blocks"'
        for size, blocks in [(1, 1), (65536, 1), (65537, 2), (2147483647, 32768),
                             (2147483648, 32768), (2147483649, None), (9999999999, None)]:
            p = subprocess.run(["/bin/sh", "-c", rounding, "guest", self.bin, self.archive,
                                self.expected, self.projects, "10459", "16", self.bind, "isolated",
                                "lab", "ubuntu-24.04", str(size), "xz"],
                               timeout=5, text=True, capture_output=True)
            self.assertEqual(p.returncode, 50 if blocks is None else 0, p.stderr)
            if blocks is not None:
                self.assertEqual(p.stdout, str(blocks))

    def test_invalid_archive_parameters_and_paths_do_not_reach_jail(self):
        for name in ("", "a" * 33, "..", "-other", "../projects", "bad name", "bad\nname", "a-", "a;echo"):
            self.run_setup(name=name, code=46)
        for value in ("", "00", "04", "3", "-1", "513", "4294967304", "4G", "8;false"):
            self.run_setup(disk=value, code=46)
        self.run_setup(system="ubuntu-99", code=46)
        self.run_setup(compression="zip", code=50)
        for size in ("0", "7x", "009", "1", "2147483649"):
            self.run_setup(size=size, code=50)
        self.assertFalse(self.trace.exists())
        self.assertFalse(self.guest.exists())

    def test_refuse_subfolder_instead_of_entire_workspace(self):
        self.bind = self.bind.replace("projects:", "projects/Android:", 1)
        self.run_setup(code=49)
        self.assertFalse(self.trace.exists())
        self.assertFalse(self.guest.exists())

    def test_bad_mode_does_not_fall_back_to_privileged(self):
        self.run_setup(code=46, mode="something-else")
        self.assertFalse(self.trace.exists())
        self.assertFalse(self.guest.exists())

    def test_explicit_privileged_mode_uses_app_uid_without_shifting(self):
        self.bind = f"{self.projects}:/home/ubuntu/projects:rw"
        self.run_setup(code=49, mode="privileged", fake_owner="1000")
        self.run_setup(mode="privileged", fake_owner="10459")
        config = (self.guest / "container.config").read_text().splitlines()
        self.assertIn("unprivileged=0", config)
        self.assertIn(f"bind_mounts={self.bind}", config)
        self.assertIn("net_mode=nat", config)
        self.assertNotIn("shifted", self.trace.read_text())
        self.assertEqual((self.guest / ".antigem-projects").read_text().splitlines(),
                         [str(self.projects), "10459", "0"])


if __name__ == "__main__":
    unittest.main()
