#!/usr/bin/env bash
set -euo pipefail
ndk=${ANDROID_NDK_HOME:-"$PWD/build/android-ndk-r28c"}
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
grep -Eq '^Pkg.Revision *= *28\.2\.13676358$' "$ndk/source.properties"
for pair in arm64-v8a:aarch64-linux-android armeabi-v7a:armv7-linux-androideabi x86:i686-linux-android x86_64:x86_64-linux-android; do
    abi=${pair%:*}
    target=${pair#*:}
    linker="$tools/${target/armv7-/armv7a-}31-clang"
    cargo build --locked --release --target "$target" --config "target.$target.linker=\"$linker\""
    mkdir -p "build/lib/$abi"
    cp "target/$target/release/libphoneuse.so" "build/lib/$abi/"
done
