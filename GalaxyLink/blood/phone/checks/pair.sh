#!/bin/bash
# Pairs the production phone code with the production Mac code, and reads the Mac's drawing of the
# code as a camera would see it. Throwaway identities and free ports. Needs a private IPv4 address.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$PATH"
zxing="${GALAXY_ZXING:-$HOME/.cache/galaxylink-deps/core-3.5.3.jar}"
[[ -f "$zxing" ]] || { echo "Run build-phone-blood.sh once to download ZXing"; exit 1; }
src="$PWD/java/local/galaxylink"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
bash checks/library.sh "$out"
mkdir "$out/meet" "$out/shots" "$out/classes"
MEET_OUT="$out/meet" bash ../pairing/tests/run.sh -run '^TestDamagedIdentity$'
(cd .. && GL_SHOTS="$out/shots" blood test app -k "pairing window")
javac -encoding UTF-8 -cp "$zxing" -d "$out/classes" "$src"/{Core,PairClient,QrReader}.java checks/pair/PairChecks.java
java -ea -Xcheck:jni -Djava.library.path="$out" -cp "$out/classes:$zxing" local.galaxylink.PairChecks "$out/meet/meet" "$out/shots/pair-code.png" 2>&1 | { grep -v '^\(Warning\|WARNING\)' || true; }
