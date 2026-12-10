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
            sbom = links.parent / "sbom.cdx.json"
            sbom.write_bytes(b"fixture sbom")
            sbom_digest = hashlib.sha256(sbom.read_bytes()).hexdigest()
            apk.write_bytes(b"fixture apk")
            links.write_text("{}")
            receipt = {"apk": apk.name, "apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
                       "assetlinksSha256": hashlib.sha256(links.read_bytes()).hexdigest(), "sbomSha256": sbom_digest}
            (links.parent / "verified-artifact.json").write_text(json.dumps(receipt))
            def run(*args):
                return subprocess.run([str(STORE), *map(str, args)], cwd=root, capture_output=True)
            self.assertEqual(0, run("publish", "fixture", apk, links).returncode)
            base = build / "verified-release"
            marker = base / "current.json"
            manifest = json.loads(marker.read_text())
            artifact = base / manifest["artifact"]
            self.assertTrue(artifact.is_file())
            self.assertEqual(
                f"{receipt['apkSha256']}  app.apk\n{receipt['assetlinksSha256']}  assetlinks.json\n{sbom_digest}  sbom.cdx.json\n",
                (base / manifest["checksums"]).read_text(encoding="ascii"),
            )
            self.assertEqual(0, run("invalidate", "fixture").returncode)
            self.assertFalse(marker.exists())
            self.assertTrue(artifact.is_file())
            apk.write_bytes(b"changed")
            self.assertNotEqual(0, run("publish", "fixture", apk, links).returncode)
            self.assertFalse(marker.exists())


    def test_matching_legacy_object_gets_checksums_without_overwrite(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "generated/fixture/build"
            apk = build / "outputs/apk/release/app.apk"
            links = build / "assetlinks/release/assetlinks.json"
            apk.parent.mkdir(parents=True)
            links.parent.mkdir(parents=True)
            sbom = links.parent / "sbom.cdx.json"
            sbom.write_bytes(b"fixture sbom")
            sbom_digest = hashlib.sha256(sbom.read_bytes()).hexdigest()
            apk.write_bytes(b"fixture apk")
            links.write_bytes(b"fixture links")
            digest = hashlib.sha256(apk.read_bytes()).hexdigest()
            links_digest = hashlib.sha256(links.read_bytes()).hexdigest()
            (links.parent / "verified-artifact.json").write_text(json.dumps({
                "apk": apk.name, "apkSha256": digest, "assetlinksSha256": links_digest, "sbomSha256": sbom_digest,
            }))
            target = build / "verified-release/objects" / digest
            target.mkdir(parents=True)
            (target / "app.apk").write_bytes(apk.read_bytes())
            (target / "assetlinks.json").write_bytes(links.read_bytes())
            (target / "SHA256SUMS").write_text(f"{digest}  app.apk\n{links_digest}  assetlinks.json\n")
            def publish():
                return subprocess.run([str(STORE), "publish", "fixture", str(apk), str(links)], cwd=root, capture_output=True)
            self.assertEqual(0, publish().returncode)
            self.assertEqual(f"{digest}  app.apk\n{links_digest}  assetlinks.json\n{sbom_digest}  sbom.cdx.json\n", (target / "SHA256SUMS").read_text())
            self.assertEqual(sbom.read_bytes(), (target / "sbom.cdx.json").read_bytes())
            (target / "sbom.cdx.json").write_bytes(b"conflicting sbom")
            self.assertNotEqual(0, publish().returncode)
            self.assertEqual(b"conflicting sbom", (target / "sbom.cdx.json").read_bytes())
            (target / "sbom.cdx.json").write_bytes(sbom.read_bytes())
            (target / "SHA256SUMS").write_text("conflict")
            self.assertNotEqual(0, publish().returncode)
            self.assertEqual("conflict", (target / "SHA256SUMS").read_text())
            (target / "SHA256SUMS").unlink()
            (target / "SHA256SUMS").symlink_to(target / "assetlinks.json")
            self.assertNotEqual(0, publish().returncode)
            self.assertEqual(b"fixture links", (target / "assetlinks.json").read_bytes())

    def test_identical_concurrent_checksum_migration_is_accepted(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "generated/fixture/build"
            apk = build / "outputs/apk/release/app.apk"
            links = build / "assetlinks/release/assetlinks.json"
            apk.parent.mkdir(parents=True)
            links.parent.mkdir(parents=True)
            apk.write_bytes(b"fixture apk")
            links.write_bytes(b"fixture links")
            sbom = links.parent / "sbom.cdx.json"
            sbom.write_bytes(b"fixture sbom")
            digest = hashlib.sha256(apk.read_bytes()).hexdigest()
            links_digest = hashlib.sha256(links.read_bytes()).hexdigest()
            sbom_digest = hashlib.sha256(sbom.read_bytes()).hexdigest()
            (links.parent / "verified-artifact.json").write_text(json.dumps({
                "apk": apk.name, "apkSha256": digest, "assetlinksSha256": links_digest, "sbomSha256": sbom_digest,
            }))
            target = build / "verified-release/objects" / digest
            target.mkdir(parents=True)
            (target / "app.apk").write_bytes(apk.read_bytes())
            (target / "assetlinks.json").write_bytes(links.read_bytes())
            checksums = target / "SHA256SUMS"
            checksums.write_text(f"{digest}  app.apk\n{links_digest}  assetlinks.json\n")
            final = f"{digest}  app.apk\n{links_digest}  assetlinks.json\n{sbom_digest}  sbom.cdx.json\n"
            original_read = Path.read_text
            reads = 0
            def concurrent_read(path, *args, **kwargs):
                nonlocal reads
                if path == checksums:
                    reads += 1
                    if reads == 2:
                        checksums.write_text(final)
                return original_read(path, *args, **kwargs)
            old_dir = Path.cwd()
            try:
                os.chdir(root)
                with mock.patch.object(sys, "argv", [str(STORE), "publish", "fixture", str(apk), str(links)]), \
                     mock.patch.object(Path, "read_text", concurrent_read):
                    runpy.run_path(str(STORE), run_name="__main__")
                self.assertEqual(final, checksums.read_text())
                self.assertTrue((build / "verified-release/current.json").is_file())
            finally:
                os.chdir(old_dir)

    def test_assetlinks_changed_during_copy_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "generated/fixture/build"
            apk = build / "outputs/apk/release/app.apk"
            links = build / "assetlinks/release/assetlinks.json"
            apk.parent.mkdir(parents=True)
            links.parent.mkdir(parents=True)
            sbom = links.parent / "sbom.cdx.json"
            sbom.write_bytes(b"fixture sbom")
            sbom_digest = hashlib.sha256(sbom.read_bytes()).hexdigest()
            apk.write_bytes(b"fixture apk")
            links.write_bytes(b"original links")
            (links.parent / "verified-artifact.json").write_text(json.dumps({
                "apk": apk.name,
                "apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
                "assetlinksSha256": hashlib.sha256(links.read_bytes()).hexdigest(),
                "sbomSha256": sbom_digest,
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
