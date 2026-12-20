#!/usr/bin/env bash
set -euo pipefail
sdk=${SDK:-build/sdk}
tools=$sdk/android-15
jar=$sdk/android-35/android.jar
mkdir -p build/assets build/harness build/dex
openssl req -x509 -newkey rsa:3072 -nodes -days 2 -keyout build/server.key \
  -out build/assets/server.crt -subj /CN=localhost -addext 'subjectAltName=IP:127.0.0.1' 2>/dev/null
"$tools/aapt2" link -I "$jar" --manifest ci/device/AndroidManifest.xml -A build/assets -o build/fixture.apk
classes=$(cat build/classes-path)
javac --release 11 -classpath "$jar:$classes" -d build/harness ci/device/*.java
"$tools/d8" --min-api 31 --lib "$jar" --classpath "$classes" --output build/dex \
  build/harness/{org/example/audit,com/phoneuse/hardened}/*.class
(cd build/dex && zip -q ../fixture.apk classes.dex)
"$tools/zipalign" -f 4 build/fixture.apk build/aligned.apk
"$tools/apksigner" sign --ks "$(cat build/smoke-key)" --ks-pass pass:temporary \
  --out build/audit.apk build/aligned.apk
