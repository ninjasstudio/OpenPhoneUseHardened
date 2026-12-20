#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/sdk
cd build/sdk
for file in build-tools_r35_linux.zip platform-35_r02.zip; do
  curl --fail --silent --show-error --retry 3 --proto '=https' "https://dl.google.com/android/repository/$file" -o "$file"
done
sha256sum -c <<'SUMS'
bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88  build-tools_r35_linux.zip
0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0  platform-35_r02.zip
SUMS
unzip -qo build-tools_r35_linux.zip
unzip -qo platform-35_r02.zip
