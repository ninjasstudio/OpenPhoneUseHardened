#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/kotlin
cd build/kotlin
for artifact in org/jetbrains/kotlin/kotlin-{compiler,stdlib,script-runtime}:2.2.21 \
    org/jetbrains/kotlin/kotlin-reflect:1.6.10 \
    org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm:1.8.0 org/jetbrains/annotations:13.0; do
    path=${artifact%:*}
    version=${artifact##*:}
    file=${path##*/}-$version.jar
    if ! curl -fsS --retry 3 "https://repo.maven.apache.org/maven2/$path/$version/$file" -o "$file"; then
        curl -fsS --retry 3 "https://maven-central.storage-download.googleapis.com/maven2/$path/$version/$file" -o "$file"
    fi
done
sha256sum -c ../../ci/kotlin.sha256
