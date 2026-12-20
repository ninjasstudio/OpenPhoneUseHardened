#!/usr/bin/env bash
set -euo pipefail
jar=${SDK:-build/sdk}/android-35/android.jar
java -cp 'build/kotlin/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$jar:build/kotlin/kotlin-stdlib-2.2.21.jar:build/rtc/classes.jar" \
    -d build/app.jar app/src/main/kotlin/com/phoneuse/hardened/*.kt
