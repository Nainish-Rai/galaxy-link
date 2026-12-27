#!/bin/bash
# Build the helper. Usage: build.sh macos|android OUTPUT
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
target=${1:?macos or android}
out=${2:?output path}
[[ "$out" == /* ]] || out="$PWD/$out"
export PATH="$HOME/.blood/bin:$PATH"
[[ -e "$here/vendor/$target/lib/libdatachannel-static.a" ]] || "$here/build-deps.sh" "$target"
cd "$here/.."
case "$target" in
  macos) blood build direct.main -o "$out"; strip -x "$out"; codesign -s - --force "$out" ;;
  android) BLOOD_CC="$here/vendor/android/bin/clang" blood build direct.main --target android-arm64 -o "$out" ;;
esac
