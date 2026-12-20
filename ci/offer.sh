#!/usr/bin/env bash
# Build a separate instrumentation test containing no network gateway or API key.
set -euo pipefail
sdk=${SDK:-build/sdk}
jar=$sdk/android-35/android.jar
tools=$sdk/android-15
kt=app/src/main/kotlin/com/phoneuse/hardened
stdlib=build/kotlin/kotlin-stdlib-2.2.21.jar
mkdir -p build/offer
java -cp 'build/kotlin/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$jar:$stdlib:build/rtc/classes.jar" \
    -d build/offer.jar "$kt"/{LivePeer,Core,Native,Vault}.kt ci/OfferTest.kt
"$tools/aapt2" link -I "$jar" --manifest ci/OfferTest.xml -o build/offer.apk
echo '-keep class com.phoneuse.hardened.OfferTest { *; }' > build/offer.pro
java -cp "$tools/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 31 --lib "$jar" \
    --pg-conf ci/r8.pro --pg-conf build/offer.pro --output build/offer build/offer.jar "$stdlib" build/rtc/classes.jar
(cd build/offer && zip -Xq ../offer.apk classes.dex)
(cd build && zip -Xq0 offer.apk lib/x86_64/*.so)
"$tools/zipalign" -f -P 16 4 build/offer.apk build/offer-aligned.apk
keytool -genkeypair -alias offer -keyalg RSA -keysize 3072 -validity 2 -dname CN=Offer -storepass temporary -keystore "build/offer-$$.p12"
"$tools/apksigner" sign --ks "build/offer-$$.p12" --ks-pass pass:temporary --out build/offline.apk build/offer-aligned.apk
