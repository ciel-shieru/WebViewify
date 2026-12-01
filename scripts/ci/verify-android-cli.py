#!/usr/bin/env python3
"""Verify the extracted Linux Android command-line tools before execution."""
import hashlib
import os
from pathlib import Path
import stat
import sys

EXPECTED_FILES = 107
EXPECTED_TREE_SHA256 = "b2793ca97e1723b8b718068d07c8ce6d24a4b4cebe85e5f2015fe2e1db49f9a0"


def main() -> None:
    sdk_root = Path(os.environ["ANDROID_SDK_ROOT"])
    root = sdk_root / "cmdline-tools" / "16.0"
    for part in (sdk_root, sdk_root / "cmdline-tools", root):
        if part.is_symlink() or not part.is_dir():
            raise ValueError("Android SDK tools path must contain only directories")

    files = []
    directories = set()
    for current, names, filenames in os.walk(root, followlinks=False):
        current_path = Path(current)
        for name in names:
            path = current_path / name
            if not stat.S_ISDIR(path.lstat().st_mode):
                raise ValueError("Unexpected Android SDK tools directory entry")
            directories.add(path.relative_to(root).as_posix())
        for name in filenames:
            path = current_path / name
            if not stat.S_ISREG(path.lstat().st_mode):
                raise ValueError("Unexpected Android SDK tools file entry")
            relative = path.relative_to(root).as_posix()
            if "\n" in relative or "\r" in relative:
                raise ValueError("Invalid Android SDK tools filename")
            files.append((relative, hashlib.sha256(path.read_bytes()).hexdigest()))

    expected_directories = set()
    for relative, _ in files:
        parent = Path(relative).parent
        while parent != Path('.'):
            expected_directories.add(parent.as_posix())
            parent = parent.parent
    if directories != expected_directories:
        raise ValueError("Unexpected empty Android SDK tools directory")
    listing = ''.join(f"{digest}  {name}\n" for name, digest in sorted(files))
    if len(files) != EXPECTED_FILES or hashlib.sha256(listing.encode('utf-8')).hexdigest() != EXPECTED_TREE_SHA256:
        raise ValueError("Android SDK command-line tools integrity check failed")
    print("Android SDK command-line tools integrity check passed")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, OSError, ValueError) as error:
        print(f"Android SDK command-line tools verification failed: {error}", file=sys.stderr)
        sys.exit(1)
