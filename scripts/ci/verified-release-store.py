#!/usr/bin/env python3
"""Store only verified outputs under a bounded, symlink-free managed directory."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile

root = Path.cwd().resolve()
mode, slug = sys.argv[1:3]
if not re.fullmatch(r"[a-z][a-z0-9_-]*", slug):
    raise SystemExit("Invalid slug")
base = root / "generated" / slug / "build" / "verified-release"
for parent in [root / "generated", root / "generated" / slug, root / "generated" / slug / "build", base]:
    if parent.is_symlink():
        raise SystemExit("Symlink in verified-release path")
if base.exists() and (not base.is_dir() or base.resolve() != base):
    raise SystemExit("Invalid verified-release path")
marker = base / "current.json"
if marker.is_symlink():
    raise SystemExit("Invalid verified-release marker")
if mode == "invalidate":
    marker.unlink(missing_ok=True)
elif mode == "publish":
    apk, links = map(Path, sys.argv[3:5])
    for item in (apk, links):
        if item.is_symlink() or not item.is_file() or not item.resolve().is_relative_to((root / "generated" / slug / "build").resolve()):
            raise SystemExit("Invalid verified input")
    receipt_path = links.parent / "verified-artifact.json"
    if receipt_path.is_symlink() or not receipt_path.is_file():
        raise SystemExit("Verified artifact receipt missing")
    receipt = json.loads(receipt_path.read_text())
    sbom = links.parent / "sbom.cdx.json"
    if sbom.is_symlink() or not sbom.is_file():
        raise SystemExit("Verified runtime inventory missing")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if receipt != {"apk": apk.name, "apkSha256": digest, "assetlinksSha256": hashlib.sha256(links.read_bytes()).hexdigest(), "sbomSha256": hashlib.sha256(sbom.read_bytes()).hexdigest()}:
        raise SystemExit("Artifact changed after verification")
    base.mkdir(parents=True, exist_ok=True)
    objects = base / "objects"
    if objects.is_symlink():
        raise SystemExit("Invalid verified-release objects path")
    objects.mkdir(exist_ok=True)
    target = objects / digest
    if target.is_symlink():
        raise SystemExit("Invalid verified object")
    staging = Path(tempfile.mkdtemp(prefix=".staging-", dir=objects))
    try:
        shutil.copyfile(apk, staging / "app.apk")
        shutil.copyfile(links, staging / "assetlinks.json")
        shutil.copyfile(sbom, staging / "sbom.cdx.json")
        if (hashlib.sha256((staging / "app.apk").read_bytes()).hexdigest() != receipt["apkSha256"] or
            hashlib.sha256((staging / "assetlinks.json").read_bytes()).hexdigest() != receipt["assetlinksSha256"] or
            hashlib.sha256((staging / "sbom.cdx.json").read_bytes()).hexdigest() != receipt["sbomSha256"]):
            raise SystemExit("Artifact or AssetLinks changed during staging")
        checksums = (f"{receipt['apkSha256']}  app.apk\n"
                     f"{receipt['assetlinksSha256']}  assetlinks.json\n"
                     f"{receipt['sbomSha256']}  sbom.cdx.json\n")
        (staging / "SHA256SUMS").write_text(checksums, encoding="ascii")
        if target.exists():
            existing_apk, existing_links = target / "app.apk", target / "assetlinks.json"
            if (not target.is_dir() or existing_apk.is_symlink() or existing_links.is_symlink() or
                not existing_apk.is_file() or not existing_links.is_file() or
                hashlib.sha256(existing_apk.read_bytes()).hexdigest() != digest or
                hashlib.sha256(existing_links.read_bytes()).hexdigest() != receipt["assetlinksSha256"] or
                existing_links.read_bytes() != (staging / "assetlinks.json").read_bytes()):
                raise SystemExit("Existing verified object does not match")
            existing_sbom = target / "sbom.cdx.json"
            if existing_sbom.is_symlink():
                raise SystemExit("Invalid existing runtime inventory")
            if existing_sbom.exists() and (not existing_sbom.is_file() or
                existing_sbom.read_bytes() != (staging / "sbom.cdx.json").read_bytes()):
                raise SystemExit("Existing runtime inventory does not match")
            checksum_file = target / "SHA256SUMS"
            if checksum_file.is_symlink():
                raise SystemExit("Invalid existing checksum manifest")
            old_checksums = (f"{receipt['apkSha256']}  app.apk\n"
                             f"{receipt['assetlinksSha256']}  assetlinks.json\n")
            if checksum_file.exists():
                if not checksum_file.is_file():
                    raise SystemExit("Invalid existing checksum manifest")
                current = checksum_file.read_text(encoding="ascii")
                if current not in (old_checksums, checksums):
                    raise SystemExit("Existing checksum manifest does not match")
            else:
                current = None
            if not existing_sbom.exists():
                try:
                    os.link(staging / "sbom.cdx.json", existing_sbom)
                except FileExistsError:
                    pass
            if (existing_sbom.is_symlink() or not existing_sbom.is_file() or
                existing_sbom.read_bytes() != (staging / "sbom.cdx.json").read_bytes()):
                raise SystemExit("Existing runtime inventory does not match")
            if current != checksums:
                fd, pending = tempfile.mkstemp(prefix=".checksums-", dir=target)
                try:
                    with os.fdopen(fd, "w", encoding="ascii") as out:
                        out.write(checksums)
                    if current is None:
                        try:
                            os.link(pending, checksum_file)
                        except FileExistsError:
                            pass
                    else:
                        if checksum_file.is_symlink():
                            raise SystemExit("Existing checksum manifest changed")
                        latest = checksum_file.read_text(encoding="ascii")
                        if latest == old_checksums:
                            os.replace(pending, checksum_file)
                        elif latest != checksums:
                            raise SystemExit("Existing checksum manifest changed")
                finally:
                    if os.path.exists(pending):
                        os.unlink(pending)
            if (checksum_file.is_symlink() or not checksum_file.is_file() or
                checksum_file.read_text(encoding="ascii") != checksums):
                raise SystemExit("Existing checksum manifest does not match")
        else:
            os.rename(staging, target)
        fd, temp = tempfile.mkstemp(prefix=".current-", dir=base)
        try:
            with os.fdopen(fd, "w") as out:
                json.dump({"sha256": digest, "artifact": f"objects/{digest}/app.apk", "assetlinks": f"objects/{digest}/assetlinks.json", "checksums": f"objects/{digest}/SHA256SUMS", "sbom": f"objects/{digest}/sbom.cdx.json"}, out)
                out.write("\n")
            os.replace(temp, marker)
        finally:
            if os.path.exists(temp):
                os.unlink(temp)
    finally:
        if staging.exists():
            shutil.rmtree(staging)
else:
    raise SystemExit("Unknown operation")
