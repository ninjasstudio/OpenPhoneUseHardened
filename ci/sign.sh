#!/usr/bin/env bash
set -euo pipefail
umask 077
tools=${SDK:-build/sdk}/android-15
mkdir -p build/signed
key=$(mktemp -d)
trap 'rm -f "$key/signing.p12"; rmdir "$key"' EXIT
if [[ -n ${ANDROID_SIGNING_P12:-} ]]; then
  test -n "$ANDROID_SIGNING_PASSWORD"
  printf '%s' "$ANDROID_SIGNING_P12" | base64 -d > "$key/signing.p12"
  echo "Using repository signing identity"
else
  echo "One-run preview signing key. Updates require the same private key."
  ANDROID_SIGNING_PASSWORD=$(openssl rand -hex 32)
  export ANDROID_SIGNING_PASSWORD
  keytool -genkeypair -alias audit -keyalg RSA -keysize 3072 -validity 10000 \
    -dname CN=OpenPhoneUse-CI-Preview -storetype PKCS12 \
    -storepass:env ANDROID_SIGNING_PASSWORD -keystore "$key/signing.p12"
fi
apk=build/signed/OpenPhoneUseHardened.apk
"$tools/apksigner" sign --ks "$key/signing.p12" --ks-pass env:ANDROID_SIGNING_PASSWORD \
  --v1-signing-enabled false --v4-signing-enabled false --out "$apk" build/unsigned.apk
unset ANDROID_SIGNING_P12 ANDROID_SIGNING_PASSWORD
"$tools/apksigner" verify --verbose --print-certs "$apk" | tee build/signed/certificate.txt
"$tools/zipalign" -c 4 "$apk"
python3 ci/compare.py build/unsigned.apk "$apk"
python3 ci/scan.py "$apk"
python3 - <<'PY'
from pathlib import Path
import hashlib, json, os
bom = json.loads(Path("build/bom.cdx.json").read_text())
bom["metadata"]["component"]["hashes"][0]["content"] = hashlib.sha256(Path("build/signed/OpenPhoneUseHardened.apk").read_bytes()).hexdigest()
Path("build/signed/bom.cdx.json").write_text(json.dumps(bom, indent=2))
Path("build/signed/commit.txt").write_text(os.environ["GITHUB_SHA"] + "\n")
PY
(cd build/signed && sha256sum OpenPhoneUseHardened.apk bom.cdx.json > SHA256SUMS)
