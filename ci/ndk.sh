#!/usr/bin/env bash
set -euo pipefail
mkdir -p build
cd build
curl --fail --silent --show-error --retry 3 'https://dl.google.com/android/repository/android-ndk-r28c-linux.zip' -o ndk.zip
echo 'dfb20d396df28ca02a8c708314b814a4d961dc9074f9a161932746f815aa552f  ndk.zip' | sha256sum -c
unzip -qo ndk.zip
