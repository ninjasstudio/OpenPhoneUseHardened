#!/usr/bin/env bash
set -euo pipefail
cargo fmt --check
cargo clippy --locked --all-targets -- -D warnings
cargo test --locked
cargo build --locked
mkdir -p build
java -cp 'build/kotlin/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath build/kotlin/kotlin-stdlib-2.2.21.jar \
    -d build/tests.jar app/src/main/kotlin/com/phoneuse/hardened/Native.kt ci/BridgeTest.kt
java -Xcheck:jni -Djava.library.path=target/debug -cp 'build/tests.jar:build/kotlin/kotlin-stdlib-2.2.21.jar' \
    com.phoneuse.hardened.BridgeTestKt
