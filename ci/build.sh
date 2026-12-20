#!/usr/bin/env bash
set -euo pipefail
sdk=${SDK:-build/sdk}
tools=$sdk/android-15
jar=$sdk/android-35/android.jar
src=app/src/main
mkdir -p build/dex
bash ci/native.sh
cp -R build/rtc/jni/. build/lib/
bash ci/compile.sh
"$tools/aapt2" compile --dir "$src/res" -o build/resources.zip
"$tools/aapt2" link -I "$jar" --manifest "$src/AndroidManifest.xml" -o build/base.apk build/resources.zip
java -cp "$tools/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 31 --lib "$jar" \
    --pg-conf ci/r8.pro --output build/dex build/app.jar build/kotlin/kotlin-stdlib-2.2.21.jar build/rtc/classes.jar
cp build/dex/classes.dex build/classes.dex
# Match aapt2's fixed ZIP timestamp and omit host file attributes.
export TZ=UTC
mkdir -p build/META-INF
cp THIRD_PARTY_NOTICES.txt build/META-INF/NOTICE
chmod 0644 build/classes.dex build/META-INF/NOTICE build/lib/*/*.so
touch -t 198001010000 build/classes.dex build/META-INF/NOTICE build/lib/*/*.so
(cd build && zip -Xq base.apk classes.dex META-INF/NOTICE && zip -Xq0 base.apk lib/*/*.so)
"$tools/zipalign" -f -P 16 4 build/base.apk build/unsigned.apk
keytool -genkeypair -alias smoke -keyalg RSA -keysize 3072 -validity 2 -dname CN=Smoke -storepass temporary -keystore "build/test-$$.p12"
"$tools/apksigner" sign --ks "build/test-$$.p12" --ks-pass pass:temporary --out build/test.apk build/unsigned.apk
"$tools/apksigner" verify --verbose build/test.apk
