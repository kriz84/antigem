#!/usr/bin/env python3
"""Exercise the Android controller in a disposable tree without su or host mounts."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
CONTROL = ROOT / "app/src/main/assets/droidspaces/control.sh"
SOURCE = ROOT / "scripts/droidspaces"
HASHES = "SHA256SUMS"


class EngineControllerTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.parent = self.root / "antigem"
        self.base = self.parent / "droidspaces"
        self.modules = self.root / "modules"
        self.module = self.modules / "antigem_droidspaces"
        self.projects = self.root / "old/home/ubuntu/projects"
        self.projects.mkdir(parents=True)
        self.modules.mkdir(mode=0o700)
        self.assets = self.root / "assets"
        self.assets.mkdir()
        for name in ("module.prop", "service.sh"):
            shutil.copyfile(SOURCE / name, self.assets / name)
        for name in ("rootfs_jail.sh", "post_extract_fixes.sh", "validate_rootfs.sh", "sparsemgr.sh"):
            (self.assets / name).write_text("#!/bin/sh\nexit 1\n")
        (self.assets / "busybox").write_text("""#!/bin/sh
case "$1" in
    --list) echo idshift ;;
    mv) shift; exec mv "$@" ;;
    *) exit 30 ;;
esac
""")
        (self.assets / "droidspaces").write_text("""#!/bin/sh
case "$*" in
    --version) echo v7.6.0 ;;
    mode) if [ -f "$(dirname "$0")/started" ]; then echo daemon; else echo "${TEST_MODE:-direct}"; fi ;;
    daemon) touch "$(dirname "$0")/started" ;;
    '--json show') echo "${TEST_SHOW}" ;;
    '--json check') echo '{"requirements_met":0,"version":"7.6.0"}' ;;
    *) exit 31 ;;
