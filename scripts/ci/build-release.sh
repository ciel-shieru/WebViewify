#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
if (($# == 0)); then echo 'Usage: build-release.sh <slug> [slug...]' >&2; exit 1; fi
for slug in "$@"; do
    [[ "$slug" =~ ^[a-z][a-z0-9_-]*$ ]] || { echo 'Invalid slug' >&2; exit 1; }
done
# Invalidate only the managed current marker; immutable previously verified objects remain.
for slug in "$@"; do scripts/ci/verified-release-store.py invalidate "$slug"; done
cleanup_on_failure() {
    status=$?
    if ((status != 0)); then
        for slug in "$@"; do
            if scripts/ci/verified-release-store.py invalidate "$slug"; then :
            else echo 'Failed to invalidate a release marker' >&2; fi
        done
    fi
}
trap 'cleanup_on_failure "$@"' EXIT
: "${KEYSTORE_PATH:?KEYSTORE_PATH is required}"
: "${KEYSTORE_PASSWORD:?KEYSTORE_PASSWORD is required}"
: "${KEY_ALIAS:?KEY_ALIAS is required}"
: "${KEY_PASSWORD:?KEY_PASSWORD is required}"
: "${EXPECTED_SIGNER_SHA256:?EXPECTED_SIGNER_SHA256 is required}"
[[ -f "$KEYSTORE_PATH" ]] || { echo 'Signing keystore not found' >&2; exit 1; }
KEYSTORE_PATH="$(realpath -e -- "$KEYSTORE_PATH")"
export KEYSTORE_PATH
[[ "${EXPECTED_SIGNER_SHA256//:/}" =~ ^[[:xdigit:]]{64}$ ]] || { echo 'Invalid expected signer digest' >&2; exit 1; }
for slug in "$@"; do
    [[ -f "apps/$slug/config.yaml" ]] || { echo 'Requested config missing' >&2; exit 1; }
done
./gradlew validateWebViewAppConfigs generateWebViewApps --no-daemon
for slug in "$@"; do
    task="finalizeAssetLinks${slug^}"
    ./gradlew ":$task" --no-daemon
    apk="$(python3 - "generated/$slug/build/outputs/apk/release/output-metadata.json" <<'PY'
import json, re, sys
from pathlib import Path
p = Path(sys.argv[1])
data = json.loads(p.read_text())
elements = data['elements']
if len(elements) != 1 or not re.fullmatch(r'[A-Za-z0-9._-]+\.apk', elements[0]['outputFile']):
    raise SystemExit('Invalid artifact metadata')
print(p.parent / elements[0]['outputFile'])
PY
)"
    links="generated/$slug/build/assetlinks/release/assetlinks.json"
    [[ -s "$links" ]] || { echo 'AssetLinks missing' >&2; exit 1; }
    scripts/ci/verified-release-store.py publish "$slug" "$apk" "$links"
done
