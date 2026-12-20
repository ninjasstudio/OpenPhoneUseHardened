#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/rtc
cd build/rtc
path=io/github/webrtc-sdk/android/150.7871.10/android-150.7871.10.aar
if ! curl -fsS --retry 3 "https://repo.maven.apache.org/maven2/$path" -o sdk.aar; then
    curl -fsS --retry 3 "https://maven-central.storage-download.googleapis.com/maven2/$path" -o sdk.aar
fi
sha256sum -c ../../ci/webrtc.sha256
unzip -qo sdk.aar classes.jar 'jni/*'
