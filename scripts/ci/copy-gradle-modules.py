#!/usr/bin/env python3
"""Copy only ordinary Gradle dependency artifacts and metadata."""
import os
import re
from pathlib import Path
import shutil
import stat
import sys


def kind(path):
    mode = path.lstat().st_mode
    if stat.S_ISDIR(mode):
        return 'directory'
    if stat.S_ISREG(mode):
        return 'file'
    raise ValueError(f'Unsupported cache entry: {path.name}')


def copy_modules(source, destination):
    if kind(source) != 'directory':
        raise ValueError('Cache source must be a directory')
    directories = []
    files = []
    for child in source.iterdir():
        entry_kind = kind(child)
        if child.name != 'files-2.1' and not re.fullmatch(r'metadata-[0-9]+\.[0-9]+', child.name):
            continue
        if entry_kind != 'directory':
            raise ValueError('Selected cache entry must be a directory')
        for root, dirs, names in os.walk(child, followlinks=False):
            root = Path(root)
            directories.append(root.relative_to(source))
            for name in dirs + names:
                item = root / name
                item_kind = kind(item)
                if item_kind == 'file' and not (name.endswith('.lock') or name == 'gc.properties'):
                    files.append(item.relative_to(source))
    destination = Path(os.path.abspath(destination))
    # Inspect each existing ancestor with lstat before mkdir or copying.
    for ancestor in reversed((destination, *destination.parents)):
        if ancestor.exists() or ancestor.is_symlink():
            if kind(ancestor) != 'directory':
                raise ValueError('Cache destination ancestor must be a directory')
    # Validate all existing targets before writing anything.
    directory_set = set(directories)
    for relative in directories + files:
        target = destination / relative
        if target.exists() or target.is_symlink():
            expected = 'directory' if relative in directory_set else 'file'
            if kind(target) != expected:
                raise ValueError('Incompatible cache destination entry')
            if expected == 'file' and target.lstat().st_nlink > 1:
                raise ValueError('Hardlinked cache destination file')
    destination.mkdir(parents=True, exist_ok=True)
    for relative in directories:
        (destination / relative).mkdir(parents=True, exist_ok=True)
    for relative in files:
        shutil.copyfile(source / relative, destination / relative, follow_symlinks=False)


if __name__ == '__main__':
    if len(sys.argv) != 3:
        sys.exit('Usage: copy-gradle-modules.py SOURCE DESTINATION')
    try:
        copy_modules(Path(sys.argv[1]), Path(sys.argv[2]))
    except (OSError, ValueError) as error:
        sys.exit(f'Cannot copy dependency cache: {error}')
