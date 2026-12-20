#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/rtc
cd build/rtc
curl --fail --silent --show-error --retry 3 'https://repo.maven.apache.org/maven2/io/github/webrtc-sdk/android/150.7871.10/android-150.7871.10.aar' -o sdk.aar
sha256sum -c ../../ci/webrtc.sha256
unzip -qo sdk.aar classes.jar 'jni/*'
