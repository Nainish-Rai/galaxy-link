#!/bin/bash
# Drives the real listeners from Go TLS clients, with throwaway identities and free ports.
# Needs a private IPv4 address. Never touches the installed app. Extra arguments go to go test.
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$HOME/.blood/bin:$PATH"
out=${HARNESS_DIR:-$(mktemp -d)}
rm -rf "$out/src"
mkdir -p "$out/src/tlslink"
cp -R ../../ns ../../wire harness "$out/src/"
cp ../*.blood ../*.c "$out/src/tlslink/"
rm -f "$out"/src/wire/*_tests.blood "$out"/src/wire/bench*.blood
echo 'Workspace { members: ["ns", "wire", "tlslink", "harness"], toolchain: "0.0.25" }' > "$out/src/workspace.blood"
(cd "$out/src" && blood pkg lock && blood --db "$out/db" check tlslink harness && blood --db "$out/db" build harness.main -o "$out/harness")
cd peer
go vet .
HARNESS="$out/harness" go test -count=1 "$@" .
