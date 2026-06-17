#!/usr/bin/env bash
set -euo pipefail
APP_DIR="${1:?Usage: publish-release.sh <app-dir>}"
VERSION="${2:?Usage: publish-release.sh <app-dir> <version>}"
GITHUB_TOKEN="${GITHUB_TOKEN:?GITHUB_TOKEN is required}"
echo "Publishing release for ${APP_DIR} v${VERSION}..."
echo "TODO: Implement GitHub release upload"
