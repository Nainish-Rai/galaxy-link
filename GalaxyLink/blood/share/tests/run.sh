#!/bin/bash
# Checks the Blood and Swift versions of Universal Drop against each other. Works in a temporary
# directory and never touches Downloads. Pass --bench to measure throughput instead.
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$HOME/.blood/bin:$PATH"
out=${PEER_DIR:-$(mktemp -d)}
rm -rf "$out/src"
mkdir -p "$out/src/state"
rsync -a --delete ../../ns ../../share "$out/src/"
mv "$out/src/share/tests/peer" "$out/src/peer"
rm -f "$out"/src/share/*_tests.blood
cp ../../state/{package,menu}.blood "$out/src/state/"
echo 'Workspace { members: ["ns", "state", "share", "peer"], toolchain: "0.0.25" }' > "$out/src/workspace.blood"
(cd "$out/src" && blood pkg lock >/dev/null && blood --db "$out/db" build share_peer.main -o "$out/blood-peer")
swiftc -O -parse-as-library ../../../mac/UniversalDrop.swift Peer.swift -o "$out/swift-peer"
python3 cross.py "$out/blood-peer" "$out/swift-peer" "$@"