esac
""")
        self.digest = self.sign()
        self.service = (SOURCE / "service.sh").read_text().replace("/data/local/antigem", str(self.parent))
        self.service = self.service.replace("/system/bin:/system/xbin", "/usr/bin:/bin").replace("0:7", f"{os.getuid()}:7")
        self.controller = CONTROL.read_text().replace("/data/local/antigem", str(self.parent))
        self.controller = self.controller.replace("/data/adb/modules", str(self.modules))
        self.controller = self.controller.replace("/system/bin:/system/xbin", "/usr/bin:/bin")
        self.controller = self.controller.replace("0:7", f"{os.getuid()}:7")
        self.assertNotIn("/data/", self.controller)

    def sign(self):
        text = "".join(f"{hashlib.sha256(f.read_bytes()).hexdigest()}  {f.name}\n"
                       for f in sorted(self.assets.iterdir()) if f.name != HASHES)
        (self.assets / HASHES).write_text(text)
        return hashlib.sha256(text.encode()).hexdigest()

    def control(self, action, code=0, expected="", destination="", reviewed=None, **env):
        def checksum(file):
            return hashlib.sha256((self.assets / file).read_bytes()).hexdigest()
        script = 'set -- --library "$@"\n' + self.service + '\nshift\n' + self.controller
        args = ["/bin/sh", "-c", script, "control", action, self.digest,
                str(self.assets), str(self.projects), str(os.getuid()), expected, destination,
                checksum("service.sh"), checksum("module.prop"), reviewed or env.get("TEST_MODE", "direct")]
        result = subprocess.run(args, text=True, capture_output=True, timeout=10,
                                env={"TEST_SHOW": '{"total":1,"running":[]}', **env})
        self.assertEqual(code, result.returncode, result.stderr + result.stdout)
        return result.stdout.splitlines()

    def test_explicit_deployment_and_separate_module(self):
        self.control("status", 44)
        self.assertFalse(self.parent.exists())
        self.control("module", 44)
        self.assertEqual(self.control("deploy")[:4], ["v7.6.0", "direct", "absent", "projects"])
        self.assertFalse(self.module.exists())
        self.assertEqual(len(self.control("status")), 4)
        self.assertIn('"requirements_met":0', self.control("probe")[4])
        self.assertEqual(self.control("module")[2], "installed")
        self.assertEqual(set(p.name for p in self.module.iterdir()), {"module.prop", "service.sh"})
        self.assertEqual((self.module / "service.sh").read_bytes(), (SOURCE / "service.sh").read_bytes())
        self.assertTrue(os.access(self.module / "service.sh", os.X_OK))
        self.assertEqual((self.module / "module.prop").read_text().splitlines()[0], "id=antigem_droidspaces")
        (self.module / "disable").touch()
        self.assertEqual(self.control("status")[2], "disabled")
        self.control("module", 46)
        self.assertTrue((self.module / "disable").exists())

    def test_foreign_module_is_untouched(self):
        self.module.mkdir(mode=0o755)
        original = self.module / "module.prop"
        original.write_text("someone else's module")
        self.assertEqual(self.control("deploy")[2], "conflict")
        self.control("module", 46)
        self.assertEqual(original.read_text(), "someone else's module")

    def test_only_reviewed_legacy_module_can_upgrade_or_resume(self):
        self.control("deploy")
        self.module.mkdir(mode=0o755)
        prop = self.module / "module.prop"
        script = self.module / "service.sh"
        # Substitute fixture fingerprints for the pinned 1.0 pair only in this test.
        original = {prop: b"old metadata", script: b"old script"}
        for path, digest in zip(original, (
            "d0acf0fb3568fef2e778676912195183955e168506964aa70527be9bcc8849a4",
            "d8aef39a4e1f5b6f179a7acd37dfea52925f8bfd161fba1cde8c9b8bd586d95a",
        )):
            path.write_bytes(original[path])
            self.controller = self.controller.replace(digest, hashlib.sha256(original[path]).hexdigest())
        self.assertEqual("legacy", self.control("inspect")[2])
        self.assertEqual("installed", self.control("module")[2])
        self.assertEqual((self.assets / "service.sh").read_bytes(), script.read_bytes())
        # Power loss after replacing the service but before replacing module.prop.
        prop.write_bytes(original[prop])
        self.assertEqual("legacy", self.control("inspect")[2])
        self.assertEqual("installed", self.control("module")[2])
        self.assertEqual((self.assets / "module.prop").read_bytes(), prop.read_bytes())
        prop.write_bytes(original[prop])
        script.write_bytes(b"locally modified")
        self.assertEqual("conflict", self.control("inspect")[2])
        self.control("module", 46)
        self.assertEqual(b"locally modified", script.read_bytes())

    def test_wrong_owner_and_linked_project_folders_are_not_accepted(self):
        self.control("deploy")
        self.projects.rmdir()
        self.projects.symlink_to(self.root)
        self.assertEqual(self.control("status")[3], "unavailable")
        self.projects.unlink()
        self.projects.mkdir()
        self.controller = self.controller.replace("owner=$5", "owner=99999999")
        self.assertEqual(self.control("status")[3], "unavailable")

    def test_reject_foreign_engine_or_symlink(self):
        self.parent.mkdir(mode=0o700)
        self.base.symlink_to(self.projects)
        self.control("deploy", 46)
        self.assertEqual(list(self.projects.iterdir()), [])
        self.base.unlink()
        self.base.mkdir(mode=0o700)
        self.control("deploy", 46)
        self.assertEqual(list(self.base.iterdir()), [])

    def test_bad_copy_and_changed_manifest_never_become_executable(self):
        (self.assets / "droidspaces").write_text("#!/bin/sh\nexit 99\n")
        self.control("deploy", 46)
        self.assertEqual(list((self.base / "releases").iterdir()), [])
        self.sign()
        self.control("deploy", 46)
        self.assertFalse((self.base / "bin").is_symlink())

    def test_recheck_on_status_and_before_boot_install(self):
        self.control("deploy")
        (self.base / "bin/service.sh").write_text("changed")
        self.control("status", 46)
        self.control("module", 46)
        self.assertFalse(self.module.exists())

    def test_update_changes_one_link_and_preserves_installed_containers(self):
        self.control("deploy")
        old = (self.base / "bin").resolve()
        config = self.base / "Containers/user-config"
        config.write_text("saved")
        (self.assets / "validate_rootfs.sh").write_text("# updated\n")
        self.digest = self.sign()
        self.control("status", 47)
        self.control("deploy", 48, TEST_MODE="daemon")
        self.control("deploy", 48, TEST_SHOW='{"total":1,"running":[{"pid":88}]}')
        self.assertEqual((self.base / "bin").resolve(), old)
        self.control("deploy")
        self.assertEqual((self.base / "bin").resolve().name, self.digest)
        self.assertEqual(config.read_text(), "saved")
        self.assertTrue(old.exists())

    def update_fixture(self):
        old = self.digest
        (self.assets / "validate_rootfs.sh").write_text("# new release\n")
        self.digest = self.sign()
        return old

    def fake_daemon(self):
        # Represent the PID namespace in the private fixture, never touch /proc.
        self.service = self.service.replace('/proc/$pid/exe', '$base/proc/$pid/exe')
        exe = self.base / "proc/42/exe"
        exe.parent.mkdir(parents=True)
        exe.symlink_to(self.base / "bin/droidspaces")
        (self.base / "droidspacesd.pid").write_text("42\n")

    def boot(self, expected=0, **env):
        result = subprocess.run(["/bin/sh", "-c", self.service], text=True, capture_output=True,
                                timeout=12, env={"TEST_SHOW": '{"total":0,"running":[]}', **env})
        self.assertEqual(expected, result.returncode, result.stderr + result.stdout)
        return (self.base / ".boot-status").read_text().split()[2]

    def test_direct_rollback_only_to_previous_verified_package(self):
        self.control("deploy")
        old = self.update_fixture()
        self.control("update", expected=old, destination=self.digest)
        self.control("rollback", 45, expected=old, destination=self.digest)
        self.control("rollback", 45, expected=self.digest, destination="c" * 64)
        self.control("rollback", 48, expected=self.digest, destination=old, TEST_SHOW='{"running":[]} unrelated')
        self.control("rollback", expected=self.digest, destination=old)
        self.assertEqual(old, (self.base / "bin").resolve().name)
        self.control("update", expected=old, destination=self.digest)
        (self.base / "releases" / old / "module.prop").write_text("bad")
        self.control("rollback", 46, expected=self.digest, destination=old)
        self.assertEqual(self.digest, (self.base / "bin").resolve().name)

    def test_staged_switch_can_be_cancelled_before_boot_and_restored_after(self):
        self.control("deploy")
        self.control("module")
        self.fake_daemon()
        old = self.update_fixture()
        args = dict(expected=old, destination=self.digest, TEST_MODE="daemon")
        self.control("update", 45, reviewed="direct", **args)
        self.control("update", 48, TEST_SHOW='{"total":1,"running":[{}]}', **args)
        self.assertFalse((self.base / ".pending").exists())
        self.control("update", **args)
        self.assertEqual(old, (self.base / "bin").resolve().name)
        self.control("cancel", 45, expected=old, destination="b" * 64)
        self.control("cancel", **args)
        self.assertFalse((self.base / ".pending").exists())
        self.control("update", **args)
        self.assertEqual("ready", self.boot())
        self.assertEqual(self.digest, (self.base / "bin").resolve().name)
        self.assertFalse((self.base / ".pending").exists())
        state = self.control("inspect", TEST_MODE="daemon")[-1].split()
        self.assertEqual(["release", self.digest, old, "-", "ready"], state[:5])
        self.control("rollback", expected=self.digest, destination=old, TEST_MODE="daemon")
        self.control("status", 47, TEST_MODE="daemon")
        self.assertEqual("ready", self.boot())  # second invocation while the daemon still runs
        self.assertEqual(self.digest, (self.base / "bin").resolve().name)
        (self.base / "bin/started").unlink()  # a real reboot ends the previous daemon
        self.assertEqual("ready", self.boot())
        self.assertEqual(old, (self.base / "bin").resolve().name)
        self.assertEqual([], list((self.base / "Containers").iterdir()))

    def test_corrupt_pending_keeps_previous_release_at_boot(self):
        self.control("deploy")
        self.control("module")
        self.fake_daemon()
        old = self.update_fixture()
        self.control("update", expected=old, destination=self.digest, TEST_MODE="daemon")
        (self.base / "releases" / self.digest / "busybox").write_text("broken")
        self.assertEqual("deferred", self.boot())
        self.assertEqual(old, (self.base / "bin").resolve().name)

    def test_existing_daemon_must_still_answer_at_boot(self):
        self.control("deploy")
        self.fake_daemon()
        self.assertEqual("failed", self.boot(1, TEST_MODE="daemon", TEST_SHOW='{"total":'))
        self.assertEqual("ready", self.boot(TEST_MODE="daemon", TEST_SHOW='{"total":1,"running":[{}]}'))
        self.assertFalse((self.base / "bin/started").exists())

    def test_disabled_module_and_foreign_pid_cannot_queue(self):
        self.control("deploy")
        self.control("module")
        self.fake_daemon()
        old = self.update_fixture()
        args = dict(expected=old, destination=self.digest, TEST_MODE="daemon")
        (self.module / "disable").touch()
        self.control("update", 48, **args)
        self.assertTrue((self.module / "disable").exists())
        (self.module / "disable").unlink()
        (self.base / "droidspacesd.pid").write_text("2\n")
        self.control("update", 48, **args)
        self.control("inspect", 46, TEST_MODE="daemon")
        self.assertFalse((self.base / ".pending").exists())
        self.assertEqual(old, (self.base / "bin").resolve().name)

    def test_busy_container_directory_prevents_changes(self):
        import fcntl
        self.control("deploy")
        old = self.update_fixture()
        fd = os.open(self.base / "Containers", os.O_RDONLY)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            self.control("update", 48, expected=old, destination=self.digest)
        finally:
            os.close(fd)
        self.assertEqual(old, (self.base / "bin").resolve().name)

    def test_module_only_launches_the_engine(self):
        text = (SOURCE / "service.sh").read_text()
        self.assertIn('"$base/bin/droidspaces" daemon', text)
        self.assertNotIn('droidspaces" start', text)
        self.assertNotIn("/data/local/Droidspaces", text)
        self.assertNotIn("setenforce", text)


if __name__ == "__main__":
    unittest.main()
