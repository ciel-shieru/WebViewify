import hashlib
import json
from pathlib import Path
import subprocess
import os
import runpy
import shutil
import sys
from unittest import mock
import tempfile
import unittest

STORE = Path(__file__).resolve().parents[1] / "verified-release-store.py"


class VerifiedReleaseStoreTest(unittest.TestCase):
    def test_invalidation_preserves_old_object_and_rejects_changed_artifact(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "generated/fixture/build"
            apk = build / "outputs/apk/release/app.apk"
            links = build / "assetlinks/release/assetlinks.json"
            apk.parent.mkdir(parents=True)
            links.parent.mkdir(parents=True)
            apk.write_bytes(b"fixture apk")
            links.write_text("{}")
            receipt = {"apk": apk.name, "apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
                       "assetlinksSha256": hashlib.sha256(links.read_bytes()).hexdigest()}
            (links.parent / "verified-artifact.json").write_text(json.dumps(receipt))
            def run(*args):
                return subprocess.run([str(STORE), *map(str, args)], cwd=root, capture_output=True)
            self.assertEqual(0, run("publish", "fixture", apk, links).returncode)
            base = build / "verified-release"
            marker = base / "current.json"
            artifact = base / json.loads(marker.read_text())["artifact"]
            self.assertTrue(artifact.is_file())
            self.assertEqual(0, run("invalidate", "fixture").returncode)
            self.assertFalse(marker.exists())
            self.assertTrue(artifact.is_file())
            apk.write_bytes(b"changed")
            self.assertNotEqual(0, run("publish", "fixture", apk, links).returncode)
            self.assertFalse(marker.exists())


    def test_assetlinks_changed_during_copy_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "generated/fixture/build"
            apk = build / "outputs/apk/release/app.apk"
            links = build / "assetlinks/release/assetlinks.json"
            apk.parent.mkdir(parents=True)
            links.parent.mkdir(parents=True)
            apk.write_bytes(b"fixture apk")
            links.write_bytes(b"original links")
            (links.parent / "verified-artifact.json").write_text(json.dumps({
                "apk": apk.name,
                "apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
                "assetlinksSha256": hashlib.sha256(links.read_bytes()).hexdigest(),
            }))
            original_copy = shutil.copyfile
            def mutate_before_links_copy(source, destination):
                if Path(source) == links:
                    links.write_bytes(b"changed links")
                return original_copy(source, destination)
            old_dir = Path.cwd()
            try:
                os.chdir(root)
                with mock.patch.object(sys, "argv", [str(STORE), "publish", "fixture", str(apk), str(links)]), \
                     mock.patch.object(shutil, "copyfile", side_effect=mutate_before_links_copy):
                    with self.assertRaises(SystemExit):
                        runpy.run_path(str(STORE), run_name="__main__")
                self.assertFalse((build / "verified-release/current.json").exists())
            finally:
                os.chdir(old_dir)


if __name__ == "__main__":
    unittest.main()
