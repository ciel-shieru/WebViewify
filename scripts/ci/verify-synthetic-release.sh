#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_HOME:?ANDROID_HOME is required}"
fixture_dir="$(mktemp -d)"
trap 'rm -rf "$fixture_dir"' EXIT
if [[ "${SYNTHETIC_INSPECT_ONLY:-0}" != 1 ]]; then
keytool -genkeypair -alias fixture -keyalg RSA -keysize 2048 -validity 1 \
    -keystore "$fixture_dir/key.jks" -storepass fixturepass -keypass fixturepass \
    -dname 'CN=Fixture' >/dev/null 2>&1
export KEYSTORE_PATH="$fixture_dir/key.jks" KEYSTORE_PASSWORD=fixturepass KEY_ALIAS=fixture KEY_PASSWORD=fixturepass
export EXPECTED_SIGNER_SHA256
EXPECTED_SIGNER_SHA256="$(keytool -list -v -alias fixture -keystore "$KEYSTORE_PATH" -storepass "$KEYSTORE_PASSWORD" | awk '/SHA256:/{print $2}')"
scripts/ci/build-release.sh fixture fixture-passkey
fi
aapt="$ANDROID_HOME/build-tools/37.0.0/aapt"
forbid_pattern() {
    local pattern="$1" file="$2" status
    if grep -q "$pattern" "$file"; then
        echo 'Forbidden artifact property found' >&2
        return 1
    else
        status=$?
        if ((status != 1)); then echo 'Artifact inspection failed' >&2; return "$status"; fi
    fi
}
for slug in fixture fixture-passkey; do
    shopt -s nullglob
    apks=("generated/$slug/build/outputs/apk/release/"*.apk)
    ((${#apks[@]} == 1)) || { echo 'Expected exactly one release APK' >&2; exit 1; }
    "$aapt" dump badging "${apks[0]}" > "$fixture_dir/badging"
    "$aapt" dump xmltree "${apks[0]}" AndroidManifest.xml > "$fixture_dir/manifest"
    forbid_pattern 'application-debuggable' "$fixture_dir/badging"
    forbid_pattern 'android.intent.category.BROWSABLE' "$fixture_dir/manifest"
    if [[ "$slug" == fixture ]]; then
        forbid_pattern 'android.permission.USE_BIOMETRIC\|android.permission.USE_FINGERPRINT' "$fixture_dir/manifest"
    else
        grep -q 'android.permission.USE_BIOMETRIC' "$fixture_dir/manifest"
    fi
    python3 - "${apks[0]}" "$fixture_dir/classes.dex" <<'PYDEX'
import re
import sys
import zipfile
with zipfile.ZipFile(sys.argv[1]) as apk, open(sys.argv[2], "wb") as output:
    dex_files = [name for name in apk.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex", name)]
    if not dex_files:
        raise SystemExit("APK contains no DEX files")
    for name in sorted(dex_files):
        data = apk.read(name)
        output.write(data)
        with open(sys.argv[2] + "." + name, "wb") as dex:
            dex.write(data)
PYDEX
    [[ -s "$fixture_dir/classes.dex" ]]
    LC_ALL=C grep -aq 'https://example.com/' "$fixture_dir/classes.dex"
    LC_ALL=C grep -aq 'Lapp/webview/config/AppConfig;' "$fixture_dir/classes.dex"
    LC_ALL=C grep -aq 'PASSKEYS_ENABLED' "$fixture_dir/classes.dex"
    : > "$fixture_dir/dexdump"
    for dex in "$fixture_dir"/classes.dex.classes*.dex; do
        "$ANDROID_HOME/build-tools/37.0.0/dexdump" -d "$dex" >> "$fixture_dir/dexdump"
    done
    python3 - "$fixture_dir/dexdump" "$slug" <<'PYCHECK'
import re
import sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
field = re.search(r"name\s*:\s*'PASSKEYS_ENABLED'\s+type\s*:\s*'Z'\s+access[^\n]*\n\s*value\s*:\s*false", text)
initializer = re.search(r"app\.webview\.config\.AppConfig\.<clinit>:\(\)V(.*?)\n\s*catches", text, re.S)
if not field or not initializer:
    raise SystemExit("Minified AppConfig field or initializer missing")
code = initializer.group(1)
assignment = re.search(r"sput-boolean (v\d+), Lapp/webview/config/AppConfig;\.PASSKEYS_ENABLED:Z", code)
if sys.argv[2] == "fixture-passkey":
    if not assignment:
        raise SystemExit("Enabled passkey flag is not initialized")
    register = re.escape(assignment.group(1))
    prefix = code[:assignment.start()]
    writes = list(re.finditer(r"(?:const/4|move-result-object|move-result|sget-object) (" + register + r")(?:, [^\n]*)?", prefix))
    if not writes or not re.match(r"const/4 " + register + r", #int 1\b", writes[-1].group()):
        raise SystemExit("Enabled passkey flag is not initialized to true")
elif assignment:
    raise SystemExit("Disabled passkey flag is unexpectedly assigned")
PYCHECK
    rm -f "$fixture_dir"/classes.dex.classes*.dex
    if [[ "${SYNTHETIC_INSPECT_ONLY:-0}" != 1 ]]; then
        python3 - "$slug" <<'PYMARKER'
import hashlib, json, sys
from pathlib import Path
base = Path('generated') / sys.argv[1] / 'build' / 'verified-release'
marker = json.loads((base / 'current.json').read_text())
digest = marker['sha256']
if marker['artifact'] != f'objects/{digest}/app.apk' or marker['assetlinks'] != f'objects/{digest}/assetlinks.json':
    raise SystemExit('Invalid verified artifact marker')
if hashlib.sha256((base / marker['artifact']).read_bytes()).hexdigest() != digest:
    raise SystemExit('Verified artifact digest mismatch')
links = base / marker['assetlinks']
if not links.is_file():
    raise SystemExit('Verified AssetLinks missing')
if marker.get('checksums') != f'objects/{digest}/SHA256SUMS' or marker.get('sbom') != f'objects/{digest}/sbom.cdx.json':
    raise SystemExit('Verified checksums or SBOM missing')
sbom_bytes = (base / marker['sbom']).read_bytes()
sbom = json.loads(sbom_bytes)
if sbom.get('bomFormat') != 'CycloneDX' or sbom.get('specVersion') != '1.6':
    raise SystemExit('Unexpected SBOM format')
root = sbom['metadata']['component']['bom-ref']
if root != f'apk-sha256:{digest}':
    raise SystemExit('SBOM APK digest mismatch')
refs = {item['bom-ref'] for item in sbom['components']} | {root}
if not sbom['components'] or any(item['ref'] not in refs or any(dep not in refs for dep in item['dependsOn']) for item in sbom['dependencies']):
    raise SystemExit('Invalid SBOM dependency graph')
if b'app.webview.fixture' in sbom_bytes or b'example.com' in sbom_bytes:
    raise SystemExit('Synthetic app details leaked into SBOM')
expected = f"{digest}  app.apk\n{hashlib.sha256(links.read_bytes()).hexdigest()}  assetlinks.json\n{hashlib.sha256(sbom_bytes).hexdigest()}  sbom.cdx.json\n"
if (base / marker['checksums']).read_text(encoding='ascii') != expected:
    raise SystemExit('Verified checksums do not match artifacts')
PYMARKER
    fi
    sha256sum "${apks[0]}" | cut -d ' ' -f 1 > "$fixture_dir/artifact.sha256"
done
# A mismatch must fail and must not leave an earlier successful AssetLinks file.
if [[ "${SYNTHETIC_INSPECT_ONLY:-0}" == 1 ]]; then
    echo 'Existing synthetic release manifests and DEX verified.'
    exit 0
fi
wrong_digest="$(printf '%064d' 1)"
if EXPECTED_SIGNER_SHA256="$wrong_digest" ./gradlew :finalizeAssetLinksFixture --no-daemon > "$fixture_dir/mismatch.log" 2>&1; then
    echo 'Signer mismatch was accepted' >&2
    exit 1
fi
grep -q 'Release signer does not match EXPECTED_SIGNER_SHA256' "$fixture_dir/mismatch.log"
[[ ! -e generated/fixture/build/assetlinks/release/assetlinks.json ]]
[[ ! -e generated/fixture/build/verified-release/current.json ]]
echo 'Synthetic signed release manifests, DEX and signer mismatch verified.'
