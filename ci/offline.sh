#!/usr/bin/env bash
set -euo pipefail
# GitHub-hosted disposable VM. Only source files, CI build script and verified SDK enter the build.
stage=$(mktemp -d)
mkdir -p "$stage/build" "$stage/ci" "$stage/home"
cp -R app "$stage/"
cp ci/build.sh "$stage/ci/"
cp -R build/sdk "$stage/build/"
(
  cd "$stage"
  sudo unshare --net -- runuser -u "$(id -un)" -- env -i \
    HOME="$stage/home" PATH="$JAVA_HOME_17_X64/bin:/usr/bin:/bin" LANG=C.UTF-8 \
    bash ci/build.sh
)
cmp "$stage/build/unsigned.apk" build/unsigned.apk
