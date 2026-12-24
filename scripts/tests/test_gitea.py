"""Exercise draft publication offline. No credentials, APK builds or network required."""
import hashlib
import io
import lzma
import zipfile
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "gitea"))
sys.path.insert(0, str(Path(__file__).resolve().parent))
import assets
import publish
from test_x11_pair import shortcut_paths


class ShortcutTest(unittest.TestCase):
    manifest = """E: meta-data (line=70)
        A: android:name(0x01010003)="android.app.shortcuts"
        A: android:resource(0x01010025)=@0x7f120002
      E: meta-data (line=71)
        A: android:name(0x01010003)="other"
        A: android:resource(0x01010025)=@0x7f120003"""
    table = """resource 0x7f120002 xml/lorie_shortcuts
      () (file) res/Xn.xml type=XML
      (de) (file) res/4e.xml type=XML
    resource 0x7f120003 xml/preferences
      () (file) res/xml/lorie_shortcuts.xml type=XML"""

    def test_follow_actual_shortcuts_in_all_configurations(self):
        self.assertEqual(shortcut_paths(self.manifest, self.table), ["res/4e.xml", "res/Xn.xml"])

    def test_missing_manifest_or_resource_reference_fails(self):
        with self.assertRaises(SystemExit):
            shortcut_paths(self.manifest.replace("android.app.shortcuts", "other"), self.table)
        with self.assertRaises(SystemExit):
            shortcut_paths(self.manifest, self.table.replace("0x7f120002", "0x7f120004"))


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        quiet = patch("sys.stdout", new_callable=io.StringIO)
        quiet.start()
        self.addCleanup(quiet.stop)
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        (self.root / assets.engine_name()).write_bytes(b"engine")
        (self.root / "AntiGem-release-arm64-mapping.zip").write_bytes(b"mapping")
        for variant in ["debug", "release"]:
            (self.root / f"AntiGem-{variant}-guide.zip").write_bytes(b"guide")
            for name in ("AntiGem-7-{}.apk", "Termux-X11-7-{}.apk", "termux-x11-7-{}.deb"):
                (self.root / name.format(variant + "-arm64")).write_bytes(b"test bytes")

    def test_both_requires_every_file_before_drafting(self):
        (self.root / "termux-x11-7-release-arm64.deb").unlink()
        with self.assertRaises(ValueError):
            publish.files_for(self.root, "7", ["debug", "release"])
        self.assertFalse((self.root / "SHA256SUMS").exists())

    def test_only_selected_files_and_hashes(self):
        (self.root / "private.jks").write_bytes(b"excluded")
        files = publish.files_for(self.root, "7", ["debug"])
        self.assertEqual(len(files), 6)
        checksums = files[-1].read_text()
        self.assertNotIn("release", checksums)
        self.assertNotIn("private", checksums)
        self.assertEqual(checksums.count(hashlib.sha256(b"test bytes").hexdigest()), 3)

    def test_missing_engine_or_mapping_stops_publication(self):
        for name in (assets.engine_name(), "AntiGem-release-arm64-mapping.zip"):
            file = self.root / name
            file.unlink()
            with self.assertRaises(ValueError):
                publish.files_for(self.root, "7", ["release"])
            file.write_bytes(b"fixture")

    def test_changed_files_stop_publication(self):
        files = publish.files_for(self.root, "7", ["debug"])
        self.assertEqual(publish.files_for(self.root, "7", ["debug"], prepare=False), files)
        files[0].write_bytes(b"changed")
        with self.assertRaises(ValueError):
            publish.files_for(self.root, "7", ["debug"], prepare=False)

    def test_embedded_engine_and_guide(self):
        engine = b"\x7fELF\x02\x01" + bytes(12) + b"\xb7\x00" + bytes(48)
        (self.root / "netcap").write_bytes(engine)
        dist = self.root / "dist"
        dist.mkdir()
        archive = dist / assets.engine_name()
        archive.write_bytes(lzma.compress(engine))
        apk = self.root / "example.apk"
        with zipfile.ZipFile(apk, "w") as jar:
            for path in assets.REQUIRED:
                if path.endswith("netcap.sha256"):
                    jar.writestr(path, hashlib.sha256(engine).hexdigest())
                elif path.endswith("netcap.xz"):
                    jar.writestr(path, archive.read_bytes())
                else:
                    jar.writestr(path, "fixture")
            for page in assets.GUIDE:
                jar.writestr("assets/skills/antigem/" + page, "guide")
        assets.collect(apk, self.root, "debug")
        self.assertTrue((dist / "AntiGem-debug-guide.zip").exists())
        archive.write_bytes(lzma.compress(engine + b"other"))
        with self.assertRaises(ValueError):
            assets.inspect(apk, self.root)

    @patch.dict("os.environ", REPO="fork/app")
    @patch.object(publish.subprocess, "check_output")
    def test_github_publishes_only_complete_drafts(self, command):
        files = publish.files_for(self.root, "7", ["release"])
        draft = dict(isDraft=True, tagName="dev", assets=[dict(name=f.name, size=f.stat().st_size) for f in files])
        command.side_effect = ["", "", json.dumps(draft), ""]
        publish.publish_github("dev", "sha", "title", "", files)
        self.assertEqual([call.args[0][2] for call in command.call_args_list], ["create", "upload", "view", "edit"])
        draft["assets"].pop()
        command.side_effect = ["", "", json.dumps(draft)]
        with self.assertRaises(ValueError):
            publish.publish_github("dev", "sha", "title", "", files)

    @patch.object(publish, "request")
    def test_incomplete_upload_is_never_published(self, request):
        files = publish.files_for(self.root, "7", ["release"])
        request.side_effect = [{"id": 13, "tag_name": "dev", "draft": True},
                               {"name": files[0].name, "size": 1}]
        with self.assertRaises(ValueError):
            publish.publish("dev", "sha", "title", "", files)
        self.assertEqual([call.args[0] for call in request.call_args_list], ["POST", "POST"])

    @patch.dict("os.environ", SERVER="https://test.invalid/git", REPO="fork/app", API_TOKEN="dummy")
    @patch.object(publish.http.client, "HTTPSConnection")
    def test_multipart_and_publish_order(self, connection):
        files = publish.files_for(self.root, "7", ["debug", "release"])
        calls = []

        def send(method, url, body, headers):
            calls.append(method)
            if "/assets?" in url:
                file = files[len(calls) - 2]
                raw = b"".join(body)
                self.assertEqual(len(raw), int(headers["Content-Length"]))
                self.assertIn(b'name="attachment"', raw)
                self.assertIn(file.read_bytes(), raw)
                self.assertTrue(url.endswith("?name=" + file.name))
                result = {"name": file.name, "size": file.stat().st_size}
            else:
                result = json.loads(body)
                self.assertEqual(result["draft"], len(calls) == 1)
                self.assertTrue(url.startswith("/git/api/v1/repos/fork/app/releases"))
                result["id"] = 13
            response = io.BytesIO(json.dumps(result).encode())
            response.status = 201 if method == "POST" else 200
            connection.return_value.getresponse.return_value = response

        connection.return_value.request.side_effect = send
        publish.publish("dev", "sha", "title", "", files)
        self.assertEqual(calls, ["POST"] * (len(files) + 1) + ["PATCH"])


if __name__ == "__main__":
    unittest.main()
