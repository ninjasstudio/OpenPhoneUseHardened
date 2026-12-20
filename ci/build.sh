#!/usr/bin/env bash
set -euo pipefail
sdk=${SDK:-build/sdk}
tools=$sdk/android-15
jar=$sdk/android-35/android.jar
src=app/src/main
mkdir -p build
classes=$(mktemp -d build/classes.XXXXXX)
printf "%s\n" "$classes" > build/classes-path
printf "%s\n" "build/test-$$.p12" > build/smoke-key
"$tools/aapt2" compile --dir "$src/res" -o build/resources.zip
"$tools/aapt2" link -I "$jar" --manifest "$src/AndroidManifest.xml" -o build/base.apk build/resources.zip
javac --release 11 -classpath "$jar" -d "$classes" "$src"/java/com/phoneuse/hardened/*.java
"$tools/d8" --release --min-api 31 --lib "$jar" --output build "$classes"/com/phoneuse/hardened/*.class
# Match aapt2's fixed ZIP timestamp and omit host file attributes.
export TZ=UTC
chmod 0644 build/classes.dex
touch -t 198001010000 build/classes.dex
(cd build && zip -Xq base.apk classes.dex)
"$tools/zipalign" -f 4 build/base.apk build/unsigned.apk
keytool -genkeypair -alias smoke -keyalg RSA -keysize 3072 -validity 2 -dname CN=Smoke -storepass temporary -keystore "build/test-$$.p12"
"$tools/apksigner" sign --ks "build/test-$$.p12" --ks-pass pass:temporary --v1-signing-enabled false --v4-signing-enabled false --out build/test.apk build/unsigned.apk
"$tools/apksigner" verify --verbose build/test.apk
