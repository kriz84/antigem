"""Offline release checks. Only synthetic files in a temporary directory are written."""
import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import publish_updates as updates


def block(code, version):
    return {"version_code": code, "version_name": version, "changelog": ["Release notes"]}


def metadata(version):
    return {
        "tag_name": "v" + version,
        "draft": False,
        "prerelease": "-" in version,
        "published_at": "2026-12-24T11:51:02Z",
        "assets": [
            {
                "name": name, "size": len(name), "state": "uploaded",
                "digest": "sha256:" + hashlib.sha256(name.encode()).hexdigest(),
            }
            for name in updates.apk_names(version)
        ],
    }


class PublishUpdatesTest(unittest.TestCase):
    def setUp(self):
        self.stable = block(10, "1.0.0")
        self.beta = block(11, "1.1.0-beta.1")
        self.alpha = block(12, "1.1.0-alpha.1")
        self.feed = {**self.stable, "beta": self.beta, "alpha": self.alpha, "is_critical": True}

    def test_checked_in_feed_has_all_variants_for_each_channel(self):
        feed = updates.read(updates.ROOT / "published.json")
        for entry in (feed, feed["beta"], feed["alpha"]):
            self.assertTrue(entry["published_at"])
            v = entry["version_name"]
            self.assertEqual(set(entry["assets"]), {
                f"AntiGem-v{v}.apk", f"AntiGem-v{v}-chroot.apk", f"AntiGem-v{v}-x86_64.apk"
            })
            for asset in entry["assets"].values():
                self.assertGreater(asset["size"], 0)
                self.assertRegex(asset["sha256"], r"^[0-9a-f]{64}$")

    def test_stable_publication_never_copies_unbuilt_previews(self):
        config = dict(block(14, "1.1.0"), beta=block(13, "1.1.0-beta.2"), min_supported_version_code=8)
        entry = updates.published_entry(config, "stable", metadata("1.1.0"))
        self.assertNotIn("beta", entry)
        result = updates.merge(self.feed, "stable", entry)
        self.assertEqual(result["beta"], self.beta)
        self.assertEqual(result["alpha"], self.alpha)
        self.assertEqual(result["min_supported_version_code"], 8)
        self.assertNotIn("is_critical", result)

    def test_reversed_build_order_and_idempotent_retry(self):
        beta = block(14, "1.1.0-beta.3")
        alpha = block(15, "1.1.0-alpha.2")
        latest = updates.merge(self.feed, "alpha", alpha)
        result = updates.merge(latest, "beta", beta)
        self.assertEqual(result, {**self.feed, "beta": beta, "alpha": alpha})
        self.assertIsNone(updates.merge(result, "beta", block(13, "1.1.0-beta.2")))
        self.assertIsNone(updates.merge(result, "stable", block(9, "0.9.0")))
        self.assertEqual(updates.merge(result, "beta", beta), result)
        with self.assertRaises(ValueError):
            updates.merge(result, "beta", block(14, "1.1.0-beta.4"))
        with self.assertRaises(ValueError):
            updates.merge(result, "beta", block(15, "1.1.0-beta.4"))

    def test_unpublished_or_wrong_tag_is_never_announced(self):
        for change in ({"draft": True}, {"published_at": None}, {"prerelease": True},
                       {"tag_name": "v0.9.0"}, {"assets": []}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                updates.published_entry(self.stable, "stable", dict(metadata("1.0.0"), **change))

    def test_incomplete_and_duplicate_assets_are_rejected(self):
        for change in ({"size": 0}, {"digest": None}, {"digest": "sha256:bad"},
                       {"name": "other.apk"}, {"state": "starter"}):
            data = metadata("1.0.0")
            data["assets"][1].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                updates.published_entry(self.stable, "stable", data)
        data = metadata("1.0.0")
        data["assets"].append(data["assets"][0])
        with self.assertRaises(ValueError):
            updates.published_entry(self.stable, "stable", data)

    def test_missing_local_apk_prevents_publication(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp)
            for name in updates.apk_names("1.0.0")[:2]:
                (output / name).write_bytes(b"test")
            with self.assertRaises(FileNotFoundError):
                updates.built_assets(output, "1.0.0")

    @patch("publish_updates.time.sleep")
    @patch("publish_updates.subprocess.check_output")
    def test_publish_compares_build_and_github_and_only_writes_to_fresh_tree(self, gh, _sleep):
        version = "1.1.0-beta.2"
        data = metadata(version)
        stale = metadata(version)
        stale["assets"][2]["digest"] = "sha256:" + "0" * 64
        env = {"GITHUB_REPOSITORY": "example/app", "RELEASE_TAG": "v" + version, "CHANNEL": "beta"}
        with tempfile.TemporaryDirectory() as temp, patch.dict(os.environ, env):
            root = Path(temp)
            target = root / "fresh"
            target.mkdir()
            original = json.dumps(self.feed)
            (target / "published.json").write_text(original)
            (root / "version.json").write_text(json.dumps({**self.feed, "beta": block(13, version)}))
            (root / "output").mkdir()
            for name in updates.apk_names(version):
                (root / "output" / name).write_bytes(name.encode())
            (root / "CHANGELOG.md").write_text("New changelog")
            for name in updates.FILES:
                path = root / "app-guide" / "beta" / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("# AntiGem 1.1.0-beta.2 (beta, build 13)\n")
            with patch.object(updates, "ROOT", root), patch("sys.stderr"):
                gh.return_value = json.dumps(stale)
                with self.assertRaises(RuntimeError):
                    updates.publish(target)
                self.assertEqual((target / "published.json").read_text(), original)
                gh.side_effect = [json.dumps(stale), json.dumps(data)]
                updates.publish(target)
                gh.assert_called_with(["gh", "api", "repos/example/app/releases/tags/v" + version], timeout=30)
            published = updates.read(target / "published.json")
            self.assertEqual(published["beta"]["version_code"], 13)
            self.assertEqual(published["alpha"], self.alpha)
            self.assertTrue(published["is_critical"])
            self.assertEqual((target / "CHANGELOG.md").read_text(), "New changelog")
            self.assertIn(version, (target / "app-guide/README.md").read_text())
            self.assertFalse((target / "version.json").exists())

            # Another run won the push. This run must leave its feed and documentation alone.
            newer = json.dumps({**published, "beta": block(14, "1.1.0-beta.3")})
            (target / "published.json").write_text(newer)
            (target / "CHANGELOG.md").write_text("Newer changelog")
            (target / "app-guide/README.md").write_text("Newer guide")
            gh.side_effect = None
            gh.return_value = json.dumps(data)
            with patch.object(updates, "ROOT", root):
                updates.publish(target)
            self.assertEqual((target / "published.json").read_text(), newer)
            self.assertEqual((target / "CHANGELOG.md").read_text(), "Newer changelog")
            self.assertEqual((target / "app-guide/README.md").read_text(), "Newer guide")


if __name__ == "__main__":
    unittest.main()
