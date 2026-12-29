#!/bin/bash
# Pairs with the real listener from a Go phone, honest and otherwise, with throwaway identities and
# free ports. Needs a private IPv4 address. Never touches the installed app. Extra arguments go to
# go test. MEET_OUT keeps the built harness.
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$HOME/.blood/bin:$PATH"
out=${MEET_OUT:-$(mktemp -d)}
mkdir -p "$out/src/tlslink" "$out/src/pairing"
cp -R ../../ns ../../wire meet "$out/src/"
cp ../../tlslink/*.blood ../../tlslink/*.c "$out/src/tlslink/"
cp ../*.blood ../*.c "$out/src/pairing/"
rm -f "$out"/src/wire/*_tests.blood "$out"/src/wire/bench*.blood "$out"/src/pairing/*_tests.blood
echo 'Workspace { members: ["ns", "wire", "tlslink", "pairing", "meet"], toolchain: "0.0.25" }' > "$out/src/workspace.blood"
(cd "$out/src" && blood pkg lock && blood --db "$out/db" build meet.main -o "$out/meet")
cd stranger
go vet .
MEET="$out/meet" go test -count=1 "$@" .
