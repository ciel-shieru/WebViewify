#!/usr/bin/env bash
set -euo pipefail
source scripts/ci/validate.sh
source scripts/ci/test-unit.sh
source scripts/ci/lint.sh
source scripts/ci/build-release.sh
