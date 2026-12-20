#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/tests
javac -d build/tests app/src/main/java/com/phoneuse/hardened/{Gate,Steps}.java ci/GateTest.java
java -ea -cp build/tests com.phoneuse.hardened.GateTest
